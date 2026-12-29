package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** What {@link LooseReadback} does, where the game draws with Vulkan: the texture gets another image, as one cannot change its format. */
public final class VulkanLooseJob implements LooseJob {

    private final LooseTexture texture;
    private VulkanTextures.Reading reading;
    private CompletableFuture<List<ByteBuffer>> encoded;

    private VulkanLooseJob(LooseTexture texture) throws ReflectiveOperationException {
        this.texture = texture;
        reading = VulkanTextures.read(texture.candidate().texture(), texture.width(), texture.height(), texture.faces(), texture.levels(),
                level -> 4 * texture.width(level) * texture.height(level));
    }

    /** Asks for the pixels, or returns null for a texture that stays as it is. */
    static VulkanLooseJob of(LooseTextures.Candidate candidate, boolean cube, Target target, int minTexels) {
        int[] size = VulkanTextures.sizeOf(candidate.texture());
        // The game's code sends rows as long as the image, which have to be whole blocks. Mip levels that are not ours are another mod's.
        if (size == null || (long) size[0] * size[1] < minTexels || size[2] != (cube ? 6 : 1) || size[3] > 1 && !EntityMipmaps.has(candidate.texture(), candidate.glId())
                || ((size[0] | size[1]) & (4 << size[3] - 1) - 1) != 0) {
            return null;
        }
        LooseTexture texture = new LooseTexture(candidate, candidate.glId(), cube, size[0], size[1], size[3], target, LooseTextures.generation());
        if (VulkanTextures.blocksOf(candidate.texture()) != null) {
            LooseTextures.compressed(texture); // before an atlas changed alone
            return null;
        }
        try {
            return new VulkanLooseJob(texture);
        } catch (ReflectiveOperationException e) {
            Health.fail(Module.LOOSE_TEXTURES, "a texture could not be read back", e);
            return null;
        }
    }

    /**
     * What a texture that was compressed looks like now (self-test).
     *
     * @return the pixels of each side once there are some, null until then; or null for one that is not compressed
     */
    public static Supplier<List<ByteBuffer>> decoded(Object texture) {
        Target target = VulkanTextures.blocksOf(texture);
        int[] size = VulkanTextures.sizeOf(texture);
        if (target == null || size == null) {
            return null;
        }
        int bytes = Math.toIntExact(target.levelBytes(size[0], size[1])); // of the first level, which is what is looked at
        try {
            VulkanTextures.Reading reading = VulkanTextures.read(texture, size[0], size[1], size[2], 1, level -> bytes);
            return () -> {
                try {
                    ByteBuffer blocks = reading.pixels();
                    if (blocks == null) {
                        return null;
                    }
                    reading.close();
                    List<ByteBuffer> sides = new ArrayList<>();
                    for (int side = 0; side < size[2]; side++) {
                        ByteBuffer one = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN).put(blocks.slice(side * bytes, bytes)).flip();
                        sides.add(LooseEncoder.decode(one, size[0], size[1], target));
                    }
                    return sides;
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            };
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public boolean advance() {
        if (texture.outdated()) {
            return true;
        }
        try {
            if (encoded == null) {
                ByteBuffer pixels = reading.pixels();
                if (pixels != null) {
                    release();
                    encoded = CompletableFuture.supplyAsync(() -> LooseEncoder.encode(texture, pixels), TesseraCompat.backgroundExecutor());
                }
                return false;
            }
            if (!encoded.isDone()) {
                return false;
            }
            List<ByteBuffer> blocks = encoded.join();
            if (blocks == null) {
                LooseTextures.countRefused();
            } else if (texture.candidate().glId() == texture.glId()) { // else released or loaded again meanwhile
                VulkanTextures.replace(texture.candidate().texture(), texture.name(), texture.target(), texture.width(), texture.height(),
                        texture.faces(), texture.levels(), blocks);
                if (texture.levels() > 1) {
                    EntityMipmaps.replaced(texture.candidate().texture());
                }
                texture.candidate().seen().glId = texture.candidate().glId();
                LooseTextures.compressed(texture);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Health.fail(Module.LOOSE_TEXTURES, "a texture could not be compressed", e);
        }
        return true;
    }

    @Override
    public void release() {
        if (reading != null) {
            reading.close();
            reading = null;
        }
    }
}

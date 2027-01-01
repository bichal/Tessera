//? if =1.21.1 {
package net.bichal.mods.tessera.atlas;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteTicker;
import net.minecraft.client.renderer.texture.Stitcher;
import net.minecraft.client.renderer.texture.StitcherException;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.zip.CRC32C;

/** A second packing of the resolved sprites. The first remains untouched until this one wins. */
public final class CompactStitcher extends Stitcher<SpriteContents> {
    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/Deduplication");
    private final Map<SpriteContents, List<SpriteContents>> copies = new IdentityHashMap<>();
    private SpriteDeduplication layout;
    private boolean gathering;

    private CompactStitcher(int limit, int mip) {
        super(limit, limit, mip);
    }

    public SpriteDeduplication layout() {
        return layout;
    }

    public static Stitcher<SpriteContents> choose(String atlas, Stitcher<SpriteContents> original,
            List<SpriteContents> sprites, int mip, int limit, int minWidth, int minHeight) {
        if (!Config.get(Config.DEDUPLICATE_SPRITES) || sprites.size() < 2) {
            return original;
        }
        // These shader features assign different material flags to UV cells by sprite name.
        if (AtlasShaders.isBlocks(atlas) && (Config.get(Config.VARIED_TEXTURES)
                || Config.get(Config.SURFACE_RELIEF) > 0 || Config.get(Config.GROUND_TRANSITIONS))) {
            LOGGER.info("{}: dedupe saved 0 bytes (name-dependent surface effects).", atlas);
            return original;
        }
        // As the game lowers it for sprites that cannot be halved that often: more levels than the atlas has cannot be uploaded.
        int levels = mip;
        for (SpriteContents sprite : sprites) {
            levels = Math.min(levels, Integer.numberOfTrailingZeros(sprite.width() | sprite.height()));
        }
        ResourceManager resources = Minecraft.getInstance().getResourceManager();
        return pack(atlas, original, sprites, levels, limit, minWidth, minHeight, CompactStitcher::pixels, id -> {
            String path = "textures/" + id.getPath();
            return resources.getResource(id.withPath(path + "_n.png")).isPresent()
                    || resources.getResource(id.withPath(path + "_s.png")).isPresent();
        });
    }

    private record Key(int width, int height, long checksum) {}

    static Stitcher<SpriteContents> pack(String atlas, Stitcher<SpriteContents> original,
            List<SpriteContents> sprites, int mip, int limit, int minWidth, int minHeight,
            Function<NativeImage, ByteBuffer> read, Predicate<ResourceLocation> hasMaterial) {
        Map<ResourceLocation, Boolean> materials = new HashMap<>();
        Map<Key, SpriteContents> seen = new HashMap<>();
        Set<String> aliases = new HashSet<>();
        Map<SpriteContents, List<SpriteContents>> groups = new IdentityHashMap<>();
        Set<ResourceLocation> names = new HashSet<>();
        CRC32C checksum = new CRC32C();
        for (SpriteContents sprite : sprites) {
            if (!names.add(sprite.name())) {
                LOGGER.info("{}: dedupe saved 0 bytes (ambiguous sprite names).", atlas);
                return original;
            }
            if (eligible(sprite, mip)) {
                ByteBuffer pixels = read.apply(sprite.byMipLevel[0]);
                if (pixels != null) {
                    checksum.reset();
                    checksum.update(pixels);
                    Key key = new Key(sprite.width(), sprite.height(), checksum.getValue());
                    SpriteContents prior = seen.putIfAbsent(key, sprite);
                    if (prior != null && !materials.computeIfAbsent(sprite.name(), hasMaterial::test)) {
                        if (materials.computeIfAbsent(prior.name(), hasMaterial::test)) {
                            seen.put(key, sprite);
                        } else if (identical(prior, sprite, mip, read)) {
                            groups.computeIfAbsent(prior, ignored -> new ArrayList<>()).add(sprite);
                            aliases.add(sprite.name().toString());
                        }
                    }
                }
            }
        }
        if (aliases.isEmpty()) {
            LOGGER.info("{}: dedupe saved 0 bytes (no eligible duplicates).", atlas);
            return original;
        }
        var compact = new CompactStitcher(limit, mip);
        compact.copies.putAll(groups);
        for (SpriteContents sprite : sprites) {
            if (!aliases.contains(sprite.name().toString())) {
                compact.registerSprite(sprite);
            }
        }
        try {
            compact.stitch();
        } catch (StitcherException noFit) {
            LOGGER.info("{}: dedupe saved 0 bytes (alternate layout did not fit).", atlas);
            return original;
        }
        int beforeWidth = Math.max(minWidth, original.getWidth());
        int beforeHeight = Math.max(minHeight, original.getHeight());
        int width = Math.max(minWidth, compact.getWidth());
        int height = Math.max(minHeight, compact.getHeight());
        if ((long) width * height >= (long) beforeWidth * beforeHeight) {
            LOGGER.info("{}: {} duplicates, dedupe saved 0 bytes (kept {}x{}).",
                    atlas, aliases.size(), beforeWidth, beforeHeight);
            return original;
        }
        compact.layout = new SpriteDeduplication(beforeWidth, beforeHeight, width, height, Set.copyOf(aliases));
        return compact;
    }

    private static boolean eligible(SpriteContents sprite, int mip) {
        if (sprite.getClass() != SpriteContents.class || sprite.byMipLevel.length == 0
                || sprite.name().getPath().equals("missingno")
                || ((sprite.width() | sprite.height()) & ((1 << mip) - 1)) != 0) {
            return false;
        }
        NativeImage base = sprite.byMipLevel[0];
        if (base == null || base.getWidth() != sprite.width() || base.getHeight() != sprite.height()) {
            return false;
        }
        SpriteTicker ticker = sprite.createTicker();
        if (ticker == null) {
            return true;
        }
        ticker.close();
        return false;
    }

    static ByteBuffer pixels(NativeImage image) {
        long address = GameSprites.texels(image);
        if (address == 0) {
            return null;
        }
        long bytes = 4L * image.getWidth() * image.getHeight();
        return bytes > Integer.MAX_VALUE ? null : MemoryUtil.memByteBuffer(address, (int) bytes);
    }

    static boolean identical(SpriteContents left, SpriteContents right, int mip,
            Function<NativeImage, ByteBuffer> read) {
        // A checksum is only an index. Compare every byte, including colour under transparent texels.
        if (left.byMipLevel.length <= mip && right.byMipLevel.length <= mip
                && !sameImage(left.byMipLevel[0], right.byMipLevel[0], read)) {
            return false;
        }
        if (left.byMipLevel.length <= mip) {
            left.increaseMipLevel(mip);
        }
        if (right.byMipLevel.length <= mip) {
            right.increaseMipLevel(mip);
        }
        if (left.byMipLevel.length != right.byMipLevel.length || left.byMipLevel.length <= mip) {
            return false;
        }
        for (int level = 0; level < left.byMipLevel.length; level++) {
            if (!sameImage(left.byMipLevel[level], right.byMipLevel[level], read)) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameImage(NativeImage left, NativeImage right,
            Function<NativeImage, ByteBuffer> read) {
        if (left == null || right == null || left.getWidth() != right.getWidth()
                || left.getHeight() != right.getHeight()) {
            return false;
        }
        ByteBuffer bytes = read.apply(left);
        return bytes != null && bytes.equals(read.apply(right));
    }

    @Override
    public void gatherSprites(Stitcher.SpriteLoader<SpriteContents> loader) {
        // SpriteOrder may gather recursively. Expand only once, after it has assigned the physical positions.
        if (layout == null || gathering) {
            super.gatherSprites(loader);
            return;
        }
        gathering = true;
        try {
            super.gatherSprites((sprite, x, y) -> {
                loader.load(sprite, x, y);
                for (SpriteContents copy : copies.getOrDefault(sprite, List.of())) {
                    loader.load(copy, x, y);
                }
            });
        } finally {
            gathering = false;
        }
    }
}
//?}

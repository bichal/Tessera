package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.util.ParallelWork;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * An atlas put together from its sprites: its RGBA8 texels at the start of {@code pixels}, which may have room for the
 * mip chain after them. No OpenGL; any thread, while the sprites' images are open.
 *
 * <p>Uses an {@link AtomicLong} for the native allocation address so {@link #close()} is idempotent and can never
 * double-free off-heap memory.
 */
public final class AtlasPixels implements AutoCloseable {

    /** At most this many sprites per parallel chunk when copying or digesting an atlas's sprites... */
    private static final int SPRITES_PER_CHUNK = 16;
    /** ...and a chunk closes once it holds this many texels, so atlases of a few large sprites split too. */
    private static final int TEXELS_PER_CHUNK = 128 * 128;

    private final ByteBuffer pixels;
    private final int levels;
    private final AtomicLong address;

    public AtlasPixels(ByteBuffer pixels, int levels, long address) {
        this.pixels = pixels;
        this.levels = levels;
        this.address = new AtomicLong(address);
    }

    public ByteBuffer pixels() {
        return pixels;
    }

    public int levels() {
        return levels;
    }

    public long address() {
        return address.get();
    }

    /** The mip chain down to {@code maxLevel}: what is in place, or else made from the base. */
    List<MipChainBuilder.MipLevel> chain(int width, int height, int maxLevel) {
        return levels > 1 && levels == maxLevel + 1 ? MipChainBuilder.levelsOf(pixels, width, height, levels)
                : MipChainBuilder.build(pixels, width, height, maxLevel);
    }

    /**
     * Frees the texels now rather than at some later garbage collection (they take a third more than the
     * uncompressed atlas). Idempotent: safe if called more than once. Nothing may read them afterwards.
     */
    @Override
    public void close() {
        long addr = address.getAndSet(0L);
        if (addr != 0L) {
            MemoryUtil.nmemFree(addr);
        }
    }

    /**
     * Chunk boundaries over {@code sprites}: chunk {@code g} covers {@code [b[g], b[g + 1])}, closing at
     * {@link #SPRITES_PER_CHUNK} sprites or {@link #TEXELS_PER_CHUNK} texels, whichever comes first.
     */
    static int[] spriteChunks(TextureAtlasSprite[] sprites) {
        int[] bounds = new int[sprites.length + 1];
        int chunks = 0;
        int count = 0;
        long texels = 0;
        for (int i = 0; i < sprites.length; i++) {
            if (count == 0) {
                bounds[chunks++] = i;
            }
            count++;
            texels += (long) sprites[i].contents().width() * sprites[i].contents().height();
            if (count >= SPRITES_PER_CHUNK || texels >= TEXELS_PER_CHUNK) {
                count = 0;
                texels = 0;
            }
        }
        bounds[chunks] = sprites.length;
        return Arrays.copyOf(bounds, chunks + 1);
    }

    /**
     * Assembles one contiguous RGBA8 buffer for an entire atlas from its
     * stitched sprites' pixel data, placed at each sprite's atlas position
     * ({@code TextureAtlasSprite.getX()/getY()}): in the native bridge, in memory of its own with room for
     * the mip chain, or in Java without it.
     *
     * @param regions     every sprite placed in this atlas by its own stitch pass
     * @param atlasWidth  the atlas's own packed width (from {@code Preparations.width()})
     * @param atlasHeight the atlas's own packed height (from {@code Preparations.height()})
     * @param mipLevel    the deepest mip level the caller will build
     * @param frames      the animations' frames to put in as well (only the native bridge can), or null
     * @return the assembled atlas, to be closed once compressed; null when {@code frames} could not be put in
     */
    public static AtlasPixels assemble(Collection<TextureAtlasSprite> regions, int atlasWidth, int atlasHeight, int mipLevel,
                                       ShaderAnimations.Layout frames) {
        TextureAtlasSprite[] sprites = regions.toArray(new TextureAtlasSprite[0]);
        AtlasPixels atlas = assembleNative(sprites, atlasWidth, atlasHeight, mipLevel, frames);
        if (atlas == null && frames == null) {
            atlas = assembleInJava(sprites, atlasWidth, atlasHeight, mipLevel);
        }
        return atlas;
    }

    /** {@code null} without the native bridge, when it cannot read a sprite, or when there is no memory. */
    private static AtlasPixels assembleNative(TextureAtlasSprite[] sprites, int atlasWidth, int atlasHeight, int mipLevel,
                                                 ShaderAnimations.Layout frames) {
        long bytes = MipChainBuilder.chainBytes(atlasWidth, atlasHeight, mipLevel);
        AtlasKernel.Sprites source = bytes > Integer.MAX_VALUE ? null : GameSprites.nativeSprites(sprites, frames);
        if (source == null) {
            return null;
        }
        AtlasPixels atlas;
        if (Config.get(Config.GPU_COMPRESSION)) {
            // The GPU path may still be reading an image after giving up on it (a timeout).
            atlas = new AtlasPixels(ByteBuffer.allocateDirect((int) bytes), 1, 0L);
        } else {
            long address = MemoryUtil.nmemCalloc(1, bytes);
            if (address == MemoryUtil.NULL) {
                return null;
            }
            atlas = new AtlasPixels(MemoryUtil.memByteBuffer(address, (int) bytes), 1, address);
        }
        try {
            if (!AtlasKernel.assemble(source, atlas.pixels(), atlasWidth, atlasHeight)) {
                atlas.close();
                return null;
            }
            if (assembleLevels(sprites, frames, atlas.pixels(), atlasWidth, atlasHeight, mipLevel)) {
                long owned = atlas.address.getAndSet(0L);
                return new AtlasPixels(atlas.pixels(), mipLevel + 1, owned);
            }
            return atlas;
        } catch (Throwable t) {
            atlas.close();
            throw t;
        }
    }

    /**
     * Puts the game's own mip levels after the base. It does not just average texels: it keeps cutout textures, such
     * as leaves, from thinning out with distance, and from 1.21.11 on a pack can choose how for each texture.
     */
    private static boolean assembleLevels(TextureAtlasSprite[] sprites, ShaderAnimations.Layout frames, ByteBuffer chain,
                                          int width, int height, int mipLevel) {
        int offset = 0;
        for (int level = 1; level <= mipLevel; level++) {
            if (width >> level < 1 || height >> level < 1) {
                return false;
            }
            offset += (width >> level - 1) * (height >> level - 1) * 4;
            int bytes = (width >> level) * (height >> level) * 4;
            AtlasKernel.Sprites source = GameSprites.nativeSprites(sprites, frames, level);
            if (source == null || !AtlasKernel.assemble(source, chain.slice(offset, bytes), width >> level, height >> level)) {
                return false; // the box filter writes over whatever is there
            }
        }
        return mipLevel > 0;
    }

    /**
     * How many mip levels after the base are put together from the sprites' own in Java, as {@link #assembleLevels} does:
     * all of them, or none if a sprite lacks one.
     */
    static int ownLevels(TextureAtlasSprite[] sprites, int atlasWidth, int atlasHeight, int mipLevel) {
        if (MipChainBuilder.chainBytes(atlasWidth, atlasHeight, mipLevel) > Integer.MAX_VALUE) {
            return 0;
        }
        for (int level = 1; level <= mipLevel; level++) {
            if (atlasWidth >> level < 1 || atlasHeight >> level < 1 || !GameSprites.haveLevel(sprites, level)) {
                return 0;
            }
        }
        return mipLevel;
    }

    static AtlasPixels assembleInJava(TextureAtlasSprite[] sprites, int atlasWidth, int atlasHeight, int mipLevel) {
        int last = ownLevels(sprites, atlasWidth, atlasHeight, mipLevel);
        byte[] pixels = new byte[(int) MipChainBuilder.chainBytes(atlasWidth, atlasHeight, last)];
        for (int level = 0, offset = 0; level <= last; level++) {
            int width = atlasWidth >> level, height = atlasHeight >> level;
            assembleInJava(sprites, level, pixels, offset, width, height);
            offset += width * height * 4;
        }
        return new AtlasPixels(ByteBuffer.wrap(pixels), last + 1, 0L);
    }

    /** A row of a sprite as it is in the atlas: its edge texels repeat over the padding on both sides. */
    static void paddedRow(TextureAtlasSprite sprite, int level, int contentWidth, int y, int padding, int[] row) {
        GameSprites.spriteRow(sprite, level, contentWidth, y, row);
        int end = padding + contentWidth;
        System.arraycopy(row, 0, row, padding, contentWidth);
        Arrays.fill(row, 0, padding, row[padding]);
        Arrays.fill(row, end, end + padding, row[end - 1]);
    }

    private static void assembleInJava(TextureAtlasSprite[] sprites, int level, byte[] pixels, int offset, int atlasWidth, int atlasHeight) {
        // Each sprite writes its own rectangle of the atlas, so groups of sprites are copied in
        // parallel. A rectangle that does not fit is left out.
        int[] chunks = spriteChunks(sprites);
        ParallelWork.forEach(chunks.length - 1, group -> {
            int[] row = new int[0];
            // Rows go in with one bulk copy each: no per-texel stores, which are slow before the JIT compiles them.
            IntBuffer atlasInts = ByteBuffer.wrap(pixels, offset, atlasWidth * atlasHeight * 4).slice().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            for (int i = chunks[group], end = chunks[group + 1]; i < end; i++) {
                TextureAtlasSprite sprite = sprites[i];
                int padding = GameSprites.padding(sprite) >> level;
                int contentWidth = Math.max(1, sprite.contents().width() >> level);
                int contentHeight = Math.max(1, sprite.contents().height() >> level);
                int width = contentWidth + 2 * padding;
                int height = contentHeight + 2 * padding;
                int originX = sprite.getX() >> level;
                int originY = sprite.getY() >> level;
                if (originX < 0 || originY < 0 || originX + width > atlasWidth || originY + height > atlasHeight) {
                    continue;
                }
                if (row.length < width) {
                    row = new int[width];
                }
                int readY = -1;
                for (int y = 0; y < height; y++) {
                    int sy = Math.max(0, Math.min(contentHeight - 1, y - padding));
                    if (sy != readY) {
                        readY = sy;
                        paddedRow(sprite, level, contentWidth, sy, padding, row);
                    }
                    atlasInts.put((originY + y) * atlasWidth + originX, row, 0, width);
                }
            }
        });
    }
}

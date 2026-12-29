package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.util.ParallelWork;
import net.bichal.mods.tessera.util.TesseraHasher;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collection;

/**
 * What identifies an atlas in the disk cache: a digest of its layout and every sprite's pixels. With it, its size and
 * what its alpha holds, which decides the format.
 */
public record Fingerprint(String digest, AtlasFormats.Alpha alpha, int width, int height) {

    /**
     * Digest of an atlas as stitched: its size, mip level, each sprite's position, padding and
     * pixels. Cheaper than putting the atlas together ({@link AtlasPixels}), and enough to tell whether an
     * encoded chain from an earlier run still applies.
     *
     * @param frames the animations' frames that are in the atlas too (only the native bridge can), or null
     * @return null when {@code frames} could not be read
     */
    public static Fingerprint of(Collection<TextureAtlasSprite> regions, int atlasWidth, int atlasHeight, int mipLevel,
                                 ShaderAnimations.Layout frames) {
        TextureAtlasSprite[] sprites = regions.toArray(new TextureAtlasSprite[0]);
        AtlasKernel.Sprites source = GameSprites.nativeSprites(sprites, frames);
        AtlasKernel.Digest content = source != null ? AtlasKernel.digest(source) : null;
        StringBuilder levels = new StringBuilder();
        for (int level = 1; content != null && level <= mipLevel; level++) {
            // Not all of them can be told from the base: a pack may choose how a texture's are made.
            AtlasKernel.Sprites deeper = GameSprites.nativeSprites(sprites, frames, level);
            AtlasKernel.Digest digest = deeper != null ? AtlasKernel.digest(deeper) : null;
            if (digest == null) {
                break;
            }
            levels.append(digest.hex(), 0, 8);
        }
        if (content != null) {
            return new Fingerprint(content.hex() + levels + "-" + atlasWidth + "x" + atlasHeight + "-m" + mipLevel,
                    AtlasFormats.Alpha.values()[content.alpha()], atlasWidth, atlasHeight);
        }
        return frames != null ? null : inJava(sprites, atlasWidth, atlasHeight, mipLevel);
    }

    static Fingerprint inJava(TextureAtlasSprite[] sprites, int atlasWidth, int atlasHeight, int mipLevel) {
        MessageDigest digest = TesseraHasher.newDigest();
        ByteBuffer head = ByteBuffer.allocate(Integer.BYTES * 4).order(ByteOrder.LITTLE_ENDIAN);
        head.putInt(atlasWidth).putInt(atlasHeight).putInt(mipLevel).putInt(sprites.length);
        digest.update(head.array());

        int ownLevels = AtlasPixels.ownLevels(sprites, atlasWidth, atlasHeight, mipLevel);
        // Each sprite is digested on its own, in parallel; the atlas digest takes those in order.
        byte[][] spriteDigests = new byte[sprites.length][];
        AtlasFormats.Alpha[] alphas = new AtlasFormats.Alpha[sprites.length];
        int[] chunks = AtlasPixels.spriteChunks(sprites);
        ParallelWork.forEach(chunks.length - 1, group -> {
            MessageDigest spriteDigest = TesseraHasher.newDigest();
            byte[] row = new byte[0];
            IntBuffer rowInts = null;
            int[] texels = new int[0];
            ByteBuffer place = ByteBuffer.allocate(Integer.BYTES * 4).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = chunks[group], end = chunks[group + 1]; i < end; i++) {
                TextureAtlasSprite sprite = sprites[i];
                int padding = GameSprites.padding(sprite);
                int contentWidth = sprite.contents().width();
                int width = contentWidth + 2 * padding;
                int height = sprite.contents().height() + 2 * padding;
                int maxY = sprite.contents().height() - 1;
                place.clear();
                place.putInt(sprite.getX()).putInt(sprite.getY()).putInt(width).putInt(height);
                spriteDigest.update(place.array());
                if (row.length < width * 4) {
                    row = new byte[width * 4];
                    rowInts = ByteBuffer.wrap(row).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
                    texels = new int[width];
                }
                // Alpha over the content: the AND of every alpha, and whether any is neither 0 nor 255.
                int alphaAnd = 0xFF;
                int blended = 0;
                int readY = -1;
                for (int y = 0; y < height; y++) {
                    int sy = Math.max(0, Math.min(maxY, y - padding));
                    if (sy != readY) {
                        readY = sy;
                        GameSprites.spriteRow(sprite, 0, contentWidth, sy, texels);
                        for (int x = 0; x < contentWidth; x++) {
                            int a = texels[x] >>> 24;
                            alphaAnd &= a;
                            blended |= (a + 1) & 0xFE;
                        }
                        // The padded row, edge texels repeated, written in one bulk copy (no per-texel stores:
                        // this runs once per reload, mostly before the JIT has compiled it).
                        System.arraycopy(texels, 0, texels, padding, contentWidth);
                        Arrays.fill(texels, 0, padding, texels[padding]);
                        Arrays.fill(texels, padding + contentWidth, width, texels[padding + contentWidth - 1]);
                        rowInts.put(0, texels, 0, width);
                    }
                    spriteDigest.update(row, 0, width * 4);
                }
                // Nor can its mip levels be told from the base: how they are made is a setting, or up to the pack.
                for (int level = 1; level <= ownLevels; level++) {
                    int levelWidth = Math.max(1, contentWidth >> level), levelHeight = Math.max(1, sprite.contents().height() >> level);
                    for (int y = 0; y < levelHeight; y++) {
                        GameSprites.spriteRow(sprite, level, levelWidth, y, texels);
                        rowInts.put(0, texels, 0, levelWidth);
                        spriteDigest.update(row, 0, levelWidth * 4);
                    }
                }
                AtlasFormats.Alpha alpha = blended != 0 ? AtlasFormats.Alpha.BLENDED
                        : alphaAnd == 0xFF ? AtlasFormats.Alpha.OPAQUE : AtlasFormats.Alpha.BINARY;
                spriteDigests[i] = spriteDigest.digest();
                alphas[i] = alpha;
            }
        });
        AtlasFormats.Alpha alpha = AtlasFormats.Alpha.OPAQUE;
        for (int i = 0; i < sprites.length; i++) {
            digest.update(spriteDigests[i]);
            if (alphas[i].ordinal() > alpha.ordinal()) {
                alpha = alphas[i];
            }
        }
        return new Fingerprint(TesseraHasher.hex(digest), alpha, atlasWidth, atlasHeight);
    }
}

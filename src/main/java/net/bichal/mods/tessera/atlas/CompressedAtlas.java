package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compress.CompressionPipeline.Target;

import java.util.List;
import java.util.Map;

/**
 * An atlas's encoded mip levels, on their way to the GPU ({@link AtlasUpload}). Made on any thread ({@link AtlasEncoder},
 * {@link AtlasChains}).
 *
 * @param levels            in order; without the first ones for a streamed atlas, and none when it could not be encoded
 * @param requestedMaxLevel the last mip level the atlas has to have
 * @param retainedRgba      the RGBA texels of the mip levels where animated sprites are smaller than a 4x4 block, kept so
 *                          their frames can be patched and encoded block by block. Empty for most atlases
 * @param encoding          null when it is not to be kept: encoders took part that it would not be served for again
 */
public record CompressedAtlas(String atlasLocation, Target target, List<CompressedLevel> levels, int requestedMaxLevel,
                              Map<Integer, MipChainBuilder.MipLevel> retainedRgba, Encoding encoding) {

    /** The same with these RGBA levels retained. */
    public CompressedAtlas withRetained(Map<Integer, MipChainBuilder.MipLevel> rgba) {
        return new CompressedAtlas(atlasLocation, target, levels, requestedMaxLevel, rgba, encoding);
    }

    /** The same with its blocks elsewhere, or without the first levels. */
    public CompressedAtlas withLevels(List<CompressedLevel> other) {
        return new CompressedAtlas(atlasLocation, target, other, requestedMaxLevel, retainedRgba, encoding);
    }

    /** Whether it has every level from the first it keeps to the last, each with exactly the block bytes its size needs. */
    public boolean isComplete() {
        int first = levels.isEmpty() ? 0 : levels.get(0).level();
        if (levels.size() != requestedMaxLevel + 1 - first) {
            return false;
        }
        for (int i = 0; i < levels.size(); i++) {
            CompressedLevel level = levels.get(i);
            if (level.level() != first + i || level.bytes() != target.levelBytes(level.width(), level.height())) {
                return false;
            }
        }
        return true;
    }
}

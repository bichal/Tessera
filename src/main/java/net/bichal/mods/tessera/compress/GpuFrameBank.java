package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;

import java.nio.ByteBuffer;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Keeps the compressed blocks of animation frames in VRAM ({@code animationFramesInVram}, on by default on OpenGL 4.3 /
 * {@code GL_ARB_copy_image} hardware GPUs), so drawing a frame the GPU has already seen is a GPU-side
 * {@code glCopyImageSubData} into the atlas instead of a {@code glCompressedTexSubImage2D} that sends the blocks from
 * the CPU again.
 *
 * <p>Frames are found by the identity of their block buffer: the uploader's caches never change a buffer once it is
 * made (a better encode replaces it with a new one), so a buffer always holds the same blocks. A frame is put in the
 * bank the first time it is drawn, in {@link ShelfPages} of the atlas's own format.
 *
 * <p>Render thread only. Regions must be whole 4x4 blocks, which the copy requires.
 */
final class GpuFrameBank {

    private final CompressionPipeline.Target target;
    private final Map<ByteBuffer, Long> places = new IdentityHashMap<>();
    private final ShelfPages<ByteBuffer> pages;

    private GpuFrameBank(String atlasName, CompressionPipeline.Target target) {
        this.target = target;
        int side = Math.min(ShelfPages.MOST_SIDE, GpuCapabilities.maxTextureSize()) & ~3;
        int bytes = side / target.blockWidth() * (side / target.blockHeight()) * target.bytesPerBlock();
        this.pages = new ShelfPages<>(atlasName, side, bytes, ShelfPages.compressed(target.glFormat(), side, side, bytes), places::remove);
    }

    /** A bank for an atlas, or {@code null} where there can be none (render thread). */
    static GpuFrameBank create(String atlasName, CompressionPipeline.Target target) {
        return possible(target) ? new GpuFrameBank(atlasName, target) : null;
    }

    /**
     * Whether this context can copy compressed images of the format (render thread).
     * Decoupled from compute shaders / SSBOs / BC7: only requires hardware OpenGL {@code glCopyImageSubData}.
     */
    static boolean possible(CompressionPipeline.Target target) {
        return GpuCapabilities.supportsCopyImage() && target.blockWidth() == 4 && target.blockHeight() == 4;
    }

    /**
     * Writes {@code blocks} over a region of {@code level} of the atlas {@code atlasId} (bound, with
     * the unpack state reset) through the bank. Returns {@code false} when the bank cannot take it,
     * and the caller uploads the blocks itself.
     */
    boolean copy(int atlasId, int level, int x, int y, int w, int h, ByteBuffer blocks) {
        if (pages.off() || !blocks.isDirect() || ((x | y | w | h) & 3) != 0) {
            return false;
        }
        Long known = places.get(blocks);
        long place;
        if (known != null) {
            place = known;
        } else {
            place = pages.fill(atlasId, w, h, (toX, toY) -> {
                CompressedAnimationUploader.resetUnpackOnce();
                AnimationPboRing.uploadBlocks(0, toX, toY, w, h, target.glFormat(), blocks);
            });
            if (place == ShelfPages.NOWHERE) {
                return false;
            }
            places.put(blocks, place);
            pages.belongs(place, blocks);
        }
        return pages.copy(place, atlasId, level, x, y, w, h);
    }

    /** Deletes the pages (render thread). */
    void release() {
        pages.release();
        places.clear();
    }
}

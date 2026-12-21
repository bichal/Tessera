package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.util.ParallelWork;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * The 2x2 box filter atlas mip levels are made with, in Java: the native bridge has its own, with the same
 * result ({@link MipChainBuilder} picks one).
 *
 * <p>{@link #downsampleBoxFilter} averages whole texels in integer registers,
 * two channels per pass (see {@link #average4}), which needs no vector API and
 * so runs as fast on every JVM.
 */
public final class BoxFilter {

    private static final int CHANNELS = 4;

    private BoxFilter() {
    }

    /** 2x box-filter downsample, edge-clamped. Returns {pixels, width, height} packed as a record. */
    public record DownsampleResult(byte[] pixels, int width, int height) {
    }

    public static DownsampleResult downsampleBoxFilter(byte[] pixels, int width, int height) {
        int w = Math.max(width, 1);
        int h = Math.max(height, 1);
        int outW = Math.max(w / 2, 1);
        int outH = Math.max(h / 2, 1);
        byte[] output = new byte[outW * outH * CHANNELS];

        // Output rows are independent: large levels are filtered in parallel bands.
        if ((long) outW * outH < PARALLEL_TEXELS) {
            downsampleRows(pixels, w, h, outW, output, 0, outH);
        } else {
            int bands = (outH + BAND_ROWS - 1) / BAND_ROWS;
            ParallelWork.forEach(bands, band -> downsampleRows(pixels, w, h, outW, output,
                    band * BAND_ROWS, Math.min(outH, (band + 1) * BAND_ROWS)));
        }

        return new DownsampleResult(output, outW, outH);
    }

    /** Output levels with at least this many texels are filtered in parallel bands of rows. */
    private static final int PARALLEL_TEXELS = 256 * 256;
    /** Output rows per parallel band. */
    private static final int BAND_ROWS = 64;

    private static final VarHandle INT_LE = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);

    private static void downsampleRows(byte[] pixels, int w, int h, int outW, byte[] output, int firstRow, int endRow) {
        if (pixels.length < w * h * CHANNELS) {
            downsampleRowsShort(pixels, w, h, outW, output, firstRow, endRow);
            return;
        }
        for (int outY = firstRow; outY < endRow; outY++) {
            int row0 = Math.min(outY * 2, h - 1) * w;
            int row1 = Math.min(outY * 2 + 1, h - 1) * w;
            int out = outY * outW * CHANNELS;
            for (int outX = 0; outX < outW; outX++, out += CHANNELS) {
                int x0 = Math.min(outX * 2, w - 1);
                int x1 = Math.min(outX * 2 + 1, w - 1);
                INT_LE.set(output, out, average4(
                        (int) INT_LE.get(pixels, (row0 + x0) * CHANNELS), (int) INT_LE.get(pixels, (row0 + x1) * CHANNELS),
                        (int) INT_LE.get(pixels, (row1 + x0) * CHANNELS), (int) INT_LE.get(pixels, (row1 + x1) * CHANNELS)));
            }
        }
    }

    /**
     * Per channel, {@code (sum + 2) / 4} of four RGBA8 texels packed as little-endian ints: the box
     * filter with the Rust original's rounding. Two channels share each pass, one per 16-bit lane
     * (a lane sums to at most 1022, so it never carries into the next).
     */
    static int average4(int a, int b, int c, int d) {
        int even = (a & 0x00FF00FF) + (b & 0x00FF00FF) + (c & 0x00FF00FF) + (d & 0x00FF00FF) + 0x00020002;
        int odd = ((a >>> 8) & 0x00FF00FF) + ((b >>> 8) & 0x00FF00FF) + ((c >>> 8) & 0x00FF00FF)
                + ((d >>> 8) & 0x00FF00FF) + 0x00020002;
        return ((even >>> 2) & 0x00FF00FF) | (((odd >>> 2) & 0x00FF00FF) << 8);
    }

    /** {@link #downsampleRows} for a buffer shorter than its size says: missing bytes read as 0. */
    private static void downsampleRowsShort(byte[] pixels, int w, int h, int outW, byte[] output, int firstRow, int endRow) {
        for (int outY = firstRow; outY < endRow; outY++) {
            int y0 = Math.min(outY * 2, h - 1);
            int y1 = Math.min(outY * 2 + 1, h - 1);
            for (int outX = 0; outX < outW; outX++) {
                int x0 = Math.min(outX * 2, w - 1);
                int x1 = Math.min(outX * 2 + 1, w - 1);
                for (int c = 0; c < CHANNELS; c++) {
                    int sum = byteAt(pixels, (y0 * w + x0) * CHANNELS + c) + byteAt(pixels, (y0 * w + x1) * CHANNELS + c)
                            + byteAt(pixels, (y1 * w + x0) * CHANNELS + c) + byteAt(pixels, (y1 * w + x1) * CHANNELS + c);
                    output[(outY * outW + outX) * CHANNELS + c] = (byte) ((sum + 2) >> 2);
                }
            }
        }
    }

    private static int byteAt(byte[] pixels, int index) {
        return index < pixels.length ? pixels[index] & 0xFF : 0;
    }

    /** Repeated {@link #downsampleBoxFilter} down to a 1x1 level or {@code maxLevel} steps, whichever comes first. */
    public static List<DownsampleResult> buildMipChain(byte[] pixels, int width, int height, int maxLevel) {
        List<DownsampleResult> chain = new ArrayList<>(maxLevel + 1);
        chain.add(new DownsampleResult(pixels, width, height));
        for (int i = 0; i < maxLevel; i++) {
            DownsampleResult prev = chain.get(chain.size() - 1);
            if (prev.width() <= 1 && prev.height() <= 1) {
                break;
            }
            chain.add(downsampleBoxFilter(prev.pixels(), prev.width(), prev.height()));
        }
        return chain;
    }
}

package net.bichal.mods.tessera.compress.gpu;

import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL32;

import java.nio.FloatBuffer;
import java.util.Locale;

/**
 * A texture encoded on the GPU, every mip level of it, from the texture itself to a buffer of blocks that a
 * compressed texture can be made from. It goes a band of blocks at a time ({@link #draw}), so that no frame
 * waits for all of it.
 *
 * <p>Each band is checked as soon as it is encoded, on the GPU as well: a small texture is made from its blocks,
 * the GPU decodes it, and a shader compares it with the source. What comes back is four numbers per band, once
 * the GPU has got there: whether a driver compiled the encoder right, and how close the result is, is known for
 * every atlas before it is used. Render thread, with a {@link GlState} open.
 */
public final class GpuEncodeJob {

    public enum Verdict {
        /** The GPU has not finished. */
        RUNNING,
        GOOD,
        /** As it should be, but not close enough to the source for what it is for. */
        POOR,
        /** Not what the encoder should have made of the source. */
        BROKEN
    }

    /** Rows of blocks encoded at once, at most. */
    private static final int BAND = 128;
    /** Below this the result is not a poor encode but a wrong one. */
    private static final double BROKEN_PSNR = 18.0;

    private record Level(int width, int height, int across, int down, long offset, int bytes) {
    }

    private final int texture;
    private final Target target;
    private final int hidden, effort;
    private final double minPsnr, minMipPsnr;
    /** Whether the levels after the first are judged by themselves, as they are seen. */
    private final boolean mipsAsSeen;
    /** How many of the results are of the first level. */
    private int firstBands;
    private final Level[] levels;
    private final int blocks;
    private int buffer, results, bands;
    private int blockTarget, decoded, errors, sums;
    private long fence;
    private int level, row;
    private double psnr = Double.NaN;
    private String detail = "";

    /**
     * @param texture a 2D texture with levels 0 to {@code levels} - 1; only read
     * @param exact   every channel of every texel counts, and those that are 0 stay exactly 0; otherwise the
     *                colour of texels with alpha 0 is not kept
     * @param effort  see {@link GpuBlocks#effort}
     * @param minPsnr what the result must reach not to be {@link Verdict#POOR}
     */
    public GpuEncodeJob(int texture, int width, int height, int levels, Target target, boolean exact, int effort, double minPsnr) {
        this(texture, width, height, levels, target, exact, effort, minPsnr, Double.NaN);
    }

    /**
     * @param minMipPsnr what the levels after the first must reach, alpha and colours weighed by it, with nothing exact about
     *                   them; not a number when they are like the first
     */
    public GpuEncodeJob(int texture, int width, int height, int levels, Target target, boolean exact, int effort, double minPsnr,
                        double minMipPsnr) {
        // First, as it may fail, and nothing has to be deleted yet. It also has them compiling.
        GpuBlocks.levels(target);
        GpuBlocks.check();
        GpuBlocks.sum();
        this.minMipPsnr = minMipPsnr;
        this.mipsAsSeen = !Double.isNaN(minMipPsnr);
        this.texture = texture;
        this.target = target;
        this.hidden = exact ? GpuBlocks.HIDDEN_EXACT : GpuBlocks.HIDDEN_BLED;
        this.effort = effort;
        this.minPsnr = minPsnr;
        this.levels = new Level[levels];
        long offset = 0;
        int rows = 0, total = 0;
        for (int i = 0; i < levels; i++) {
            int w = Math.max(1, width >> i), h = Math.max(1, height >> i);
            int across = (w + 3) / 4, down = (h + 3) / 4, bytes = across * down * target.bytesPerBlock();
            this.levels[i] = new Level(w, h, across, down, offset, bytes);
            offset += bytes;
            rows += down;
            total += across * down;
        }
        blocks = total;
        buffer = buffer(offset, GL15.GL_STATIC_COPY);
        results = buffer(rows * 16L, GL15.GL_STREAM_READ);
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        int across = this.levels[0].across();
        blockTarget = GpuBlocks.blockTexture(target, across, BAND);
        decoded = GpuBlocks.texture(0, 0, 0, 1, 0, 0);
        errors = GpuBlocks.floatTexture(across, BAND);
        sums = GpuBlocks.floatTexture((across + 7) / 8, BAND / 8);
    }

    public static int buffer(long bytes, int usage) {
        int id = GL15.glGenBuffers();
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, id);
        GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, bytes, usage);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        return id;
    }

    /** Encodes about that many blocks more; nothing while the driver is still compiling the shaders. */
    public void draw(int budget) {
        if (!GpuBlocks.levels(target).ready() || !GpuBlocks.check().ready() || !GpuBlocks.sum().ready()) {
            return;
        }
        while (budget > 0 && level < levels.length) {
            Level at = levels[level];
            int rows = Math.min(Math.min(BAND, at.down() - row), Math.max(1, budget / at.across()));
            band(at, level, row, rows);
            budget -= rows * at.across();
            row += rows;
            if (row == at.down()) {
                level++;
                row = 0;
            }
        }
        if (drawn() && fence == 0L) {
            fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        }
    }

    public boolean drawn() {
        return level == levels.length;
    }

    private void band(Level at, int mip, int first, int rows) {
        // The blocks.
        GpuProgram encode = GpuBlocks.levels(target);
        encode.use();
        encode.set("uSource", 0);
        encode.set("uLevel", mip);
        encode.set("uSize", at.width(), at.height());
        encode.set("uFirstRow", first);
        encode.set("uHidden", mip > 0 && mipsAsSeen ? GpuBlocks.HIDDEN_BLED : hidden);
        encode.set("uEffort", effort);
        GpuBlocks.bindSource(0, texture, levels.length);
        GpuBlocks.drawTo(blockTarget, 0, at.across(), rows);
        GpuBlocks.drawScreen();
        long offset = at.offset() + (long) first * at.across() * target.bytesPerBlock();
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffer);
        GL11.glReadPixels(0, 0, at.across(), rows, GpuBlocks.pixelFormat(target), GL11.GL_UNSIGNED_INT, offset);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);

        // As this GPU decodes them, against the source.
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, decoded);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
        GL13.glCompressedTexImage2D(GL11.GL_TEXTURE_2D, 0, target.glFormat(), at.width(),
                Math.min(rows * 4, at.height() - first * 4), 0, rows * at.across() * target.bytesPerBlock(), offset);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        GpuProgram check = GpuBlocks.check();
        check.use();
        check.set("uSource", 0);
        check.set("uDecoded", 1);
        check.set("uLevel", mip);
        check.set("uSize", at.width(), at.height());
        check.set("uFirstRow", first);
        check.set("uExact", mip > 0 && mipsAsSeen ? 2 : hidden == GpuBlocks.HIDDEN_EXACT ? 1 : 0);
        check.set("uOpaque", target == Target.BC1 ? 1 : 0);
        GpuBlocks.drawTo(errors, 0, at.across(), rows);
        GpuBlocks.drawScreen();

        // Added up, 8x8 at a time, down to one pixel.
        GpuProgram sum = GpuBlocks.sum();
        sum.use();
        sum.set("uSource", 0);
        int from = errors, to = sums, w = at.across(), h = rows;
        while (w > 1 || h > 1) {
            GpuBlocks.bindSource(0, from, 1);
            sum.set("uSize", w, h);
            w = (w + 7) / 8;
            h = (h + 7) / 8;
            GpuBlocks.drawTo(to, 0, w, h);
            GpuBlocks.drawScreen();
            int t = from;
            from = to;
            to = t;
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, results);
        GL11.glReadPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, bands++ * 16L);
        firstBands += mip == 0 ? 1 : 0;
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
    }

    /** How it came out, once everything is drawn and the GPU has finished. */
    public Verdict verdict() {
        if (!drawn()) {
            return Verdict.RUNNING;
        }
        if (fence != 0L) {
            int state = GL32.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 0L);
            if (state == GL32.GL_TIMEOUT_EXPIRED) {
                return Verdict.RUNNING;
            }
            GL32.glDeleteSync(fence);
            fence = 0L;
        }
        FloatBuffer values = FloatBuffer.wrap(new float[bands * 4]);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, results);
        GL15.glGetBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, 0L, values.array());
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        double error = 0, seen = 0, broken = 0, unlike = 0, mipError = 0, mipSeen = 0;
        for (int i = 0; i < bands; i++) {
            if (mipsAsSeen && i >= firstBands) {
                mipError += values.get(i * 4);
                mipSeen += values.get(i * 4 + 1);
                unlike += values.get(i * 4 + 3);
                continue;
            }
            error += values.get(i * 4);
            seen += values.get(i * 4 + 1);
            broken += values.get(i * 4 + 2);
            unlike += values.get(i * 4 + 3);
        }
        boolean exact = hidden == GpuBlocks.HIDDEN_EXACT;
        psnr = error == 0 ? Double.POSITIVE_INFINITY : 10 * Math.log10(255.0 * 255.0 * seen * (exact ? 4 : 3) / error);
        double mipPsnr = mipError == 0 ? Double.POSITIVE_INFINITY : 10 * Math.log10(255.0 * 255.0 * mipSeen * 4 / mipError);
        detail = String.format(Locale.ROOT, "%.1f dB over %.0f texels, %.0f changed for good, %.0f blocks wrong",
                psnr, seen, broken, unlike);
        // Written so that anything that is no number counts as broken.
        boolean changed = !(broken <= (exact ? 0 : seen / 2000.0));
        if (seen != 0 && !(psnr >= BROKEN_PSNR && unlike <= 2 + blocks / 1000.0 && (!changed || target == Target.BC1_ALPHA))) {
            return Verdict.BROKEN;
        }
        if (mipsAsSeen && !(mipPsnr >= minMipPsnr)) {
            return mipPsnr >= BROKEN_PSNR ? Verdict.POOR : Verdict.BROKEN;
        }
        // One bit of alpha is too little for a texture with more, whoever asked for it.
        return seen == 0 || psnr >= minPsnr && !changed ? Verdict.GOOD : Verdict.POOR;
    }

    /** Closeness of the whole texture, once {@link #verdict} has said something. */
    public double psnr() {
        return psnr;
    }

    public String detail() {
        return detail;
    }

    public Target target() {
        return target;
    }

    public int levels() {
        return levels.length;
    }

    public int blocks() {
        return blocks;
    }

    /** The buffer with the blocks of every level, which the caller now owns. */
    public int takeBuffer() {
        int taken = buffer;
        buffer = 0;
        return taken;
    }

    public long offset(int level) {
        return levels[level].offset();
    }

    public int bytes(int level) {
        return levels[level].bytes();
    }

    /** Frees what is left. Safe to call twice. */
    public void release() {
        if (fence != 0L) {
            GL32.glDeleteSync(fence);
            fence = 0L;
        }
        if (errors != 0) {
            GpuBlocks.detach();
            GL11.glDeleteTextures(new int[]{blockTarget, decoded, errors, sums});
            blockTarget = decoded = errors = sums = 0;
        }
        for (int id : new int[]{buffer, results}) {
            if (id != 0) {
                GL15.glDeleteBuffers(id);
            }
        }
        buffer = results = 0;
    }
}

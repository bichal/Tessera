package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.atlas.AtlasPolicy;
import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.compress.backend.CompressionBackend;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.bichal.mods.tessera.compress.gpu.GpuDispatch;
import net.bichal.mods.tessera.compress.software.Bc1PunchThrough;
import net.bichal.mods.tessera.compress.software.ExactTransparency;
import net.bichal.mods.tessera.compress.software.TransparentTexelBleed;
import org.lwjgl.opengl.EXTTextureCompressionS3TC;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.KHRTextureCompressionASTCLDR;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * BC7/BC1/ASTC encoding entry point. {@link #encode} works on the
 * calling thread (callers run it off the render thread; a direct input may be changed): it applies alpha
 * bleeding (exact zeros for the GUI atlas instead, see {@link ExactTransparency}),
 * guarantees direct buffers in and out, and retries once on the pure-Java
 * encoder if the native one fails.
 */
public final class CompressionPipeline {

    /**
     * A block-compressed GPU format Tessera can write: the block footprint in texels and the size
     * of one block. All of them are 8 or 16 bytes per block; what differs is how many texels a
     * block covers (and so the bits per texel) and which drivers can sample it.
     */
    public enum Target {
        /** 4 bits per texel, no alpha. S3TC: desktop GPUs. */
        BC1(4, 4, 8, AtlasCache.CompressedFormat.BC1),
        /** 8 bits per texel, alpha. BPTC: desktop GPUs with OpenGL 4.2 (not macOS). */
        BC7(4, 4, 16, AtlasCache.CompressedFormat.BC7),
        /** 8 bits per texel, alpha. ASTC LDR: mobile and Apple GPUs (Android, Apple Silicon). */
        ASTC_4X4(4, 4, 16, AtlasCache.CompressedFormat.ASTC_4X4),
        /** 3.56 bits per texel, for opaque atlases: about BC1's size with ASTC's quality. */
        ASTC_6X6(6, 6, 16, AtlasCache.CompressedFormat.ASTC_6X6),
        /**
         * 4 bits per texel with one-bit alpha (BC1 punch-through). S3TC: desktop GPUs. For atlases whose
         * texels are all fully opaque or fully transparent: alpha comes back exactly, at half of BC7's size.
         */
        BC1_ALPHA(4, 4, 8, AtlasCache.CompressedFormat.BC1A);

        private final int blockWidth;
        private final int blockHeight;
        private final int bytesPerBlock;
        private final AtlasCache.CompressedFormat cacheFormat;

        Target(int blockWidth, int blockHeight, int bytesPerBlock, AtlasCache.CompressedFormat cacheFormat) {
            this.blockWidth = blockWidth;
            this.blockHeight = blockHeight;
            this.bytesPerBlock = bytesPerBlock;
            this.cacheFormat = cacheFormat;
        }

        public int blockWidth() {
            return blockWidth;
        }

        public int blockHeight() {
            return blockHeight;
        }

        public int bytesPerBlock() {
            return bytesPerBlock;
        }

        public boolean isAstc() {
            return this == ASTC_4X4 || this == ASTC_6X6;
        }

        /**
         * Whether the frames of animations can be written in it: per 4x4 block, by the encoders of the CPU. One-bit alpha
         * cannot, as a later frame may have the partial transparency that the first one does not.
         */
        public boolean takesFrames() {
            return blockWidth == 4 && blockHeight == 4 && this != BC1_ALPHA;
        }

        /** The format as the disk cache and {@code AtlasCompressEvent} know it. */
        public AtlasCache.CompressedFormat cacheFormat() {
            return cacheFormat;
        }

        public static Target of(AtlasCache.CompressedFormat format) {
            for (Target target : values()) {
                if (target.cacheFormat == format) {
                    return target;
                }
            }
            throw new IllegalArgumentException(String.valueOf(format));
        }

        /** Bytes of one mip level of {@code width x height} texels; partial blocks at the edges count whole. */
        public long levelBytes(int width, int height) {
            long blocksWide = (width + blockWidth - 1) / blockWidth;
            long blocksHigh = (height + blockHeight - 1) / blockHeight;
            return blocksWide * blocksHigh * bytesPerBlock;
        }

        /** OpenGL internal format for {@code glCompressedTexImage2D}. */
        public int glFormat() {
            return switch (this) {
                case BC1 -> EXTTextureCompressionS3TC.GL_COMPRESSED_RGB_S3TC_DXT1_EXT;
                case BC7 -> GL42.GL_COMPRESSED_RGBA_BPTC_UNORM;
                case ASTC_4X4 -> KHRTextureCompressionASTCLDR.GL_COMPRESSED_RGBA_ASTC_4x4_KHR;
                case ASTC_6X6 -> KHRTextureCompressionASTCLDR.GL_COMPRESSED_RGBA_ASTC_6x6_KHR;
                case BC1_ALPHA -> EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT1_EXT;
            };
        }

        /** Whether the driver can take this format. Needs {@code Tessera#warmUpGl()} to have run on the render thread. */
        public boolean gpuSupported() {
            return switch (this) {
                case BC1, BC1_ALPHA -> GpuTextureSupport.BC1.isSupported();
                case BC7 -> GpuTextureSupport.BC7.isSupported();
                case ASTC_4X4, ASTC_6X6 -> GpuTextureSupport.ASTC.isSupported();
            };
        }
    }

    /** Whose blocks they are. */
    public enum Encoder {
        GPU, NATIVE, SOFTWARE
    }

    /** @param blocks a direct little-endian buffer, as {@code glCompressedTexImage2D} takes it */
    public record Encoded(ByteBuffer blocks, Encoder encoder) {
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/CompressionPipeline");

    private static final AtomicLong ENCODES = new AtomicLong();
    private static final AtomicBoolean NATIVE_FAILED = new AtomicBoolean();

    private CompressionPipeline() {
    }

    /** Images the CPU has encoded, or handed to the BC7 compute shader, so far (self-test). */
    public static long encodes() {
        return ENCODES.get();
    }

    /** The blocks {@link #encode} makes on the CPU, or null. */
    public static ByteBuffer compressBlocking(String atlasKey, ByteBuffer rgba8, int width, int height,
                                              Target target, int qualityPreset) {
        Encoded encoded = encode(atlasKey, rgba8, width, height, target, qualityPreset, false);
        return encoded == null ? null : encoded.blocks();
    }

    /**
     * Encodes one image on the calling thread. Where the native encoder fails, the pure-Java one tries once.
     *
     * @param allowGpu whether BC7 may go to the experimental GPU encoder: only for atlases, which are
     *                 compressed while the game loads. A GPU encode holds the render thread until its
     *                 result is read back, so animation frames re-encoded during play stay on the CPU.
     * @return null if no encoder could, or the format does not do for this image
     */
    public static Encoded encode(String atlasKey, ByteBuffer rgba8, int width, int height,
                                 Target target, int qualityPreset, boolean allowGpu) {
        long requiredBytes = (long) width * height * 4L;
        if (width <= 0 || height <= 0 || rgba8.remaining() < requiredBytes) {
            LOGGER.error("Invalid RGBA input for atlas '{}': {}x{} needs {} bytes, buffer has {}",
                    atlasKey, width, height, requiredBytes, rgba8.remaining());
            return null;
        }
        ENCODES.incrementAndGet();
        ByteBuffer input = toDirect(rgba8);
        boolean exactTransparency = AtlasPolicy.isGuiAtlas(atlasKey);
        // BC7 on the GPU when that experimental path is on and working.
        boolean tryGpu = allowGpu && target == Target.BC7 && GpuCompression.activeEncoder() != null;
        // Invisible texels must not steer block endpoints (white/grey fringes). The BC encoders bleed each
        // block as they read it; the GPU and ASTC ones take the image as it is.
        boolean bleedInEncoder = !exactTransparency && !tryGpu && !target.isAstc();
        if (exactTransparency) {
            // The crosshair inverts by the colour of transparent texels: they must decode as 0.
            ExactTransparency.clearHidden(input, width, height);
        } else if (!bleedInEncoder) {
            bleed(input, width, height);
        }
        ByteBuffer gpu = null;
        if (tryGpu) {
            try {
                gpu = GpuDispatch.encodeBc7(input, width, height, qualityPreset); // null: the CPU has to
            } catch (RuntimeException | LinkageError e) {
                LOGGER.warn("The GPU failed to compress '{}'; the CPU does it", atlasKey, e);
            }
        }
        Encoded encoded = gpu != null ? new Encoded(gpu, Encoder.GPU) : onCpu(atlasKey, target, input, width, height, qualityPreset, bleedInEncoder);
        if (encoded == null) {
            LOGGER.warn("Compression failed for atlas '{}' ({} path) on every backend", atlasKey, target);
            return null;
        }
        ByteBuffer compressed = encoded.blocks();
        if (target == Target.BC1_ALPHA) {
            // null when the result would look worse than the floor: the caller encodes BC7 instead.
            compressed = punchThrough(atlasKey, toDirect(compressed), input, width, height);
            if (compressed == null) {
                return null;
            }
        }
        if (exactTransparency && target == Target.BC7) {
            compressed = writableCopy(compressed);
            int fixed = ExactTransparency.fixBc7(compressed, input, width, height);
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Atlas '{}' ({}x{}): {} block(s) re-encoded so transparent texels decode as exactly 0.",
                    atlasKey, width, height, fixed);
        }
        return new Encoded(toDirect(compressed), encoded.encoder());
    }

    /** Gives the invisible texels of each 4x4 block the mean colour of its visible ones, in place. */
    static void bleed(ByteBuffer rgba, int width, int height) {
        if (!AtlasKernel.bleed(rgba, width, height)) {
            TransparentTexelBleed.apply(rgba, width, height);
        }
    }

    /**
     * Blocks of an image as it is, made on this thread: by the native encoder, and in Java without it or where it fails.
     *
     * @param what  the image is of, for the log
     * @param input a direct buffer; with {@code bleed} an encoder may change it
     * @param bleed see {@link #encode(CompressionBackend, Target, ByteBuffer, int, int, int, boolean)}
     * @return null when neither can
     */
    static Encoded onCpu(String what, Target target, ByteBuffer input, int width, int height, int quality, boolean bleed) {
        if (TesseraRuntime.isNativeActive() && input.isDirect()) {
            try {
                ByteBuffer blocks = encode(TesseraRuntime.backend(), target, input, width, height, quality, bleed);
                if (blocks != null) {
                    return new Encoded(blocks, Encoder.NATIVE);
                }
                nativeFailed(what, null);
            } catch (RuntimeException | LinkageError e) {
                nativeFailed(what, e);
            }
        }
        ByteBuffer blocks = encode(TesseraRuntime.softwareBackend(), target, input, width, height, quality, bleed);
        return blocks == null ? null : new Encoded(blocks, Encoder.SOFTWARE);
    }

    private static void nativeFailed(String what, Throwable why) {
        if (NATIVE_FAILED.compareAndSet(false, true)) { // it may be every frame of an animation
            LOGGER.warn("The native encoder failed on '{}'; the one in Java does what it cannot", what, why);
        }
    }

    /** Whether some blocks may be from Java although there is a native encoder: not to be kept as if they were its own. */
    static boolean nativeFailed() {
        return NATIVE_FAILED.get();
    }

    private static ByteBuffer writableCopy(ByteBuffer buffer) {
        if (buffer.isDirect() && !buffer.isReadOnly()) {
            return buffer.slice().order(ByteOrder.LITTLE_ENDIAN);
        }
        ByteBuffer copy = ByteBuffer.allocateDirect(buffer.remaining()).order(ByteOrder.LITTLE_ENDIAN);
        copy.put(buffer.duplicate()).flip();
        return copy;
    }

    /** @param bleed whether the BC encoders give invisible texels another colour (see {@link #bleed}); the ASTC ones never do */
    static ByteBuffer encode(CompressionBackend backend, Target target, ByteBuffer input, int width,
                             int height, int quality, boolean bleed) {
        return switch (target) {
            case BC7 -> backend.compressBc7(input, width, height, quality, bleed);
            // BC1_ALPHA starts from the opaque encode; the alpha is added afterwards.
            case BC1, BC1_ALPHA -> backend.compressBc1(input, width, height, quality, bleed);
            case ASTC_4X4, ASTC_6X6 -> backend.compressAstc(input, width, height, target.blockWidth(), target.blockHeight(), quality);
        };
    }

    /**
     * Below this PSNR (visible texels' colour) a punch-through encode is refused and the atlas is
     * encoded as BC7 instead. BC1 lands well above it on Minecraft's pixel art; a detailed,
     * smoothly shaded texture pack may not.
     */
    static final double MIN_PUNCH_THROUGH_PSNR = 32.0;

    private static ByteBuffer punchThrough(String atlasKey, ByteBuffer opaqueBlocks, ByteBuffer input, int width, int height) {
        double psnr = AtlasKernel.punchThrough(input, width, height, opaqueBlocks);
        Bc1PunchThrough.Result result = psnr >= 0 ? new Bc1PunchThrough.Result(opaqueBlocks, psnr)
                : Bc1PunchThrough.encode(input, width, height, opaqueBlocks);
        if (result == null) {
            return null;
        }
        if (result.visiblePsnr() < MIN_PUNCH_THROUGH_PSNR) {
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Atlas '{}': BC1 with 1-bit alpha reaches {} dB (floor {}); encoding BC7 instead.",
                    atlasKey, String.format("%.1f", result.visiblePsnr()), MIN_PUNCH_THROUGH_PSNR);
            return null;
        }
        return result.blocks();
    }

    private static ByteBuffer toDirect(ByteBuffer buffer) {
        if (buffer.isDirect()) {
            return buffer.slice().order(ByteOrder.LITTLE_ENDIAN);
        }
        ByteBuffer direct = ByteBuffer.allocateDirect(buffer.remaining()).order(ByteOrder.LITTLE_ENDIAN);
        direct.put(buffer.duplicate()).flip();
        return direct;
    }
}

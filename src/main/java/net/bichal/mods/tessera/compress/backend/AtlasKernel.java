package net.bichal.mods.tessera.compress.backend;

import net.bichal.mods.tessera.util.TesseraHasher;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

/**
 * The texel work around the encoders, in the native bridge ({@code native/atlas_kernel.cpp}): sprite
 * digest, sprite mip levels, atlas assembly, mip chain, transparent texel bleed, one-bit alpha, animation frames. It runs once per resource reload, mostly
 * before the JIT has compiled the Java versions, which take 20 to 100 times longer then than once warm.
 *
 * <p>Every method says whether it did the work: without the bridge none does, and callers use their
 * Java version, which gives the same texels.
 */
public final class AtlasKernel {

    /** Ints per sprite in {@link Sprites#places}: kPlaceInts in tessera_bridge.cpp. */
    public static final int PLACE_INTS = 6;

    private AtlasKernel() {
    }

    public static boolean available() {
        return TesseraRuntime.isNativeActive();
    }

    /**
     * An atlas's sprites as the native side reads them. It reads the images' own memory: they must stay
     * open until the call returns.
     */
    public static final class Sprites {
        private final long[] addresses;
        private final int[] places;

        public Sprites(int count) {
            addresses = new long[count];
            places = new int[count * PLACE_INTS];
        }

        /**
         * @param address first texel (RGBA8) of the sprite's frame, in native memory
         * @param stride  texels from one row to the next
         * @param x       left edge of the padded sprite in the atlas; {@code y} its top one
         * @param width   without padding, as {@code height}
         */
        public void set(int index, long address, int stride, int x, int y, int width, int height, int padding) {
            addresses[index] = address;
            int at = index * PLACE_INTS;
            places[at] = x;
            places[at + 1] = y;
            places[at + 2] = width;
            places[at + 3] = height;
            places[at + 4] = padding;
            places[at + 5] = stride;
        }

        /** Of each sprite, {@link #PLACE_INTS} numbers: its corner, its size without padding, the padding, and the stride. */
        public int[] places() {
            return places.clone();
        }
    }

    /**
     * @param hex   128-bit digest of every sprite's place and texels, in order
     * @param alpha what their alpha holds: an ordinal of {@code AtlasFormats.Alpha}
     */
    public record Digest(String hex, int alpha) {
    }

    /** {@code null} without the bridge, or when it refuses the sprites. */
    public static Digest digest(Sprites sprites) {
        long[] digest = new long[2];
        int alpha = available()
                ? JniCompressionBackend.nativeDigestSprites(sprites.addresses, sprites.places, digest) : -1;
        HexFormat hex = HexFormat.of();
        return alpha < 0 ? null : new Digest(hex.toHexDigits(digest[0]) + hex.toHexDigits(digest[1]), alpha);
    }

    /**
     * Digest of some buffers of whole ints, in order, from the position of each one to its limit: the bridge's
     * where there is one, else SHA-256.
     */
    public static String digest(List<ByteBuffer> buffers) {
        Sprites sprites = new Sprites(buffers.size());
        for (int i = 0; i < buffers.size(); i++) {
            ByteBuffer buffer = buffers.get(i);
            int ints = buffer.remaining() / Integer.BYTES;
            if (ints > 0 && buffer.isDirect()) { // else the bridge refuses them
                sprites.set(i, MemoryUtil.memAddress(buffer), ints, i, 0, ints, 1, 0);
            }
        }
        Digest digest = digest(sprites);
        if (digest != null) {
            return digest.hex();
        }
        MessageDigest sha = TesseraHasher.newDigest();
        for (ByteBuffer buffer : buffers) {
            sha.update(ByteBuffer.allocate(Integer.BYTES).putInt(0, buffer.remaining()));
            sha.update(buffer.duplicate());
        }
        return TesseraHasher.hex(sha);
    }

    /** Copies the sprites, padding filled in, over a zeroed {@code width x height} RGBA8 atlas at the start of {@code atlas}. */
    public static boolean assemble(Sprites sprites, ByteBuffer atlas, int width, int height) {
        return available() && sprites != null && atlas != null && atlas.isDirect() && !atlas.isReadOnly()
                && JniCompressionBackend.nativeAssembleSprites(sprites.addresses, sprites.places, atlas, width, height) == 0;
    }

    /**
     * Fills in the levels after the base of a mip chain stored level after level from the start of {@code chain}.
     *
     * @param levels how many, the base included
     */
    public static boolean buildMipChain(ByteBuffer chain, int width, int height, int levels) {
        return available() && chain != null && chain.isDirect() && !chain.isReadOnly()
                && JniCompressionBackend.nativeBuildMipChain(chain, width, height, levels) == 0;
    }

    /**
     * Fills in a sprite's mip levels: {@code SpriteMips.filter}, on the images' own memory.
     *
     * @param levels  address of each level's RGBA8 texels
     * @param layout  width and height of the image, width and height of a frame, and the flags of {@code SpriteMips}
     * @param linear  sRGB bytes in linear light, and {@code encoded} back: direct, from their start
     */
    public static boolean filterSprite(long[] levels, int[] layout, float[] weights, FloatBuffer linear, ByteBuffer encoded) {
        return available() && JniCompressionBackend.nativeFilterSprite(levels, layout, weights, linear, encoded) == 0;
    }

    /**
     * Builds frames of an animated sprite, blended steps included, and hashes each one.
     *
     * @param image   the sprite's image at one mip level, at the position of a direct buffer
     * @param mapX    per column of the frames to build, its offset from a frame's left edge; {@code mapY} per row
     * @param corners per frame: x, y of the frame shown and x, y of the next one, in the image
     * @param weights per frame: how much of the next one, or negative for none
     * @param blend   an ordinal of {@code AnimationFrames.Blend}
     * @param seed    what each content hash starts from
     * @param dst     receives the frames from its position on, one after the other
     */
    public static boolean buildFrames(ByteBuffer image, int stride, int imageHeight, int[] mapX, int[] mapY,
                                      int[] corners, double[] weights, int blend, long seed, ByteBuffer dst,
                                      long[] hashes) {
        return available() && image != null && dst != null && image.isDirect() && dst.isDirect() && !dst.isReadOnly()
                && JniCompressionBackend.nativeBuildFrames(
                        image.slice(), stride, imageHeight, mapX, mapY, corners, weights, blend, seed, dst.slice(), hashes) == 0;
    }

    /**
     * {@code Bc1PunchThrough.encode}, in place over {@code blocks}, an opaque BC1 encode of {@code rgba}.
     *
     * @return PSNR of the visible texels, or -1 when it did nothing
     */
    public static double punchThrough(ByteBuffer rgba, int width, int height, ByteBuffer blocks) {
        return available() && rgba != null && blocks != null && rgba.isDirect() && blocks.isDirect() && !blocks.isReadOnly()
                ? JniCompressionBackend.nativePunchThrough(rgba.slice(), width, height, blocks.slice()) : -1.0;
    }

    /** {@code TransparentTexelBleed.apply}, in place, over the image at the position of {@code rgba}. */
    public static boolean bleed(ByteBuffer rgba, int width, int height) {
        return available() && rgba != null && rgba.isDirect() && !rgba.isReadOnly()
                && JniCompressionBackend.nativeBleed(rgba.slice(), width, height) == 0;
    }
}

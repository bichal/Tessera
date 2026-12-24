package net.bichal.mods.tessera.selftest;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** What the bound texture holds, as the driver decodes it, and how far that is from what it should. */
final class Pixels {

    private Pixels() {
    }

    /** A level's width, height, format... */
    static int parameter(int level, int what) {
        return GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, what);
    }

    /** A level as RGBA8 (ABGR as an int), to be freed. */
    static ByteBuffer read(int level, int width, int height) {
        return read(GL11.GL_TEXTURE_2D, level, width, height);
    }

    /** @param image the texture's target, or one of the faces of a cube */
    static ByteBuffer read(int image, int level, int width, int height) {
        ByteBuffer pixels = MemoryUtil.memAlloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        intoMemory(() -> GL11.glGetTexImage(image, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels));
        return pixels;
    }

    /** Runs a read whose destination is an address, one row after another, and not the buffer the game may have bound. */
    static void intoMemory(Runnable read) {
        int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
        GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
        read.run();
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
    }

    /** The mean squared error of any number of texels. */
    static final class Error {

        /** In place of infinity, so that it can be averaged. */
        static final double SAME = 99;

        private double squared;
        private long values;

        void add(double difference) {
            squared += difference * difference;
            values++;
        }

        void add(int expected, int actual) {
            addColour(expected, actual);
            add((expected >>> 24) - (actual >>> 24));
        }

        /** Without the alpha. */
        void addColour(int expected, int actual) {
            for (int shift = 0; shift < 24; shift += 8) {
                add((expected >>> shift & 0xFF) - (actual >>> shift & 0xFF));
            }
        }

        long values() {
            return values;
        }

        double psnr() {
            return squared == 0 ? SAME : 10 * Math.log10(255.0 * 255.0 * values / squared);
        }
    }
}

package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compress.gpu.GpuBlocks;
import net.bichal.mods.tessera.compress.gpu.GpuEncodeJob;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.config.Config;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

/** {@code everythingOnGpu}: a {@link LooseTexture}, encoded and checked by the GPU from the texture itself. */
final class LooseGpuTask implements GpuPipeline.Task {

    private final LooseTexture texture;
    private final Runnable done;
    /** A face of a cube map cannot be read like a texture: each has a copy of its own meanwhile. */
    private final int[] copies = new int[6];
    private final GpuEncodeJob[] jobs;
    /** The blocks of each, taken over from its job. */
    private final int[] buffers = new int[6];
    private boolean good;

    /** @param done runs when the GPU is through with it, whatever came of it */
    LooseGpuTask(LooseTexture texture, Runnable done) {
        this.texture = texture;
        this.done = done;
        this.jobs = new GpuEncodeJob[texture.faces()];
    }

    private boolean current() {
        return !texture.outdated() && texture.candidate().glId() == texture.glId();
    }

    @Override
    public boolean advance(int budget) {
        if (!current()) {
            return true;
        }
        for (int face = 0; face < jobs.length; face++) {
            if (jobs[face] == null) {
                int glId = texture.glId(), width = texture.width(), height = texture.height();
                int source = texture.cube() ? copies[face] = GpuBlocks.copyOfFace(glId, face, width, height) : glId;
                jobs[face] = new GpuEncodeJob(source, width, height, texture.levels(), texture.target(), true,
                        GpuBlocks.effort(texture.target(), Config.get(Config.COMPRESSION_QUALITY)), LooseEncoder.MIN_PSNR, LooseEncoder.MIN_MIP_PSNR);
            }
            if (!jobs[face].drawn()) {
                jobs[face].draw(budget);
                return false;
            }
        }
        for (GpuEncodeJob job : jobs) {
            switch (job.verdict()) {
                case RUNNING -> {
                    return false;
                }
                case POOR -> {
                    LooseTextures.countRefused();
                    return true;
                }
                case BROKEN -> throw new IllegalStateException("this GPU does not encode " + texture.target() + " right ("
                        + texture.name() + ": " + job.detail() + ")");
                case GOOD -> {
                }
            }
        }
        good = true;
        return true;
    }

    @Override
    public void finished() {
        if (good && current()) {
            texture.replace((face, level) -> {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffers[face]);
                GL13.glCompressedTexImage2D(texture.face(face), level, texture.target().glFormat(), texture.width(level), texture.height(level),
                        0, jobs[face].bytes(level), jobs[face].offset(level));
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            });
            GpuPipeline.countEncoded();
        }
        GL15.glDeleteBuffers(buffers);
        done.run();
    }

    @Override
    public void failed(String why) {
        texture.candidate().seen().handled = false; // the CPU takes it the next time
        GL15.glDeleteBuffers(buffers);
        done.run();
    }

    @Override
    public void release() {
        for (int face = 0; face < jobs.length; face++) {
            if (jobs[face] != null) {
                if (good) {
                    buffers[face] = jobs[face].takeBuffer();
                }
                jobs[face].release();
            }
        }
        if (texture.cube()) {
            GL11.glDeleteTextures(copies);
        }
    }
}

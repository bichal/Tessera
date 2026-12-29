package net.bichal.mods.tessera.compress.gpu;

import org.lwjgl.opengl.GL32;

/**
 * Tells when the GPU has done everything it was given before this was made. It lets go of itself once it is asked and the answer
 * is not {@link State#BUSY}; until then {@link #delete()} does. Render thread.
 */
public final class GlFence {

    public enum State {
        BUSY, DONE,
        /** Nothing says when: the driver did not make it, or cannot wait for it. */
        FAILED
    }

    private long sync = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
    private State last = sync == 0L ? State.FAILED : State.BUSY;

    /** @param nanos how long to wait at most */
    public State state(long nanos) {
        if (last == State.BUSY) {
            int state = GL32.glClientWaitSync(sync, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, nanos);
            if (state != GL32.GL_TIMEOUT_EXPIRED) {
                last = state == GL32.GL_WAIT_FAILED ? State.FAILED : State.DONE;
                delete();
            }
        }
        return last;
    }

    /** Safe to call again. */
    public void delete() {
        if (sync != 0L) {
            GL32.glDeleteSync(sync);
            sync = 0L;
            if (last == State.BUSY) {
                last = State.FAILED;
            }
        }
    }

    public static void delete(GlFence fence) {
        if (fence != null) {
            fence.delete();
        }
    }
}

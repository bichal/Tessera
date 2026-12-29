package net.bichal.mods.tessera.compress.gpu;

import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.GpuTextureSupport;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;

import java.util.Locale;

/**
 * What {@code gpuCompression} needs from the context: compute shaders and shader storage buffers for
 * {@link ComputeBc7Encoder}, {@code glCopyImageSubData} for the frames, and BC7. Frame banking itself
 * ({@link #supportsCopyImage()}) only needs {@code glCopyImageSubData} on a real hardware OpenGL context.
 *
 * <p>{@code GL.getCapabilities()} belongs to the thread that has the context: {@link #detect()} runs on
 * the render thread.
 */
public record GpuCapabilities(boolean supported, String reason, String renderer) {

    private static volatile GpuCapabilities detected;
    private static volatile Boolean software;
    private static volatile Boolean copyImage;
    private static volatile int maxTextureSize;

    /** Whether the current OpenGL context is a CPU software rasteriser (llvmpipe, SwiftShader, GDI Generic, etc.). */
    public static boolean softwareRenderer() {
        // Without a context, LWJGL does not throw: it ends the game. The same goes for the others here.
        if (Vulkan.active()) {
            return false;
        }
        Boolean cached = software;
        if (cached != null) {
            return cached;
        }
        try {
            String renderer = GL11.glGetString(GL11.GL_RENDERER);
            String vendor = GL11.glGetString(GL11.GL_VENDOR);
            if (renderer == null && vendor == null) {
                return false;
            }
            String text = ((renderer != null ? renderer : "") + " " + (vendor != null ? vendor : "")).toLowerCase(Locale.ROOT);
            boolean sw = text.contains("llvmpipe") || text.contains("softpipe") || text.contains("swrast")
                    || text.contains("swiftshader") || text.contains("microsoft basic render")
                    || text.contains("gdi generic") || text.contains("apple software");
            software = sw;
            return sw;
        } catch (Throwable noContext) {
            return false;
        }
    }

    /**
     * Whether this context can perform GPU-to-GPU {@code glCopyImageSubData} without requiring compute
     * shaders, SSBOs, or BC7 (OpenGL 4.3 or {@code GL_ARB_copy_image}, hardware OpenGL only). Render thread.
     */
    public static boolean supportsCopyImage() {
        if (Vulkan.active()) {
            return false;
        }
        Boolean cached = copyImage;
        if (cached != null) {
            return cached;
        }
        try {
            var caps = GL.getCapabilities();
            boolean result = !softwareRenderer() && (caps.OpenGL43 || caps.GL_ARB_copy_image);
            copyImage = result;
            return result;
        } catch (Throwable noContext) {
            return false;
        }
    }

    /** Driver's {@code GL_MAX_TEXTURE_SIZE}, or what Vulkan's device has, cached on the render thread (at least 1024 on OpenGL 3.2+). */
    public static int maxTextureSize() {
        int cached = maxTextureSize;
        if (cached > 0) {
            return cached;
        }
        try {
            int size = Math.max(1024, Vulkan.active() ? Vulkan.maxTextureSize() : GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE));
            maxTextureSize = size;
            return size;
        } catch (Throwable noContext) {
            return 2048;
        }
    }

    /** Drains any pre-existing GL errors so a subsequent check reflects only Tessera's call. */
    public static void clearGlErrors() {
        for (int i = 0; i < 16 && !Vulkan.active() && GL11.glGetError() != GL11.GL_NO_ERROR; i++) {
            // drain queue
        }
    }

    /** Render thread only. Detects once and caches; later calls return the cached result. */
    public static GpuCapabilities detect() {
        GpuCapabilities cached = detected;
        if (cached != null) {
            return cached;
        }
        if (Vulkan.active()) {
            return new GpuCapabilities(false, "the game draws with Vulkan", "");
        }
        GpuCapabilities result;
        try {
            var caps = GL.getCapabilities();
            String renderer = String.valueOf(GL11.glGetString(GL11.GL_RENDERER));
            if (softwareRenderer()) {
                result = new GpuCapabilities(false, "software OpenGL renderer", renderer);
            } else if (!(caps.OpenGL43 || caps.GL_ARB_compute_shader)) {
                result = new GpuCapabilities(false, "no compute shaders (needs OpenGL 4.3)", renderer);
            } else if (!(caps.OpenGL43 || caps.GL_ARB_shader_storage_buffer_object)) {
                result = new GpuCapabilities(false, "no shader storage buffers", renderer);
            } else if (!(caps.OpenGL43 || caps.GL_ARB_copy_image)) {
                result = new GpuCapabilities(false, "no glCopyImageSubData", renderer);
            } else if (!GpuTextureSupport.BC7.isSupported()) {
                result = new GpuCapabilities(false, "the driver has no BC7", renderer);
            } else {
                result = new GpuCapabilities(true, "", renderer);
            }
        } catch (Throwable noContext) {
            // No context on this thread: not cached, the render thread answers later.
            return new GpuCapabilities(false, "not detected yet", "");
        }
        detected = result;
        return result;
    }
}

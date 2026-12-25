package net.bichal.mods.tessera.compress.gpu;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * A shader program of the GPU pipeline, in GLSL 1.50 so that every OpenGL 3.2 driver takes it. Drivers that can
 * compile in the background do: {@link #ready} says when it is done. Render thread.
 */
public final class GpuProgram {

    /** {@code GL_COMPLETION_STATUS} of {@code KHR_parallel_shader_compile} and its ARB twin. */
    private static final int COMPLETION_STATUS = 0x91B1;

    private final String name;
    private final int[] shaders = new int[2];
    private final Map<String, Integer> uniforms = new HashMap<>();
    private final boolean inBackground;
    private int id;
    private boolean linked;
    /** What the driver said when it did not take it. */
    private String refused;

    /** @param output the fragment shader's output variable */
    public GpuProgram(String name, String vertex, String fragment, String output) {
        this(name, vertex, fragment, output, null);
    }

    public GpuProgram(String name, String vertex, String fragment, String output, String attribute) {
        this.name = name;
        var caps = GL.getCapabilities();
        inBackground = caps.GL_KHR_parallel_shader_compile || caps.GL_ARB_parallel_shader_compile;
        try {
            id = GL20.glCreateProgram();
            if (id == 0) {
                throw new IllegalStateException("Could not create " + name);
            }
            String[] sources = {vertex, fragment};
            for (int i = 0; i < sources.length; i++) {
                shaders[i] = GL20.glCreateShader(i == 0 ? GL20.GL_VERTEX_SHADER : GL20.GL_FRAGMENT_SHADER);
                if (shaders[i] == 0) {
                    throw new IllegalStateException("Could not create shader for " + name);
                }
                GL20.glShaderSource(shaders[i], sources[i]);
                GL20.glCompileShader(shaders[i]);
                GL20.glAttachShader(id, shaders[i]);
            }
            if (attribute != null) {
                GL20.glBindAttribLocation(id, 0, attribute);
            }
            GL30.glBindFragDataLocation(id, 0, output);
            GL20.glLinkProgram(id);
        } catch (RuntimeException | Error failure) {
            delete();
            throw failure;
        }
    }

    /** Whether it can be used now. Throws when the driver does not take it. */
    public boolean ready() {
        if (linked) {
            return true;
        }
        if (refused != null) {
            throw new IllegalStateException(refused);
        }
        if (inBackground && GL20.glGetProgrami(id, COMPLETION_STATUS) == GL11.GL_FALSE) {
            return false;
        }
        finishLink();
        return true;
    }

    private void finishLink() {
        if (GL20.glGetProgrami(id, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            StringBuilder log = new StringBuilder(GL20.glGetProgramInfoLog(id));
            for (int shader : shaders) {
                log.append('\n').append(GL20.glGetShaderInfoLog(shader));
            }
            delete();
            refused = "shader " + name + " does not compile: " + log.toString().strip();
            throw new IllegalStateException(refused);
        }
        for (int i = 0; i < shaders.length; i++) {
            GL20.glDeleteShader(shaders[i]);
            shaders[i] = 0; // which delete() may be told to delete again
        }
        linked = true;
    }

    /** Makes it the current one, waiting for it if needed. */
    public void use() {
        if (!linked) {
            finishLink(); // LINK_STATUS itself waits, even with parallel compilation
        }
        GL20.glUseProgram(id);
    }

    private int at(String uniform) {
        return uniforms.computeIfAbsent(uniform, key -> GL20.glGetUniformLocation(id, key));
    }

    public void set(String uniform, int value) {
        GL20.glUniform1i(at(uniform), value);
    }

    public void set(String uniform, int x, int y) {
        GL20.glUniform2i(at(uniform), x, y);
    }

    public void set(String uniform, float x, float y) {
        GL20.glUniform2f(at(uniform), x, y);
    }

    public void delete() {
        if (id != 0) {
            GL20.glDeleteProgram(id);
            for (int i = 0; i < shaders.length; i++) {
                if (shaders[i] != 0) {
                    GL20.glDeleteShader(shaders[i]);
                    shaders[i] = 0;
                }
            }
            id = 0;
        }
    }

    /** A shader file next to this class. */
    static String source(String file) {
        try (InputStream in = GpuProgram.class.getResourceAsStream(file)) {
            if (in == null) {
                throw new IllegalStateException(file + " is missing from the jar");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }
}

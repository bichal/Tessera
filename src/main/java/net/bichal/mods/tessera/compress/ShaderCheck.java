package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Tries the rewritten shaders before the game does, which crashes on one that does not compile. */
final class ShaderCheck {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/ShaderCheck");

    /** The shaders of ours the driver has taken: each reload compiles them again. */
    private static final Set<List<Integer>> ACCEPTED = new HashSet<>();

    private ShaderCheck() {
    }

    /**
     * Whether the driver compiles what Tessera made of some shaders, which together are a program if there are several. The game
     * stops with a crash when it does not compile one, so it is tried before the game does; what it was before is used then, and the
     * module is turned off. Render thread.
     */
    static boolean accepted(List<String> sources, List<String> patched) {
        List<Integer> key = patched.stream().map(String::hashCode).toList();
        if (ACCEPTED.contains(key)) {
            return true;
        }
        String wrong = complaint(Health.breaks("GLSL") ? patched.stream().map(source -> source + "\nbroken").toList() : patched);
        if (wrong == null) {
            ACCEPTED.add(key);
            return true;
        }
        if (complaint(sources) == null) { // else it was wrong before
            LOGGER.error("The driver does not take a shader of Tessera's: {}", wrong);
            Health.fail(Module.SHADERS, "the graphics driver does not take one of its shaders", null);
        }
        return false;
    }

    /** What the driver has against some shaders, or null. */
    private static String complaint(List<String> sources) {
        int program = GL20.glCreateProgram();
        int[] shaders = new int[sources.size()];
        try {
            for (int i = 0; i < shaders.length; i++) {
                shaders[i] = GL20.glCreateShader(sources.get(i).contains("gl_Position") ? GL20.GL_VERTEX_SHADER : GL20.GL_FRAGMENT_SHADER);
                GL20.glShaderSource(shaders[i], sources.get(i));
                GL20.glCompileShader(shaders[i]);
                if (GL20.glGetShaderi(shaders[i], GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                    return "it does not compile: " + GL20.glGetShaderInfoLog(shaders[i], 2000);
                }
                GL20.glAttachShader(program, shaders[i]);
            }
            if (shaders.length > 1) {
                GL20.glLinkProgram(program);
                if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                    return "they do not link: " + GL20.glGetProgramInfoLog(program, 2000);
                }
            }
            return null;
        } finally {
            GL20.glDeleteProgram(program);
            for (int shader : shaders) {
                GL20.glDeleteShader(shader); // 0 is ignored
            }
        }
    }
}

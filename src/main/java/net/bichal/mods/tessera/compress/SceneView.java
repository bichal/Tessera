package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.Window;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.List;

/**
 * Tells the shaders of {@link SurfaceShaders} where the camera is while the world is drawn, in a table of six colours:
 * what turns a place on the screen and a depth into one in the world, and which block the camera is in. Render thread.
 */
public final class SceneView {

    private static final int TEXELS = 6;
    private static final FloatBuffer DATA = MemoryUtil.memCallocFloat(TEXELS * 4);
    private static final Matrix4f PROJECTION = new Matrix4f();
    private static boolean projected;
    private static int texture;
    private static boolean drawing;
    /** Whether the texture has more than the camera's row. */
    private static boolean patched;

    private SceneView() {
    }

    /** What the world is about to be drawn with, where that is not known by {@link #begin}. */
    public static void projection(Matrix4fc projection) {
        PROJECTION.set(projection);
        projected = true;
    }

    public static void begin(Matrix4fc rotation, double x, double y, double z) {
        if (projected) {
            begin(PROJECTION, rotation, x, y, z);
            projected = false;
        }
    }

    /**
     * The world is drawn from now on.
     *
     * @param projection of the game, with the view bobbing in it
     * @param rotation   of the camera
     */
    public static void begin(Matrix4fc projection, Matrix4fc rotation, double x, double y, double z) {
        if (texture == 0 || !TextureFiltering.surfaces()) {
            return;
        }
        Health.guard(Module.SHADERS, () -> {
            Window window = Minecraft.getInstance().getWindow();
            if (fill(DATA, projection, rotation, x, y, z, window.getWidth(), window.getHeight())) {
                drawing = true;
                update();
            }
        });
    }

    public static void end() {
        if (drawing) {
            drawing = false;
            DATA.put(3, 0.0F);
            update();
        }
    }

    /**
     * A point of the screen and its depth, clip.w, give one of the world: three rows of the matrix say what clip.x, clip.y and clip.w
     * are of it, and so the other way round. The depth buffer's own numbers, which each version has in another order, stay out of it.
     */
    static boolean fill(FloatBuffer data, Matrix4fc projection, Matrix4fc rotation, double x, double y, double z, int width, int height) {
        Matrix4f all = new Matrix4f(projection).mul(rotation);
        Matrix3f back = new Matrix3f(all.m00(), all.m01(), all.m03(), all.m10(), all.m11(), all.m13(), all.m20(), all.m21(), all.m23());
        if (Math.abs(back.determinant()) < 1e-12F || width <= 0 || height <= 0) {
            return false;
        }
        back.invert();
        Vector3f eye = back.transform(new Vector3f(-all.m30(), -all.m31(), -all.m33()));
        put(data, 0, back.m00(), back.m01(), back.m02(), 1.0F);
        put(data, 1, back.m10(), back.m11(), back.m12(), 1.0F / width);
        put(data, 2, back.m20(), back.m21(), back.m22(), 1.0F / height);
        put(data, 3, eye.x, eye.y, eye.z, 0.0F);
        double blockX = Math.floor(x), blockY = Math.floor(y), blockZ = Math.floor(z);
        put(data, 4, (float) (x - blockX), (float) (y - blockY), (float) (z - blockZ), GroundMap.ready() ? 1.0F : 0.0F);
        put(data, 5, (long) blockX & 0xFFFF, (long) blockY & 0xFFFF, (long) blockZ & 0xFFFF, 0.0F);
        return true;
    }

    private static void put(FloatBuffer data, int texel, float x, float y, float z, float w) {
        data.put(texel * 4, x).put(texel * 4 + 1, y).put(texel * 4 + 2, z).put(texel * 4 + 3, w);
    }

    /** Lets go of what {@link #patches} has put there. */
    static void stop() {
        if (patched) {
            patched = false;
            empty();
        }
    }

    /** Puts under the camera's row one for each of these ({@link TexturePatches}). */
    static void patches(List<float[]> rows) {
        int width = Math.max(TEXELS, TexturePatches.FLOATS / 4), height = 1 + rows.size();
        FloatBuffer all = MemoryUtil.memCallocFloat(width * height * 4);
        patched = true;
        try {
            for (int i = 0; i < rows.size(); i++) {
                all.put((i + 1) * width * 4, rows.get(i));
            }
            ShaderUnits.fill(texture, ShaderUnits.viewUnit(), () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F,
                    width, height, 0, GL11.GL_RGBA, GL11.GL_FLOAT, all));
        } finally {
            MemoryUtil.memFree(all);
        }
    }

    private static void update() {
        ShaderUnits.update(texture, ShaderUnits.viewUnit(), TEXELS, 1, DATA);
    }

    /** Until the world is drawn, the shaders read that it is not. */
    static void bindEmpty() {
        texture = GL11.glGenTextures();
        empty();
    }

    private static void empty() {
        ShaderUnits.fill(texture, ShaderUnits.viewUnit(), () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F,
                TEXELS, 1, 0, GL11.GL_RGBA, GL11.GL_FLOAT, DATA));
    }

    static void bind() {
        ShaderUnits.bind(ShaderUnits.viewUnit(), texture, 0);
    }
}

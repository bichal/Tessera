package net.bichal.mods.tessera.world;

//? <1.21.10 {
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import net.bichal.mods.tessera.compat.GameVersions;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;

import java.lang.reflect.Field;
import java.util.List;
//?}

/** Up to 1.21.4: the shaders the game draws the chunk layers with: solid, cutout with mipmaps, cutout, translucent and tripwire. */
final class LayerShader {

    private LayerShader() {
    }

    //? <1.21.10 {
    /** 1.21.2 to 1.21.4 run what is built for 1.21.1, where some of what has to do with this has another name. */
    static final boolean RENAMED = List.of("1.21.2", "1.21.3", "1.21.4").contains(GameVersions.current());

    /** What decides where a vertex goes. */
    static final List<String> FILES = RENAMED
            ? List.of("core/terrain.vsh", "core/rendertype_solid.json", "core/rendertype_cutout.json", "core/rendertype_cutout_mipped.json",
                    "core/rendertype_translucent.json", "core/rendertype_tripwire.json", "include/fog.glsl", "include/light.glsl")
            : List.of("core/rendertype_solid.vsh", "core/rendertype_cutout.vsh", "core/rendertype_cutout_mipped.vsh",
                    "core/rendertype_translucent.vsh", "core/rendertype_tripwire.vsh",
                    "core/rendertype_solid.json", "core/rendertype_cutout.json", "core/rendertype_cutout_mipped.json",
                    "core/rendertype_translucent.json", "core/rendertype_tripwire.json",
                    "include/fog.glsl", "include/light.glsl");

    private static final Object[] SEEN = new Object[5];
    private static final Uniform[] OFFSETS = new Uniform[5];

    /** Where the shader in use takes the place of what it draws from. Null if it is not the game's for this layer. */
    static Uniform offset(int layer) throws ReflectiveOperationException {
        if (RENAMED) {
            return named(layer);
        }
        ShaderInstance expected = switch (layer) {
            case 0 -> GameRenderer.getRendertypeSolidShader();
            case 1 -> GameRenderer.getRendertypeCutoutMippedShader();
            case 2 -> GameRenderer.getRendertypeCutoutShader();
            case 3 -> GameRenderer.getRendertypeTranslucentShader();
            default -> GameRenderer.getRendertypeTripwireShader();
        };
        return expected == null || expected != RenderSystem.getShader() ? null : expected.CHUNK_OFFSET;
    }

    private static Uniform named(int layer) throws ReflectiveOperationException {
        Object shader = RenderSystem.class.getMethod("getShader").invoke(null);
        if (shader != SEEN[layer]) {
            OFFSETS[layer] = null;
            for (Field field : shader.getClass().getFields()) {
                if (field.getType() == Uniform.class && field.get(shader) instanceof Uniform uniform && uniform.getName().equals("ModelOffset")) {
                    OFFSETS[layer] = uniform;
                }
            }
            SEEN[layer] = shader;
        }
        return OFFSETS[layer];
    }
    //?}
}

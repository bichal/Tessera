//? >=1.21.10 && <26.4 {
/*package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.Vulkan;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;

/^*
 * F3+S, which writes the game's textures to files. From 1.21.5 on the game copies them as if they were drawn into, which is
 * not possible with compressed ones: up to 1.21.10 it crashed. The driver decodes them here.
 ^/
public final class AtlasDump {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasDump");

    private AtlasDump() {
    }

    /^* Writes each level of a compressed atlas as {@code <name>_<level>.png}, as the game would; false if it is not compressed. ^/
    public static boolean write(TextureAtlas atlas, Path folder, String name) {
        if (!CompressedAtlases.all().containsKey(atlas)) {
            return false;
        }
        if (Vulkan.active()) {
            LOGGER.info("{} is compressed, and with Vulkan it cannot be written to a file.", name);
            return true;
        }
        int[] size = GameSprites.size(atlas);
        GlTextures.bindTexture(GlTextures.glId(atlas));
        for (int level = 0; size[0] >> level > 0 && size[1] >> level > 0; level++) {
            int width = size[0] >> level, height = size[1] >> level, at = level;
            // One that is not there: past the last, or left out by mipmapStreaming.
            if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_WIDTH) != width) {
                continue;
            }
            try (NativeImage image = new NativeImage(width, height, false)) {
                GlTextures.intoMemory(() -> GL11.nglGetTexImage(GL11.GL_TEXTURE_2D, at, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, image.getPointer()));
                image.writeToFile(folder.resolve(name + "_" + level + ".png"));
            } catch (IOException e) {
                LOGGER.warn("Could not write level {} of {}", level, name, e);
            }
        }
        return true;
    }
}
*///?}

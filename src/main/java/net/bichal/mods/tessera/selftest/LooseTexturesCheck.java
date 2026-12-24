package net.bichal.mods.tessera.selftest;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.Resource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * {@code compressLooseTextures}: every texture of the title screen and of entities (all are loaded for this) still
 * matches its file, and the large ones are compressed.
 */
final class LooseTexturesCheck {

    private static final double MIN_PSNR = 37.9; // LooseTextures' own floor is 38
    /** In the order of OpenGL's faces; the game turns each upside down (CubeMapTexture). */
    private static final String[] CUBE_FACES = {"_1.png", "_3.png", "_5.png", "_4.png", "_0.png", "_2.png"};

    /** The files of the textures {@link #load} loaded, by location. */
    private final Map<String, Resource> sources = new TreeMap<>();

    /** Loads every entity texture, as if a player had met them all, and notes the panorama's files. */
    void load(Minecraft mc) {
        PackFiles.list("textures/entity", ".png")
                .forEach((id, resource) -> {
                    sources.put(id.toString(), resource);
                    mc.getTextureManager().getTexture(id);
                });
        PackFiles.list("textures/gui/title/background", ".png")
                .forEach((id, resource) -> sources.put(id.toString(), resource));
    }

    boolean run(List<String> out) {
        var loaded = GlTextures.loadedTextures(Minecraft.getInstance().getTextureManager());
        int compressed = 0, plain = 0, wrong = 0;
        long before = 0, after = 0;
        double worst = Pixels.Error.SAME;
        String worstName = "none";
        for (var entry : loaded.entrySet()) {
            String name = entry.getKey().toString();
            boolean cube = name.endsWith("/panorama"); // from 1.21.6 on
            if (!cube && !sources.containsKey(name)) {
                continue;
            }
            int glId = GlTextures.glId(entry.getValue());
            int target = cube ? GL13.GL_TEXTURE_CUBE_MAP : GL11.GL_TEXTURE_2D;
            if (cube) {
                GL11.glBindTexture(target, glId);
            } else {
                GlTextures.bindTexture(glId);
            }
            for (int face = 0; face < (cube ? 6 : 1); face++) {
                int image = cube ? GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face : target;
                int width = GL11.glGetTexLevelParameteri(image, 0, GL11.GL_TEXTURE_WIDTH);
                int height = GL11.glGetTexLevelParameteri(image, 0, GL11.GL_TEXTURE_HEIGHT);
                boolean isCompressed = GL11.glGetTexLevelParameteri(image, 0, GL13.GL_TEXTURE_COMPRESSED) != 0;
                before += 4L * width * height;
                after += isCompressed ? GL11.glGetTexLevelParameteri(image, 0, GL13.GL_TEXTURE_COMPRESSED_IMAGE_SIZE)
                        : 4L * width * height;
                compressed += isCompressed ? 1 : 0;
                plain += isCompressed ? 0 : 1;
                String file = cube ? name + CUBE_FACES[face] : name;
                double psnr = psnr(image, width, height, sources.get(file), cube);
                if (psnr < worst) {
                    worst = psnr;
                    worstName = file;
                }
                if (psnr < (isCompressed ? MIN_PSNR : 90)) {
                    out.add(String.format("  %s (%dx%d%s): PSNR %.1f dB against its file", file, width, height,
                            isCompressed ? ", compressed" : "", psnr));
                    wrong++;
                }
            }
            if (cube) {
                GL11.glBindTexture(target, 0);
            }
        }
        out.add(String.format("textures outside atlases: %d compressed, %d as loaded, %d refused; %d KB of %d; worst %.1f dB (%s);"
                + " %d wrong", compressed, plain, LooseTextures.refused(), after / 1024, before / 1024, worst, worstName, wrong));
        return wrong == 0 && compressed > 0 && LooseTextures.compressed() > 0;
    }

    /** The bound texture against its file, over every channel of every texel; 0 if an empty one is not. */
    private static double psnr(int image, int width, int height, Resource file, boolean upsideDown) {
        try (var in = file.open(); var source = NativeImage.read(in)) {
            if (source.getWidth() != width || source.getHeight() != height) {
                return 0;
            }
            ByteBuffer expected = MemoryUtil.memAlloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer actual = Pixels.read(image, 0, width, height);
            try {
                GameSprites.copyImage(source, expected, 0);
                Pixels.Error error = new Pixels.Error();
                for (int i = 0; i < width * height; i++) {
                    int row = i / width;
                    int a = expected.getInt(((upsideDown ? height - 1 - row : row) * width + i % width) * 4);
                    int b = actual.getInt(i * 4);
                    if (a != 0) {
                        error.add(a, b);
                    } else if (b != 0) {
                        return 0;
                    }
                }
                return error.psnr();
            } finally {
                MemoryUtil.memFree(expected);
                MemoryUtil.memFree(actual);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

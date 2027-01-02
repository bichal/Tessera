package net.bichal.mods.tessera.selftest;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.AtlasFormats;
import net.bichal.mods.tessera.atlas.AtlasPolicy;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.ShaderMods;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.CompressedAtlases;
import net.bichal.mods.tessera.compress.CompressionPipeline;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.compress.SpriteImages;
import net.bichal.mods.tessera.compress.TextureFiltering;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.compress.backend.TesseraRuntime;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.MipFilter;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL45;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Every compressed atlas, read back through OpenGL, against the sprites it was built from:
 *
 * <ul>
 *   <li>every mip level of the texture holds the compressed format (a level left
 *       uncompressed makes the texture incomplete: black in game);</li>
 *   <li>level 0, decoded by the driver, matches the static sprites (PSNR; small
 *       icon atlases such as mob_effects land near 29-31 dB at the default quality,
 *       a broken or misplaced upload well under 20);</li>
 *   <li>animations keep running on compressed atlases: after ticking the atlas, animated
 *       sprites show one of their frames, and some changed;</li>
 *   <li>an atlas with animated sprites that Tessera leaves alone (Kerria installed, setting
 *       off) is still plain RGBA8;</li>
 *   <li>the images of static sprites are in memory or freed as the settings say, and with
 *       {@code trimAtlases} no atlas is larger than its sprites need.</li>
 * </ul>
 * The atlases come from {@link CompressedAtlases}, not from {@code AtlasCompressEvent.Post}: up to 1.21.1 the first
 * reload runs during mod loading, when NeoForge's bus still drops events, so those of the early atlases never arrive.
 */
final class AtlasCheck {

    /** {@code -Dtessera.selftest.dump=<dir>}: writes each compressed atlas as raw RGBA, original and decoded, for comparisons. */
    private static final String DUMP_DIR = System.getProperty("tessera.selftest.dump");
    private static final int ANIMATION_TICKS = 60;
    private static final double MIN_STATIC_PSNR = 28.0, MIN_STATIC_PSNR_JAVA = 27.0, MIN_FRAME_PSNR = 20.0, MIN_DEEP_PSNR = 20.0;
    /** The game leaves out a texel of a cutout texture with less alpha. */
    private static final int CUTOUT = 26;
    // BC1 stores 4 bits per texel (BC7: 8): detailed opaque atlases such as paintings land near 25 dB.
    private static final double MIN_STATIC_PSNR_BC1 = 24.0;
    private static final int GL_COMPRESSED_RGB_S3TC_DXT1 = 0x83F0, GL_COMPRESSED_RGBA_S3TC_DXT1 = 0x83F1;

    private final List<String> out;
    /** Animated sprites that have moved on, over every atlas. */
    private int animatedChanged;
    private boolean shadersPlay;

    /** @param out gets what was found */
    AtlasCheck(List<String> out) {
        this.out = out;
    }

    static boolean isBlocks(TextureAtlas atlas) {
        return atlas.location().getPath().equals("textures/atlas/blocks.png");
    }

    private static boolean paged() {
        //? if =1.21.1
        return net.bichal.mods.tessera.atlas.PagedBlocks.uploaded() != null;
        //? if !=1.21.1
        /*return false;*/
    }

    //? if =1.21.1 {
    /** The layers of a paged block atlas, as the driver decodes them, against the sprites placed there. */
    private boolean checkPages() {
        var data = net.bichal.mods.tessera.atlas.PagedBlocks.uploaded();
        if (data == null) {
            if (Boolean.getBoolean("tessera.forcePages")) {
                out.add("the block atlas should be paged, and is NOT");
                return false;
            }
            return true;
        }
        int side = net.bichal.mods.tessera.atlas.PagedBlocks.SIDE;
        int target = GL30.GL_TEXTURE_2D_ARRAY;
        int unit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + net.bichal.mods.tessera.atlas.PagedBlocks.UNIT);
        try {
            GL11.glBindTexture(target, net.bichal.mods.tessera.atlas.PagedBlocks.texture());
            int layers = GL11.glGetTexLevelParameteri(target, 0, GL12.GL_TEXTURE_DEPTH);
            if ((long) side * side * 4 * layers > Integer.MAX_VALUE) {
                out.add("paged block atlas: " + layers + " layers of " + side + ", too large to read back");
                return true;
            }
            ByteBuffer decoded = MemoryUtil.memAlloc(side * side * 4 * layers).order(ByteOrder.LITTLE_ENDIAN);
            try {
                GlTextures.intoMemory(() -> GL11.glGetTexImage(target, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, decoded));
                Pixels.Error error = new Pixels.Error();
                int placed = 0;
                for (TextureAtlasSprite sprite : data.regions().values()) {
                    int page = net.bichal.mods.tessera.atlas.PagedBlocks.page(sprite);
                    if (page == 0) {
                        continue;
                    }
                    var image = sprite.contents().byMipLevel[0];
                    for (int y = 0; y < sprite.contents().height(); y++) {
                        for (int x = 0; x < sprite.contents().width(); x++) {
                            int expected = net.bichal.mods.tessera.compat.GameSprites.abgr(image, x, y);
                            long at = ((long) (page - 1) * side * side + (long) (sprite.getY() % side + y) * side
                                    + sprite.getX() % side + x) * 4;
                            // What is fully transparent may be any colour.
                            if (expected >>> 24 != 0) {
                                error.add(expected, decoded.getInt((int) at));
                            }
                        }
                    }
                    placed++;
                }
                double psnr = error.psnr();
                boolean ok = placed > 0 && psnr >= MIN_STATIC_PSNR_JAVA;
                out.add(String.format("paged block atlas: %d layers of %d, %d sprites, PSNR %.1f dB%s", layers, side,
                        placed, psnr, ok ? "" : " (NOT as the sprites)"));
                return ok;
            } finally {
                MemoryUtil.memFree(decoded);
            }
        } finally {
            GL13.glActiveTexture(unit);
        }
    }
    //?}

    boolean run() {
        Map<TextureAtlas, CompressionPipeline.Target> compressed = CompressedAtlases.all();
        if (compressed.isEmpty()) {
            out.add("no atlas was compressed");
            return false;
        }
        boolean ok = checkKeptAlone(compressed);
        //? if =1.21.1
        ok &= checkPages();
        boolean anyAnimated = false;
        for (var entry : compressed.entrySet()) {
            ok &= checkAtlas(entry.getKey(), entry.getValue());
            anyAnimated |= GameSprites.textures(entry.getKey()).stream()
                    .anyMatch(sprite -> GameSprites.isAnimated(sprite.contents()));
        }
        ok &= checkSpriteImages(compressed.keySet());
        if (Config.get(Config.TRIM_ATLASES)) {
            ok &= checkTrimmed(compressed.keySet());
        }
        if ((Config.get(Config.ANIMATIONS_IN_SHADER) || Config.get(Config.SPLIT_ANIMATIONS)) && AtlasShaders.possibleHere() && !ModCompat.isKerriaLoaded()
                && !ShaderMods.packInUse() && !shadersPlay) {
            out.add("animationsInShader or splitAnimations is on, but the shaders do not play the block atlas");
            ok = false;
        }
        // Some animations are slow (a GUI icon may hold a frame for seconds), but
        // across every compressed atlas some must have moved on.
        if (anyAnimated && animatedChanged == 0 && !shadersPlay) {
            out.add("no animated sprite changed in any compressed atlas");
            ok = false;
        }
        return ok;
    }

    /**
     * An atlas whose decoded level 0 fits no buffer, read back one sprite at a time (OpenGL 4.5). Only its static
     * sprites are compared.
     */
    private boolean checkSpriteBySprite(String name, TextureAtlas atlas, int glId, int width, int height, int levels, int maxLevel) {
        if (!GL.getCapabilities().OpenGL45) {
            out.add(String.format("%s %dx%d: too large to read back here", name, width, height));
            return true;
        }
        Pixels.Error error = new Pixels.Error();
        for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
            if (GameSprites.isAnimated(sprite.contents())) {
                animatedChanged++;
                continue;
            }
            if (!GameSprites.isOpen(sprite.contents().byMipLevel[0])) {
                continue;
            }
            int padding = GameSprites.padding(sprite);
            int w = sprite.contents().width(), h = sprite.contents().height();
            ByteBuffer decoded = MemoryUtil.memAlloc(w * h * 4).order(ByteOrder.LITTLE_ENDIAN);
            try {
                GlTextures.intoMemory(() -> GL45.glGetTextureSubImage(glId, 0, sprite.getX() + padding,
                        sprite.getY() + padding, 0, w, h, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, decoded));
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int expected = GameSprites.spriteAbgr(sprite, 0, x, y);
                        if ((expected >>> 24) != 0) {
                            error.add(expected, decoded.getInt((y * w + x) * 4));
                        }
                    }
                }
            } finally {
                MemoryUtil.memFree(decoded);
            }
        }
        double psnr = error.psnr();
        boolean ok = psnr >= MIN_STATIC_PSNR_JAVA;
        out.add(String.format("%s %dx%d, %d levels (max %d), read sprite by sprite: PSNR %.1f dB over %d texels%s",
                name, width, height, levels, maxLevel, psnr, error.values() / 4, ok ? "" : " (NOT as the sprites)"));
        return ok;
    }

    /**
     * The atlases left alone for their animations are still plain RGBA8, and the block atlas is not one of them when its
     * animations may be compressed (no Kerria, setting on, BC formats, animated sprites made of whole blocks).
     */
    private boolean checkKeptAlone(Map<TextureAtlas, CompressionPipeline.Target> compressed) {
        boolean ok = true;
        CompressionPipeline.Target blocksFormat = AtlasFormats.choose(false);
        boolean wholeBlocks = CompressedAtlases.keptForAnimations().stream().filter(AtlasCheck::isBlocks)
                .allMatch(atlas -> CompressedAnimationUploader.alignedMipLevels(0,
                        CompressedAnimationUploader.animatedRects(GameSprites.textures(atlas))) == 0);
        if (blocksFormat != null && AtlasPolicy.mayCompressAnimated(blocksFormat, GpuPipeline.enabled()) && wholeBlocks
                && compressed.keySet().stream().noneMatch(AtlasCheck::isBlocks) && !paged()) {
            out.add("the block atlas was not compressed");
            ok = false;
        }
        for (TextureAtlas atlas : CompressedAtlases.keptForAnimations()) {
            GlTextures.bindTexture(GlTextures.glId(atlas));
            int format = Pixels.parameter(0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            boolean rgba = format == GL11.GL_RGBA8 || format == GL11.GL_RGBA; // vanilla uploads with the unsized GL_RGBA
            out.add(String.format("%s has animations: internal format 0x%X (%s)", atlas.location(), format,
                    rgba ? "RGBA8888, as expected" : "NOT RGBA8888"));
            ok &= rgba;
        }
        return ok;
    }

    private boolean checkAtlas(TextureAtlas atlas, CompressionPipeline.Target expectedFormat) {
        String name = atlas.location().toString();
        int glId = GlTextures.glId(atlas);
        if (isBlocks(atlas) && AtlasStreaming.active()) {
            // Not all of it is in its texture: what the other checks read.
            animatedChanged++;
            shadersPlay = ShaderAnimations.plays(atlas);
            int[] size = GameSprites.size(atlas);
            return StreamingCheck.run(name, atlas, glId, size[0], size[1], out);
        }
        GlTextures.bindTexture(glId);
        int width = Pixels.parameter(0, GL11.GL_TEXTURE_WIDTH);
        int height = Pixels.parameter(0, GL11.GL_TEXTURE_HEIGHT);
        int maxLevel = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL);
        boolean ok = true;

        // Every level the sampler may reach must exist, compressed, at the right size.
        int levels = 0;
        for (int level = 0; level <= Math.min(maxLevel, 16); level++) {
            int w = Pixels.parameter(level, GL11.GL_TEXTURE_WIDTH);
            int h = Pixels.parameter(level, GL11.GL_TEXTURE_HEIGHT);
            if (w == 0 && h == 0 && level > 0 && (width >> level) == 0 && (height >> level) == 0) {
                break;
            }
            int format = Pixels.parameter(level, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            boolean expected = expectedFormat == CompressionPipeline.Target.BC1
                    ? format == GL_COMPRESSED_RGB_S3TC_DXT1 || format == GL_COMPRESSED_RGBA_S3TC_DXT1
                    : format == expectedFormat.glFormat();
            if (!expected || w != Math.max(1, width >> level) || h != Math.max(1, height >> level)) {
                out.add(String.format("  %s level %d: %dx%d format 0x%X (expected %s %dx%d)", name, level, w, h, format,
                        expectedFormat, Math.max(1, width >> level), Math.max(1, height >> level)));
                ok = false;
            }
            levels++;
        }

        if ((long) width * height * 4 > Integer.MAX_VALUE) {
            return checkSpriteBySprite(name, atlas, glId, width, height, levels, maxLevel) && ok;
        }

        ByteBuffer pixels = Pixels.read(0, width, height);
        try {
            // Static sprites: the decoded atlas against the sprites' own pixels.
            List<TextureAtlasSprite> animated = new ArrayList<>();
            Pixels.Error staticError = new Pixels.Error();
            for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
                if (GameSprites.isAnimated(sprite.contents())) {
                    animated.add(sprite);
                } else if (GameSprites.isOpen(sprite.contents().byMipLevel[0])) { // else nothing to compare with
                    compare(pixels, width, sprite, 0, staticError);
                }
            }
            double staticPsnr = staticError.psnr();
            // BC1 (with or without alpha) and ASTC 6x6 store 4 bits per texel or less, BC7 and ASTC 4x4 eight.
            boolean smallFormat = expectedFormat == CompressionPipeline.Target.BC1
                    || expectedFormat == CompressionPipeline.Target.BC1_ALPHA
                    || expectedFormat == CompressionPipeline.Target.ASTC_6X6;
            double minStatic = smallFormat ? MIN_STATIC_PSNR_BC1 : TesseraRuntime.isNativeActive() ? MIN_STATIC_PSNR : MIN_STATIC_PSNR_JAVA;
            boolean staticOk = staticPsnr >= minStatic;
            out.add(String.format("%s %s %dx%d, %d levels (max %d): sprites PSNR %.1f dB over %d texels%s",
                    name, expectedFormat, width, height, levels, maxLevel, staticPsnr, staticError.values() / 4,
                    staticOk ? "" : " (below " + minStatic + ")"));
            ok &= staticOk;
            if (AtlasPolicy.isGuiAtlas(name)) {
                ok &= checkHiddenTexels(name, atlas, pixels, width);
            }
            ok &= checkMipLevels(name, atlas);
            if (isBlocks(atlas) && TextureFiltering.blends(name) && !TextureFiltering.tooFine()) {
                boolean active = TextureFiltering.active();
                if (!active) {
                    out.add("  the block atlas should be filtered, but the shaders have no map of it");
                }
                ok &= active && FilterCheck.run(name, atlas, glId, width, height, out);
            }
            if (DUMP_DIR != null) {
                dump(name, expectedFormat, atlas, pixels, width, height);
            }
            if (ShaderAnimations.plays(atlas)) {
                ok &= ShaderAnimationCheck.run(name, atlas, glId, width, height, pixels, animated, out);
                shadersPlay = true;
            } else if (!animated.isEmpty()) {
                if (animated.stream().allMatch(sprite -> GameSprites.isOpen(sprite.contents().byMipLevel[0]))) {
                    ok &= checkAnimations(name, atlas, glId, width, height, pixels, animated);
                } else {
                    // The GPU has every frame, and with releaseSpriteImages on nobody else does.
                    out.add("  " + name + ": " + animated.size() + " animated sprites, whose images were freed: not compared");
                    animatedChanged++;
                }
                ok &= checkDeepLevels(name, atlas);
            }
        } finally {
            MemoryUtil.memFree(pixels);
        }
        return ok;
    }

    /** Every mip level against those the game made for each sprite, where they are still in memory (releaseSpriteMipmaps off). */
    private boolean checkMipLevels(String name, TextureAtlas atlas) {
        boolean ok = true;
        // With the other filters even the smallest levels of beds and chests have hard edges next to soft ones.
        int oneIn = Config.get(Config.MIPMAP_FILTER) == MipFilter.GAME ? 200 : 30;
        for (int level = 1; ; level++) {
            int width = Pixels.parameter(level, GL11.GL_TEXTURE_WIDTH);
            int height = Pixels.parameter(level, GL11.GL_TEXTURE_HEIGHT);
            List<TextureAtlasSprite> sprites = new ArrayList<>();
            for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
                NativeImage[] images = sprite.contents().byMipLevel;
                if (images.length > level && GameSprites.isOpen(images[level]) && !GameSprites.isAnimated(sprite.contents())) {
                    sprites.add(sprite);
                }
            }
            if (width <= 0 || sprites.size() < 2) {
                return ok;
            }
            ByteBuffer pixels = Pixels.read(level, width, height);
            try {
                Pixels.Error error = new Pixels.Error();
                long crossed = 0;
                for (TextureAtlasSprite sprite : sprites) {
                    int padding = GameSprites.padding(sprite) >> level;
                    int left = (sprite.getX() >> level) + padding, top = (sprite.getY() >> level) + padding;
                    for (int y = 0; y < sprite.contents().height() >> level; y++) {
                        for (int x = 0; x < sprite.contents().width() >> level; x++) {
                            int a = GameSprites.abgr(sprite.contents().byMipLevel[level], x, y);
                            int b = pixels.getInt(((top + y) * width + left + x) * 4);
                            // Not those as close to it as a block with several alphas may be off: the filters leave many at soft edges.
                            crossed += (a >>> 24 >= CUTOUT) != (b >>> 24 >= CUTOUT) && Math.abs((a >>> 24) - CUTOUT) > 13 ? 1 : 0;
                            if (a >>> 24 != 0) {
                                error.addColour(a, b);
                            }
                        }
                    }
                }
                double psnr = error.psnr();
                long seen = error.values() / 3;
                // From level 3 on a 4x4 block has the texels of several sprites, and no format takes many unrelated colours.
                boolean grouped = isBlocks(atlas) && Config.get(Config.ARRANGE_ATLASES);
                boolean right = psnr >= (level < 3 ? 24 : grouped ? 27 : 20) && crossed <= seen / oneIn;
                ok &= right;
                out.add(String.format("  %s level %d against the game's own: PSNR %.1f dB, %d of %d texels across the cutout threshold%s",
                        name, level, psnr, crossed, seen, right ? "" : " (NOT its mip levels)"));
            } finally {
                MemoryUtil.memFree(pixels);
            }
        }
    }

    /** Static sprites hold the images the settings leave them, animated ones all of theirs. */
    private boolean checkSpriteImages(Iterable<TextureAtlas> atlases) {
        boolean baseFreed = Config.get(Config.RELEASE_SPRITE_IMAGES);
        boolean mipmapsFreed = baseFreed || Config.get(Config.RELEASE_SPRITE_MIPMAPS);
        int sprites = 0, wrong = 0;
        long kept = 0;
        for (TextureAtlas atlas : atlases) {
            for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
                NativeImage[] images = sprite.contents().byMipLevel;
                boolean isStatic = !GameSprites.isAnimated(sprite.contents()) || SpriteImages.onGpu(sprite.contents());
                boolean right = !(isStatic && mipmapsFreed && images.length > 1);
                for (int level = 0; level < images.length; level++) {
                    boolean open = GameSprites.isOpen(images[level]);
                    right &= open != (isStatic && baseFreed && level == 0 && !SpriteImages.keepsBase(sprite.contents()));
                    kept += open ? 4L * images[level].getWidth() * images[level].getHeight() : 0;
                }
                sprites++;
                wrong += right ? 0 : 1;
            }
        }
        out.add(String.format("images of %d sprites in memory: %d KB; %d sprites not as the settings say", sprites,
                kept / 1024, wrong));
        return wrong == 0;
    }

    private boolean checkTrimmed(Iterable<TextureAtlas> atlases) {
        boolean ok = true;
        for (TextureAtlas atlas : atlases) {
            GlTextures.bindTexture(GlTextures.glId(atlas));
            int width = Pixels.parameter(0, GL11.GL_TEXTURE_WIDTH);
            int height = Pixels.parameter(0, GL11.GL_TEXTURE_HEIGHT);
            int right = 0, bottom = 0;
            for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
                int padding = GameSprites.padding(sprite);
                right = Math.max(right, sprite.getX() + sprite.contents().width() + 2 * padding);
                bottom = Math.max(bottom, sprite.getY() + sprite.contents().height() + 2 * padding);
            }
            boolean trimmed = right <= width && bottom <= height && width - right < 64
                    && (height - bottom < 64 || ShaderAnimations.plays(atlas)); // the frames are below
            out.add(String.format("%s: %dx%d for sprites that end at %dx%d%s", atlas.location(), width, height, right,
                    bottom, trimmed ? "" : " (NOT trimmed)"));
            ok &= trimmed;
        }
        return ok;
    }

    /** The sprites' own pixels and what the driver decodes, side by side as raw RGBA files (see DUMP_DIR). */
    private static void dump(String name, CompressionPipeline.Target format, TextureAtlas atlas, ByteBuffer decoded,
                             int width, int height) {
        ByteBuffer original = MemoryUtil.memCalloc(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        try {
            for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
                if (!GameSprites.isOpen(sprite.contents().byMipLevel[0])) {
                    continue; // freed (releaseSpriteImages): it stays black
                }
                int padding = GameSprites.padding(sprite);
                for (int y = 0; y < sprite.contents().height(); y++) {
                    for (int x = 0; x < sprite.contents().width(); x++) {
                        original.putInt(((sprite.getY() + padding + y) * width + sprite.getX() + padding + x) * 4,
                                GameSprites.spriteAbgr(sprite, 0, x, y));
                    }
                }
            }
            String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
            Path dir = Path.of(DUMP_DIR);
            Files.createDirectories(dir);
            byte[] bytes = new byte[width * height * 4];
            original.get(0, bytes);
            Files.write(dir.resolve(safe + ".orig.rgba"), bytes);
            decoded.get(0, bytes);
            Files.write(dir.resolve(safe + ".dec.rgba"), bytes);
            Files.writeString(dir.resolve(safe + ".txt"), width + " " + height + " " + format + "\n");
        } catch (IOException e) {
            TesseraSelfTest.LOGGER.warn("Could not dump {}", name, e);
        } finally {
            MemoryUtil.memFree(original);
        }
    }

    /** Ticks the atlas (as the client does every tick) and checks the animated sprites. */
    private boolean checkAnimations(String name, TextureAtlas atlas, int glId, int width, int height,
                                    ByteBuffer before, List<TextureAtlasSprite> animated) {
        for (int i = 0; i < ANIMATION_TICKS; i++) {
            atlas.cycleAnimationFrames();
        }
        GlTextures.bindTexture(glId);
        ByteBuffer after = Pixels.read(0, width, height);
        try {
            int changed = 0, matching = 0;
            List<String> mismatched = new ArrayList<>();
            for (TextureAtlasSprite sprite : animated) {
                if (differs(before, after, width, sprite)) {
                    changed++;
                }
                double best = 0.0;
                for (int frame : GameSprites.uniqueFrames(sprite.contents())) {
                    Pixels.Error e = new Pixels.Error();
                    compare(after, width, sprite, frame, e);
                    best = Math.max(best, e.psnr());
                }
                if (best >= MIN_FRAME_PSNR) {
                    matching++;
                } else {
                    mismatched.add(String.format("%s %.1f dB (%dx%d at %d,%d, %d frames)", sprite.contents().name(), best,
                            sprite.contents().width(), sprite.contents().height(), sprite.getX(), sprite.getY(),
                            GameSprites.uniqueFrames(sprite.contents()).length));
                }
            }
            animatedChanged += changed;
            boolean ok = matching == animated.size();
            out.add(String.format("%s: %d animated sprites, %d changed after %d ticks, %d show one of their frames%s",
                    name, animated.size(), changed, ANIMATION_TICKS, matching, ok ? "" : " FAIL:"));
            mismatched.forEach(m -> out.add("    " + m));
            return ok;
        } finally {
            MemoryUtil.memFree(after);
        }
    }

    private static boolean differs(ByteBuffer a, ByteBuffer b, int atlasWidth, TextureAtlasSprite sprite) {
        int padding = GameSprites.padding(sprite);
        for (int y = 0; y < sprite.contents().height(); y++) {
            int row = ((sprite.getY() + padding + y) * atlasWidth + sprite.getX() + padding) * 4;
            for (int x = 0; x < sprite.contents().width(); x++) {
                if (a.getInt(row + x * 4) != b.getInt(row + x * 4)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The smallest levels (patched on the worker thread and uploaded in bands) against their RGBA copies:
     * a band written at the wrong place or with the wrong block layout would decode as garbage. The
     * copies run up to a few ticks ahead of the GPU, so animated texels may differ a little.
     */
    private boolean checkDeepLevels(String name, TextureAtlas atlas) {
        boolean ok = true;
        GlTextures.bindTexture(GlTextures.glId(atlas));
        for (var entry : CompressedAnimationUploader.deepLevelCopies(atlas).entrySet()) {
            int level = entry.getKey();
            var copy = entry.getValue();
            ByteBuffer decoded = Pixels.read(level, copy.width(), copy.height());
            try {
                ByteBuffer expected = copy.rgba8();
                Pixels.Error error = new Pixels.Error();
                for (int i = 0; i < copy.width() * copy.height(); i++) {
                    for (int c = 0; c < 4 && expected.get(i * 4 + 3) != 0; c++) { // where transparent, its colour is free
                        error.add((decoded.get(i * 4 + c) & 0xFF) - (expected.get(i * 4 + c) & 0xFF));
                    }
                }
                boolean levelOk = error.psnr() >= MIN_DEEP_PSNR;
                out.add(String.format("  %s level %d (patched on the worker thread): PSNR %.1f dB against its copy%s",
                        name, level, error.psnr(), levelOk ? "" : " (below " + MIN_DEEP_PSNR + ")"));
                ok &= levelOk;
            } finally {
                MemoryUtil.memFree(decoded);
            }
        }
        return ok;
    }

    /**
     * The GUI atlas (compressGuiAtlas): every fully transparent texel of its static sprites decodes as
     * exactly (0, 0, 0, 0), as the crosshair's inverted blending needs.
     */
    private boolean checkHiddenTexels(String name, TextureAtlas atlas, ByteBuffer pixels, int atlasWidth) {
        int hidden = 0, wrong = 0, maxChannel = 0;
        for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
            if (GameSprites.isAnimated(sprite.contents()) || !GameSprites.isOpen(sprite.contents().byMipLevel[0])) {
                continue;
            }
            int padding = GameSprites.padding(sprite);
            int x0 = sprite.getX() + padding, y0 = sprite.getY() + padding;
            for (int y = 0; y < sprite.contents().height(); y++) {
                for (int x = 0; x < sprite.contents().width(); x++) {
                    if ((GameSprites.spriteAbgr(sprite, 0, x, y) >>> 24) != 0) {
                        continue;
                    }
                    hidden++;
                    int actual = pixels.getInt(((y0 + y) * atlasWidth + x0 + x) * 4);
                    if (actual != 0) {
                        wrong++;
                        for (int shift = 0; shift < 32; shift += 8) {
                            maxChannel = Math.max(maxChannel, (actual >>> shift) & 0xFF);
                        }
                    }
                }
            }
        }
        out.add(String.format("  %s: %d transparent texels, %d not decoded as 0 (largest channel %d)",
                name, hidden, wrong, maxChannel));
        return wrong == 0;
    }

    /** Squared error of a sprite's region (without padding) against one of its frames; transparent texels skipped. */
    private static void compare(ByteBuffer atlas, int atlasWidth, TextureAtlasSprite sprite, int frame, Pixels.Error error) {
        int padding = GameSprites.padding(sprite);
        int x0 = sprite.getX() + padding, y0 = sprite.getY() + padding;
        for (int y = 0; y < sprite.contents().height(); y++) {
            for (int x = 0; x < sprite.contents().width(); x++) {
                int expected = GameSprites.spriteAbgr(sprite, frame, x, y);
                if ((expected >>> 24) != 0) {
                    error.add(expected, atlas.getInt(((y0 + y) * atlasWidth + x0 + x) * 4));
                }
            }
        }
    }
}

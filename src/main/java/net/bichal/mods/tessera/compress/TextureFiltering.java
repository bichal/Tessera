package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.celeris.util.Parallel;
import net.bichal.mods.tessera.atlas.SpriteMips;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.ShaderMods;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.IntStream;

/**
 * {@code textureFiltering}, {@code anisotropicFiltering} and {@code mipmapBias}: the shaders that draw the block atlas
 * filter it themselves ({@link FilterShaders}). This gives them the map of its sprites and the atlas with a trilinear
 * sampler. A reload of resources applies a change: it compiles the shaders again.
 */
public final class TextureFiltering {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/TextureFiltering");

    /** Cells the map may have: 32 MB. An atlas whose sprites share no grid coarser than that is left to the game. */
    private static final long MAX_CELLS = 4L << 20;
    /** The mip levels go into the three bits above a sprite's width. */
    private static final int MAX_SPRITE = 8191, MAX_LEVELS = 7;
    /** In the height: the sprite only has opaque and invisible texels. */
    private static final int CUTOUT = 0x8000;

    private static ShaderTexture emptySprites, emptyAtlas, emptyDetail, emptyPool;
    private static int sampler;
    /** The atlas in use, the texture it is with OpenGL and the map of its sprites; null for none. */
    private static TextureAtlas atlas;
    private static int texture;
    private static ShaderTexture map;
    /** The map: its size, and how many texels of the atlas a cell of it stands for, each way. */
    private static int columns, rows, cell;
    private static boolean tooFine, surfaces;

    private TextureFiltering() {
    }

    /** What the settings ask for, or null for the game's own way of reading textures. Any thread. */
    static FilterShaders.Mode mode() {
        TextureFilter filter = Config.get(Config.TEXTURE_FILTERING);
        int anisotropy = Config.get(Config.ANISOTROPIC_FILTERING), bias = Config.get(Config.MIPMAP_BIAS);
        TextureView view = Config.get(Config.TEXTURE_VIEW);
        boolean streamed = AtlasStreaming.wanted() && !ShaderUnits.cannotStream(), entities = EntityMipmaps.wanted();
        SurfaceShaders.Surface surface = ShaderUnits.cannotPlace() ? SurfaceShaders.Surface.NONE : new SurfaceShaders.Surface(
                Config.get(Config.SURFACE_RELIEF), Config.get(Config.RELIEF_OUTLINES), Config.get(Config.VARIED_TEXTURES), Config.get(Config.GROUND_TRANSITIONS));
        boolean blocks = ShaderMods.gameShadersDrawTheBlocks()
                && (filter != TextureFilter.GAME || anisotropy > 1 || bias != 0 || view != TextureView.OFF || streamed || surface.any());
        if (!AtlasShaders.possibleHere() || !blocks && !entities) {
            return null;
        }
        return new FilterShaders.Mode(filter, Math.max(1, anisotropy), bias / 10.0F, view, blocks, entities, streamed, surface);
    }

    private static boolean filtersBlocks() {
        FilterShaders.Mode mode = mode();
        return mode != null && mode.blocks();
    }

    /** Whether the shaders filter an atlas now. */
    public static boolean active() {
        return map != null;
    }

    /** Whether the shaders of the atlas in use ask where in the world a pixel is. */
    static boolean surfaces() {
        return map != null && surfaces;
    }

    /** For F3: what the shaders do with the atlas now, or null for nothing. */
    public static String description() {
        FilterShaders.Mode mode = active() ? mode() : null;
        return mode == null ? null : mode.filter().name().toLowerCase(Locale.ROOT)
                + (mode.anisotropy() > 1 ? ", " + mode.anisotropy() + "x anisotropic" : "")
                + (mode.bias() != 0 ? String.format(", %+.1f mip levels", mode.bias()) : "");
    }

    /** Whether the shaders may blend the texels of {@code atlas}: then invisible ones need a colour. */
    public static boolean blends(String atlas) {
        return AtlasShaders.isBlocks(atlas) && filtersBlocks() && !ShaderUnits.unsupported();
    }

    /**
     * The height for the atlas being laid out on this thread: one the shaders can tell it by.
     *
     * @param height without filtering
     */
    public static int height(int width, int height, int mipLevel, int maxHeight) {
        String atlas = AtlasShaders.stitchedAtlas();
        if (atlas == null || height <= 0 || !blends(atlas) || ShaderMods.packInUse()) {
            return height;
        }
        int unit = 4 << mipLevel, distinct = height;
        while (!AtlasShaders.tellsApart(width, distinct)) {
            distinct += unit;
        }
        return distinct > maxHeight ? height : distinct;
    }

    /** The game is about to upload {@code atlas} again. Render thread. */
    public static void unregister(TextureAtlas atlas) {
        if (TextureFiltering.atlas == atlas) {
            release();
        }
    }

    /** The game has uploaded an atlas; from now on the shaders filter it, whatever format it ends up in. Render thread. */
    public static void register(TextureAtlas atlas, Collection<TextureAtlasSprite> sprites, int width, int height, int mipLevel) {
        String name = atlas.location().toString();
        if (!blends(name) || !ShaderUnits.supported() || ShaderMods.packInUse()) {
            return;
        }
        if (!AtlasShaders.tellsApart(width, height)) {
            TesseraLogs.detail(LOGGER, "{} is not filtered: its size ({}x{}) could be another texture's.", name, width, height);
            return;
        }
        int cell = AtlasShaders.gcd(width, height), largest = 0;
        for (TextureAtlasSprite sprite : sprites) {
            int padding = GameSprites.padding(sprite), w = sprite.contents().width(), h = sprite.contents().height();
            cell = AtlasShaders.gcd(AtlasShaders.gcd(AtlasShaders.gcd(AtlasShaders.gcd(cell, sprite.getX() + padding),
                    sprite.getY() + padding), w), h);
            largest = Math.max(largest, Math.max(w, h));
        }
        int columns = width / cell, rows = height / cell;
        if ((long) columns * rows > MAX_CELLS || largest > MAX_SPRITE) {
            tooFine = true;
            TesseraLogs.detail(LOGGER, "{} is not filtered: its map would have {}x{} cells (largest sprite: {}).", name, columns, rows, largest);
            return;
        }
        tooFine = false;
        boolean[] cutout = cutouts(sprites);
        SurfaceShaders.Surface surface = mode().surface();
        SurfaceTextures known = surface.any() ? SurfaceTextures.load() : null;
        boolean[] opaque = surface.relief() > 0 ? opaque(sprites) : null;
        float[][] patches = surface.varied() ? patches(sprites, known.varied) : null;
        List<float[]> varied = new ArrayList<>();
        Map<String, Integer> cellOf = new HashMap<>();
        ShortBuffer cells = MemoryUtil.memCallocShort(columns * rows * 4);
        try {
            int index = 0;
            for (TextureAtlasSprite sprite : sprites) {
                int padding = GameSprites.padding(sprite), w = sprite.contents().width(), h = sprite.contents().height();
                int flags = cutout[index] ? CUTOUT : 0;
                int x0 = sprite.getX() + padding, y0 = sprite.getY() + padding, corner = x0, extent = h;
                if (known != null && !GameSprites.isAnimated(sprite.contents())) {
                    String called = sprite.contents().name().toString();
                    cellOf.put(called, y0 / cell * columns + x0 / cell);
                    if (patches != null && patches[index] != null && varied.size() <= MAX_SPRITE) {
                        flags |= SurfaceShaders.VARIED;
                        extent = varied.size();
                        varied.add(patches[index]);
                    }
                    flags |= opaque != null && opaque[index] && !known.flat.has(called) ? SurfaceShaders.RELIEF : 0;
                    corner |= known.inverted.has(called) ? SurfaceShaders.INVERTED : 0;
                }
                index++;
                for (int y = y0 / cell; y < (y0 + h) / cell; y++) {
                    for (int x = x0 / cell; x < (x0 + w) / cell; x++) {
                        int at = (y * columns + x) * 4;
                        cells.put(at, (short) corner).put(at + 1, (short) y0)
                                .put(at + 2, (short) (w | Math.min(mipLevel, MAX_LEVELS) << 13)).put(at + 3, (short) (extent | flags));
                    }
                }
            }
            release();
            TextureFiltering.cell = cell;
            TextureFiltering.columns = columns;
            TextureFiltering.rows = rows;
            map = ShaderTexture.of(ShaderUnits.spritesUnit(), ShaderTexture.Kind.RGBA16UI, columns, rows, cells);
        } finally {
            MemoryUtil.memFree(cells);
        }
        TextureFiltering.atlas = atlas;
        texture = Vulkan.active() ? 0 : GlTextures.glId(atlas);
        surfaces = known != null;
        if (surface.varied()) {
            SceneView.patches(varied);
        }
        if (surface.surroundings()) {
            GroundMap.start(surface.blended() ? known.ground() : Map.of(), cellOf::get);
        }
        bind();
        TesseraLogs.detail(LOGGER, "The shaders filter {} ({}): a map of {}x{} cells for {} sprites.", name, mode(), columns, rows, sprites.size());
    }

    /** Which sprites have no partly transparent texel in any of their frames. */
    private static boolean[] cutouts(Collection<TextureAtlasSprite> sprites) {
        return which(sprites, SpriteMips::noneBetween);
    }

    /** What {@code variedTextures} needs of the sprites it is for; null for the others, and for what cannot be varied without a seam. */
    private static float[][] patches(Collection<TextureAtlasSprite> sprites, SurfaceTextures.Names names) {
        TextureAtlasSprite[] all = sprites.toArray(new TextureAtlasSprite[0]);
        int[] named = IntStream.range(0, all.length)
                .filter(i -> !GameSprites.isAnimated(all[i].contents()) && names.has(all[i].contents().name().toString())).toArray();
        float[][] patches = new float[all.length][];
        Parallel.forEach(named.length, i -> {
            NativeImage image = all[named[i]].contents().byMipLevel[0];
            long texels = GameSprites.texels(image);
            patches[named[i]] = texels == 0L ? null
                    : TexturePatches.cut(MemoryUtil.memIntBuffer(texels, image.getWidth() * image.getHeight()), image.getWidth(), image.getHeight());
        });
        return patches;
    }

    /** Which sprites hide all that is behind them. */
    private static boolean[] opaque(Collection<TextureAtlasSprite> sprites) {
        return which(sprites, texels -> {
            int all = -1;
            for (int i = 0; i < texels.limit() && all >>> 24 == 255; i++) {
                all &= texels.get(i);
            }
            return all >>> 24 == 255;
        });
    }

    private static boolean[] which(Collection<TextureAtlasSprite> sprites, Predicate<IntBuffer> is) {
        TextureAtlasSprite[] all = sprites.toArray(new TextureAtlasSprite[0]);
        boolean[] cutout = new boolean[all.length];
        int chunk = 32;
        Parallel.forEach((all.length + chunk - 1) / chunk, group -> {
            for (int i = group * chunk; i < Math.min(all.length, (group + 1) * chunk); i++) {
                NativeImage image = all[i].contents().byMipLevel[0];
                long texels = GameSprites.texels(image);
                cutout[i] = texels != 0L && is.test(MemoryUtil.memIntBuffer(texels, image.getWidth() * image.getHeight()));
            }
        });
        return cutout;
    }

    /** Whether the last block atlas was left to the game because its sprites lie anywhere, as without mip levels (self-test). */
    public static boolean tooFine() {
        return tooFine;
    }

    static int cell() {
        return cell;
    }

    static int columns() {
        return columns;
    }

    static int rows() {
        return rows;
    }

    /** Trilinear, for the atlas and what goes with it. */
    static int sampler() {
        return sampler;
    }

    /** Once per client tick: nothing else keeps our units. */
    static void tick() {
        if (map != null) {
            bind();
            GroundMap.tick();
        }
    }

    /** With Vulkan: an atlas has another image. */
    static void replaced(TextureAtlas atlas) {
        if (map != null && TextureFiltering.atlas == atlas) {
            VulkanShaders.bind(ShaderUnits.atlasUnit(), atlas);
        }
    }

    private static void bind() {
        map.bind();
        if (Vulkan.active()) {
            VulkanShaders.bind(ShaderUnits.atlasUnit(), atlas);
        } else {
            ShaderUnits.bind(ShaderUnits.atlasUnit(), texture, sampler);
        }
        if (surfaces) {
            SceneView.bind();
            GroundMap.bind();
        }
    }

    private static void release() {
        AtlasStreaming.release();
        GroundMap.stop();
        SceneView.stop();
        surfaces = false;
        if (map != null) {
            map.close();
            map = null;
            texture = 0;
            atlas = null;
            bindEmpty();
        }
    }

    static void bindEmpty() {
        if (emptySprites == null) {
            ByteBuffer nothing = MemoryUtil.memCalloc(8);
            try {
                emptySprites = ShaderTexture.of(ShaderUnits.spritesUnit(), ShaderTexture.Kind.RGBA16UI, 1, 1, nothing);
                emptyAtlas = ShaderTexture.of(ShaderUnits.atlasUnit(), ShaderTexture.Kind.RGBA8, 1, 1, nothing);
                emptyDetail = ShaderUnits.streaming() ? ShaderTexture.of(ShaderUnits.detailUnit(), ShaderTexture.Kind.RGBA16UI, 1, 1, nothing) : null;
                emptyPool = ShaderUnits.streaming() ? ShaderTexture.of(ShaderUnits.poolUnit(), ShaderTexture.Kind.RGBA8, 1, 1, nothing) : null;
            } finally {
                MemoryUtil.memFree(nothing);
            }
            if (Vulkan.active()) {
                return;
            }
            sampler = GL33.glGenSamplers();
            GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
            GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        } else {
            emptySprites.bind();
            emptyAtlas.bind();
            bindEmptyDetail();
        }
    }

    /** What the shaders read where the atlas is not streamed. */
    static void bindEmptyDetail() {
        if (emptyDetail != null) {
            emptyDetail.bind();
            emptyPool.bind();
        }
    }
}

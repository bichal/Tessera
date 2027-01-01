//? if =1.21.1 {
package net.bichal.mods.tessera.atlas;

import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.config.TextureFilter;
import net.bichal.mods.tessera.config.TextureView;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public final class PagedBlocks {
    public static final int SIDE = Integer.getInteger("tessera.pageSize", 8192);
    public static final int UNIT = 47;
    private static int texture;
    private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger("Tessera/Pages");
    /** Runs pages whatever the size of the textures, for tests; implies the setting. */
    private static final boolean FORCED = Boolean.getBoolean("tessera.forcePages");
    /** What the driver was found to have, asked once on the render thread; null before that. */
    private static volatile Boolean driver;
    /** Decided with {@link #driver}, for the session: shaders compiled for pages and the atlas have to agree. */
    private static volatile boolean enabled;
    private static volatile int maxLayers;
    private static SpriteLoader.Preparations uploaded;

    private PagedBlocks() {}

    /** Asks the driver what pages need. Render thread, before shaders are rewritten or atlases laid out. */
    public static void probe() {
        if (driver != null) {
            return;
        }
        if (Mods.isLoaded("vulkanmod")) {
            driver = false;
            return;
        }
        var caps = GL.getCapabilities();
        maxLayers = GL11.glGetInteger(GL30.GL_MAX_ARRAY_TEXTURE_LAYERS);
        boolean able = (caps.OpenGL42 || caps.GL_ARB_shading_language_420pack && caps.GL_ARB_texture_storage
                && caps.GL_ARB_texture_compression_bptc)
                && GL11.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) > UNIT;
        enabled = wanted() && able && !conflicting();
        driver = able;
        if (wanted() && !enabled) {
            LOGGER.warn(able ? "A paged atlas does not go with the shader effects or streaming that are on; the block atlas is made as usual."
                    : "This driver cannot do a paged atlas; the block atlas is made as usual.");
        }
    }

    private static boolean wanted() {
        return FORCED || Config.get(Config.PAGED_ATLAS);
    }

    /** What else rewrites the block shaders, or moves what they read, and so cannot be on with pages. */
    public static boolean conflicting() {
        return Config.get(Config.TEXTURE_FILTERING) != TextureFilter.GAME || Config.get(Config.ANISOTROPIC_FILTERING) != 0
                || Config.get(Config.MIPMAP_BIAS) != 0 || Config.get(Config.TEXTURE_VIEW) != TextureView.OFF
                || Config.get(Config.ANIMATIONS_IN_SHADER) || Config.get(Config.SPLIT_ANIMATIONS)
                || Config.get(Config.MIP_STREAMING) || Config.get(Config.ENTITY_MIPMAPS)
                || Config.get(Config.SURFACE_RELIEF) > 0 || Config.get(Config.VARIED_TEXTURES)
                || Config.get(Config.GROUND_TRANSITIONS);
    }

    public static boolean enabled() {
        return enabled;
    }

    /** The driver refused a shader rewritten for pages: no atlas of this session is paged from here on. */
    public static void refuse() {
        enabled = false;
        LOGGER.warn("A shader cannot read atlas pages; the block atlas is made as usual.");
    }

    /** The block atlas in use, if it is paged; else null. */
    public static SpriteLoader.Preparations uploaded() {
        return uploaded;
    }

    public static int texture() {
        return texture;
    }

    /** The page of a sprite of a paged atlas: 0 is the writable one. */
    public static int page(TextureAtlasSprite sprite) {
        return ((Sprite) sprite).page;
    }

    private static final class Sprite extends TextureAtlasSprite {
        final int page;

        Sprite(ResourceLocation atlas, SpriteContents contents, int width, int height, int x, int y, int page) {
            super(atlas, contents, width, height, x, y);
            this.page = page;
        }

        @Override
        public void uploadFirstFrame() {
            if (page == 0) {
                super.uploadFirstFrame();
            }
        }
    }

    /** A paged layout of the block atlas, or null to leave it to the game. */
    public static SpriteLoader.Preparations stitch(ResourceLocation atlas, List<SpriteContents> sprites,
                                                   int requested, int maximum,
                                                   boolean previousOversize, Executor executor) {
        if (!enabled()) {
            return null;
        }
        try {
            return pack(atlas, sprites, requested, maximum, previousOversize, executor);
        } catch (RuntimeException e) {
            LOGGER.warn("Cannot page the block atlas; it is made as usual.", e);
            return null;
        }
    }

    private static SpriteLoader.Preparations pack(ResourceLocation atlas, List<SpriteContents> sprites,
                                                  int requested, int maximum,
                                                  boolean previousOversize, Executor executor) {
        long area = 0;
        int mip = requested;
        int mask = (1 << requested) - 1;
        for (var sprite : sprites) {
            area += (long) ((sprite.width() + mask) & ~mask) * ((sprite.height() + mask) & ~mask);
            mip = Math.min(mip, Integer.numberOfTrailingZeros(sprite.width() | sprite.height()));
        }
        if (!previousOversize && !FORCED
                && area <= (long) maximum * maximum / 2) {
            return null;
        }
        if (SIDE > maximum || SIDE < 256 || Integer.bitCount(SIDE) != 1) {
            throw new IllegalStateException("Invalid tessera.pageSize for GPU: " + SIDE);
        }
        LOGGER.info("Packing {} sprites without resizing ({} aligned texels)", sprites.size(), area);
        long start = System.nanoTime();
        var byName = new HashMap<String, SpriteContents>();
        var images = new ArrayList<PageLayout.Image>();
        for (var sprite : sprites) {
            String name = sprite.name().toString();
            if (byName.put(name, sprite) != null) {
                throw new IllegalArgumentException("Duplicate sprite " + name);
            }
            var image = sprite.byMipLevel[0];
            boolean live = sprite.getClass() != SpriteContents.class || GameSprites.isAnimated(sprite)
                    || image.getWidth() != sprite.width() || image.getHeight() != sprite.height();
            images.add(new PageLayout.Image(name, sprite.width(), sprite.height(), live));
        }
        var layout = PageLayout.pack(images, SIDE, mip);
        if (layout.layers() < 1 || layout.layers() > maxLayers || layout.columns() * (long) SIDE > 65536) {
            throw new IllegalStateException("Unsupported page count: " + layout.layers());
        }
        int width = layout.columns() * SIDE;
        int height = layout.rows() * SIDE;
        var regions = new HashMap<ResourceLocation, TextureAtlasSprite>();
        for (var place : layout.places()) {
            var sprite = byName.get(place.image().name());
            int x = place.x() + place.page() % layout.columns() * SIDE;
            int y = place.y() + place.page() / layout.columns() * SIDE;
            regions.put(sprite.name(), new Sprite(atlas, sprite, width, height, x, y, place.page()));
        }
        int level = mip;
        var ready = CompletableFuture.runAsync(() -> {
            if (level > 0) {
                regions.values().forEach(sprite -> sprite.contents().increaseMipLevel(level));
            }
        }, executor);
        LOGGER.info("Packed {}x{} virtual atlas, {} static pages plus live page, mip {}, 0 resized in {} ms",
                width, height, layout.layers(), mip, (System.nanoTime() - start) / 1000000);
        return new SpriteLoader.Preparations(width, height, mip, regions.get(MissingTextureAtlasSprite.getLocation()),
                regions, ready);
    }

    public static boolean active(SpriteLoader.Preparations data) {
        return data.missing() instanceof Sprite;
    }

    public static void release() {
        uploaded = null;
        if (texture != 0) {
            GL11.glDeleteTextures(texture);
            texture = 0;
        }
    }

    public static void upload(SpriteLoader.Preparations data) {
        int layers = data.regions().values().stream().mapToInt(s -> ((Sprite) s).page).max().orElseThrow();
        var pages = new ArrayList<List<TextureAtlasSprite>>();
        for (int i = 0; i < layers; i++) {
            pages.add(new ArrayList<>());
        }
        for (var sprite : data.regions().values()) {
            int page = ((Sprite) sprite).page;
            if (page > 0) {
                pages.get(page - 1).add(new Sprite(sprite.atlasLocation(), sprite.contents(), SIDE, SIDE,
                        sprite.getX() % SIDE, sprite.getY() % SIDE, page));
            }
        }
        int previous = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        long start = System.nanoTime();
        try {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT);
            try {
                uploadCompressed(pages, data.mipLevel());
            } catch (RuntimeException e) {
                // The sprites are laid out for pages by now: the same layers, uncompressed, still draw right.
                LOGGER.warn("Cannot compress the atlas pages; uploading them uncompressed.", e);
                uploadPlain(pages, data.mipLevel());
            }
            uploaded = data;
        } finally {
            GL13.glActiveTexture(previous);
        }
        LOGGER.info("Atlas pages ready in {} ms", (System.nanoTime() - start) / 1000000);
    }

    /** A new array in the active unit, which keeps it bound for the shaders. */
    private static void allocate(int format, int layers, int mip) {
        int target = GL30.GL_TEXTURE_2D_ARRAY;
        if (texture != 0) {
            GL11.glDeleteTextures(texture);
        }
        texture = GL11.glGenTextures();
        GlTextures.resetUnpackState();
        GL11.glBindTexture(target, texture);
        // A sampler object another mod left on the unit would override the parameters set here.
        GL33.glBindSampler(UNIT, 0);
        while (GL11.glGetError() != GL11.GL_NO_ERROR) {
            // Earlier errors are not the allocation's.
        }
        GL42.glTexStorage3D(target, mip + 1, format, SIDE, SIDE, layers);
        if (GL11.glGetError() != GL11.GL_NO_ERROR) {
            throw new IllegalStateException("Cannot allocate " + layers + " atlas layers");
        }
        GL11.glTexParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, mip);
        GL11.glTexParameteri(target, GL11.GL_TEXTURE_MIN_FILTER,
                mip == 0 ? GL11.GL_NEAREST : GL11.GL_NEAREST_MIPMAP_LINEAR);
        GL11.glTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(target, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(target, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
    }

    private static void uploadCompressed(List<List<TextureAtlasSprite>> pages, int mip) {
        int format = Target.BC7.glFormat();
        allocate(format, pages.size(), mip);
        var summary = new TiledAtlasEncoder.Summary();
        for (int layer = 0; layer < pages.size(); layer++) {
            var sprites = pages.get(layer).toArray(TextureAtlasSprite[]::new);
            var encoded = TiledAtlasEncoder.encode("minecraft:textures/atlas/blocks.png", Target.BC7,
                    sprites, SIDE, SIDE, mip, mip + 1, AtlasChains.cache(), summary);
            if (encoded == null || !encoded.isComplete()) {
                throw new IllegalStateException("Cannot encode page " + layer);
            }
            for (var level : encoded.levels()) {
                GL13.glCompressedTexSubImage3D(GL30.GL_TEXTURE_2D_ARRAY, level.level(), 0, 0, layer,
                        level.width(), level.height(), 1, format, level.compressedBlocks());
            }
        }
        LOGGER.info("Uploaded {} BC7 layers, {} strips reused, {} encoded, {} cache errors",
                pages.size(), summary.reused, summary.encoded, summary.failures);
    }

    private static void uploadPlain(List<List<TextureAtlasSprite>> pages, int mip) {
        allocate(GL11.GL_RGBA8, pages.size(), mip);
        for (int layer = 0; layer < pages.size(); layer++) {
            for (var sprite : pages.get(layer)) {
                var levels = sprite.contents().byMipLevel;
                for (int level = 0; level <= mip && level < levels.length; level++) {
                    var image = levels[level];
                    int width = Math.max(1, sprite.contents().width() >> level);
                    int height = Math.max(1, sprite.contents().height() >> level);
                    var pixels = org.lwjgl.system.MemoryUtil.memAllocInt(width * height);
                    try {
                        for (int y = 0; y < height; y++) {
                            for (int x = 0; x < width; x++) {
                                pixels.put(y * width + x, GameSprites.abgr(image, x, y));
                            }
                        }
                        GL12.glTexSubImage3D(GL30.GL_TEXTURE_2D_ARRAY, level, sprite.getX() >> level,
                                sprite.getY() >> level, layer, width, height, 1, GL11.GL_RGBA,
                                GL11.GL_UNSIGNED_BYTE, pixels);
                    } finally {
                        org.lwjgl.system.MemoryUtil.memFree(pixels);
                    }
                }
            }
        }
    }
}
//?}

//? if =1.21.1 {
package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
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

    private PagedBlocks() {}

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

    public static SpriteLoader.Preparations stitch(ResourceLocation atlas, List<SpriteContents> sprites,
                                                   int requested, int maximum,
                                                   boolean previousOversize, Executor executor) {
        long area = 0;
        int mip = requested;
        int mask = (1 << requested) - 1;
        for (var sprite : sprites) {
            area += (long) ((sprite.width() + mask) & ~mask) * ((sprite.height() + mask) & ~mask);
            mip = Math.min(mip, Integer.numberOfTrailingZeros(sprite.width() | sprite.height()));
        }
        if (!previousOversize && !Boolean.getBoolean("tessera.forcePages")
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
        if (texture != 0) {
            GL11.glDeleteTextures(texture);
            texture = 0;
        }
    }

    public static void upload(SpriteLoader.Preparations data) {
        int layers = data.regions().values().stream().mapToInt(s -> ((Sprite) s).page).max().orElseThrow();
        if (layers < 1 || layers > GL11.glGetInteger(GL30.GL_MAX_ARRAY_TEXTURE_LAYERS)
                || UNIT >= GL11.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS)) {
            throw new IllegalStateException("Unsupported GPU page count or texture units");
        }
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
        int target = GL30.GL_TEXTURE_2D_ARRAY;
        int mip = data.mipLevel();
        int format = Target.BC7.glFormat();
        long start = System.nanoTime();
        try {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT);
            texture = GL11.glGenTextures();
            GL11.glBindTexture(target, texture);
            GL42.glTexStorage3D(target, mip + 1, format, SIDE, SIDE, layers);
            GL11.glTexParameteri(target, GL12.GL_TEXTURE_MAX_LEVEL, mip);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_MIN_FILTER,
                    mip == 0 ? GL11.GL_NEAREST : GL11.GL_NEAREST_MIPMAP_LINEAR);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(target, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            if (GL11.glGetTexLevelParameteri(target, 0, GL12.GL_TEXTURE_DEPTH) != layers) {
                throw new IllegalStateException("Cannot allocate " + layers + " BC7 atlas layers");
            }
            var summary = new TiledAtlasEncoder.Summary();
            for (int layer = 0; layer < layers; layer++) {
                var sprites = pages.get(layer).toArray(TextureAtlasSprite[]::new);
                var encoded = TiledAtlasEncoder.encode("minecraft:textures/atlas/blocks.png", Target.BC7,
                        sprites, SIDE, SIDE, mip, mip + 1, AtlasChains.cache(), summary);
                if (encoded == null || !encoded.isComplete()) {
                    throw new IllegalStateException("Cannot encode page " + layer);
                }
                for (var level : encoded.levels()) {
                    GL13.glCompressedTexSubImage3D(target, level.level(), 0, 0, layer,
                            level.width(), level.height(), 1, format, level.compressedBlocks());
                }
            }
            LOGGER.info("Uploaded {} BC7 layers, {} strips reused, {} encoded, {} cache errors in {} ms",
                    layers, summary.reused, summary.encoded, summary.failures,
                    (System.nanoTime() - start) / 1000000);
        } finally {
            GL13.glActiveTexture(previous);
        }
    }
}
//?}

package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.AtlasFormats;
import net.bichal.mods.tessera.atlas.Fingerprint;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.util.TesseraHasher;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.ObjIntConsumer;

/** Single-frame tickers that mutate their sprite images on the render thread. */
public final class DynamicSprites {
    private static final Set<SpriteContents> TICKING = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));

    private final Map<NativeImage, TextureAtlasSprite> owners = new IdentityHashMap<>();
    private final Map<TextureAtlasSprite, Integer> dirty = new IdentityHashMap<>();
    private boolean reported;
    private final Thread owner = Thread.currentThread();

    public static void observe(SpriteContents contents) {
        if (!GameSprites.isAnimated(contents)) {
            TICKING.add(contents);
        }
    }

    static boolean procedural(SpriteContents contents) {
        return contents.getClass() != SpriteContents.class && TICKING.contains(contents);
    }

    /** A ticker can generate random pixels before fingerprinting. Hash its placement instead. */
    static Fingerprint fingerprint(Collection<TextureAtlasSprite> sprites, int width, int height, int mip) {
        var stable = new ArrayList<TextureAtlasSprite>();
        var layout = TesseraHasher.newDigest();
        var ordered = new ArrayList<>(sprites);
        ordered.sort(Comparator.comparingInt(TextureAtlasSprite::getY).thenComparingInt(TextureAtlasSprite::getX));
        for (var sprite : ordered) {
            SpriteContents contents = sprite.contents();
            if (!procedural(contents)) {
                stable.add(sprite);
                continue;
            }
            String entry = contents.name() + "@" + sprite.getX() + "," + sprite.getY() + ":"
                    + contents.width() + "x" + contents.height() + ";";
            layout.update(entry.getBytes(StandardCharsets.UTF_8));
        }
        if (stable.isEmpty()) {
            return null;
        }
        Fingerprint base = Fingerprint.of(stable, width, height, mip, null);
        if (base == null) {
            return null;
        }
        layout.update(base.digest().getBytes(StandardCharsets.UTF_8));
        return new Fingerprint(TesseraHasher.hex(layout), AtlasFormats.Alpha.BLENDED, width, height);
    }

    DynamicSprites(TextureAtlas atlas) {
        for (var sprite : GameSprites.textures(atlas)) {
            if (procedural(sprite.contents())) {
                for (NativeImage image : sprite.contents().byMipLevel) {
                    owners.put(image, sprite);
                }
            }
        }
    }

    boolean capture(NativeImage image, int level, int x, int y, int width, int height) {
        if (Thread.currentThread() != owner) {
            return false;
        }
        TextureAtlasSprite sprite = owners.get(image);
        if (sprite == null) {
            return false;
        }
        SpriteContents contents = sprite.contents();
        if (level < 0 || level >= contents.byMipLevel.length || contents.byMipLevel[level] != image
                || x != sprite.getX() >> level || y != sprite.getY() >> level
                || width != contents.width() >> level || height != contents.height() >> level
                || image.getWidth() != width || image.getHeight() != height) {
            return false;
        }
        if (!reported) {
            reported = true;
            org.slf4j.LoggerFactory.getLogger("Tessera/Animations")
                    .info("Intercepted procedural sprite upload for {}", contents.name());
        }
        dirty.merge(sprite, level, Math::max);
        return true;
    }

    void drain(ObjIntConsumer<TextureAtlasSprite> draw) {
        try {
            dirty.forEach((sprite, last) -> draw.accept(sprite, last));
        } finally {
            dirty.clear();
        }
    }
}

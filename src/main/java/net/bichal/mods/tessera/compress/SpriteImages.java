package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.celeris.platform.Mods;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;

/**
 * Frees the sprite images the game keeps in RAM after uploading an atlas: a copy of the whole atlas, mip
 * levels included, that nothing in the game reads again until the next reload makes new ones. Animated
 * sprites keep theirs, which their frames are drawn from, unless the GPU has them already ({@link AtlasPlayer}).
 *
 * <p>{@code releaseSpriteMipmaps} (on by default) frees the mip levels past the base; {@code
 * releaseSpriteImages} (off) the base as well, which some mods do read later, to look at a texture's colours
 * or transparency. Not that of item sprites: item models are made from their outline, and NeoForge makes those
 * of fluid containers only when one is first drawn. No base at all with ModernFix, whose dynamic resources make
 * item models during play, from any texture: block ones and armour trims too.
 *
 * <p>Render thread only.
 */
public final class SpriteImages {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/SpriteImages");
    /** Ticks after the last atlas upload before anything is freed: other mods look at new atlases around then. */
    private static final int SETTLE_TICKS = 200;

    private static final Set<TextureAtlas> WAITING = Collections.newSetFromMap(new IdentityHashMap<>());
    private static int ticksLeft;

    private SpriteImages() {
    }

    /** The game has just uploaded {@code atlas} from new sprites. */
    public static void uploaded(TextureAtlas atlas) {
        WAITING.add(atlas);
        ticksLeft = SETTLE_TICKS;
    }

    /** Whether some atlas's images are still to be freed (self-test). */
    public static boolean pending() {
        return !WAITING.isEmpty();
    }

    public static void tick() {
        if (WAITING.isEmpty()) {
            return;
        }
        if (!GpuPipeline.idle()) {
            ticksLeft = SETTLE_TICKS; // should the GPU fail, the CPU needs them after all
            return;
        }
        if (--ticksLeft > 0) {
            return;
        }
        boolean mipmaps = Config.get(Config.RELEASE_SPRITE_MIPMAPS), base = Config.get(Config.RELEASE_SPRITE_IMAGES);
        long freed = 0;
        if (mipmaps || base) {
            for (TextureAtlas atlas : WAITING) {
                for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
                    freed += release(sprite.contents(), base);
                }
            }
        }
        WAITING.clear();
        if (freed > 0) {
            TesseraLogs.detail(LOGGER, "Freed {} MB of sprite images the game had already uploaded.",
                    String.format(Locale.ROOT, "%.1f", freed / (1024.0 * 1024.0)));
        }
    }

    /** Whether the GPU has every frame of an animated sprite, which its images are then not needed for. */
    public static boolean onGpu(SpriteContents contents) {
        return AtlasPlayer.plays(contents);
    }

    /** Whether a sprite's full-size image stays whatever the settings. */
    public static boolean keepsBase(SpriteContents contents) {
        return Mods.isLoaded("modernfix") || contents.name().getPath().startsWith("item");
    }

    /** Frees a static sprite's images past the base, or all of them; returns the bytes they took. */
    private static long release(SpriteContents contents, boolean releaseBase) {
        boolean base = releaseBase && !keepsBase(contents);
        NativeImage[] images = contents.byMipLevel;
        if (images.length == 0 || DynamicSprites.procedural(contents)
                || GameSprites.isAnimated(contents) && !AtlasPlayer.plays(contents)) {
            return 0;
        }
        long freed = 0;
        if (images.length > 1) {
            // A later reader finds a sprite without mip levels rather than one with closed images.
            contents.byMipLevel = new NativeImage[]{images[0]};
        }
        for (int level = base ? 0 : 1; level < images.length; level++) {
            if (GameSprites.isOpen(images[level])) {
                freed += 4L * images[level].getWidth() * images[level].getHeight();
                images[level].close();
            }
        }
        return freed;
    }
}

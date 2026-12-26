package net.bichal.mods.tessera.compress;

import com.mojang.blaze3d.platform.NativeImage;
import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.AnimationFrames.Images;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

/**
 * The precoding of one atlas's frames ({@link AnimationPrecoder}), from the disk cache where it has them. While it runs, the
 * animations hold the frame the atlas has instead of encoding every frame they show on the render thread; once the
 * precoded frames are in, every animation is drawn again from them. Render thread only.
 */
final class AnimationPrecode {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/Animations");

    boolean running;
    /** The atlas was dropped, by a reload for example: nobody waits for its frames. Read by the worker. */
    volatile boolean dropped;
    /** From 1.21.11: every animation is drawn on the next tick, whether its frame changed or not. */
    boolean redrawAll;
    /** Up to 1.21.10: the last frame held back for each region, by its place in the atlas. */
    final Map<Long, Runnable> held = new LinkedHashMap<>();
    /** Most steps a transition between two frames is blended in, see {@link AnimationPrecoder#maxSteps}. */
    int maxSteps = Integer.MAX_VALUE;

    /**
     * Encodes every frame of every animated sprite in the atlas in the background ({@link AnimationPrecoder}).
     * Only the sprites' images are copied here (a later reload may close them).
     *
     * @param levels         the last mip level to do
     * @param spritesByState from 1.21.11 on: the atlas's animation states and their sprites
     * @param timelines      up to 1.21.10: gets the sequence of each interpolated sprite
     * @param then           gets the frames, on the render thread
     */
    void start(TextureAtlas atlas, Target target, int levels, Map<Object, TextureAtlasSprite> spritesByState,
               Map<SpriteContents, AnimationReader.Timeline> timelines, Consumer<AnimationPrecoder.Result> then) {
        long readStart = System.nanoTime();
        Map<SpriteContents, Object> stateBySprite = new IdentityHashMap<>();
        spritesByState.forEach((animation, sprite) -> stateBySprite.put(sprite.contents(), animation));
        List<TextureAtlasSprite> animated = new ArrayList<>();
        for (TextureAtlasSprite sprite : GameSprites.textures(atlas)) {
            if (GameSprites.isAnimated(sprite.contents())) {
                animated.add(sprite);
            }
        }
        // By name: the atlas's map lists them in another order each time the game starts, and the frames'
        // cache entry is found by their order too.
        animated.sort(Comparator.comparing(sprite -> sprite.contents().name().toString()));
        List<AnimationPrecoder.Sprite> sprites = new ArrayList<>(animated.size());
        for (TextureAtlasSprite sprite : animated) {
            SpriteContents contents = sprite.contents();
            NativeImage[] images = contents.byMipLevel;
            if (images == null || images.length == 0 || !GameSprites.isOpen(images[0])) {
                continue;
            }
            int frameLevels = Math.min(levels, images.length - 1);
            while (frameLevels > 0 && !GameSprites.isOpen(images[frameLevels])) {
                frameLevels--;
            }
            Object animation = stateBySprite.get(contents);
            AnimationReader.Timeline timeline = GlTextures.GPU_ANIMATION
                    ? (animation != null && AnimationReader.AVAILABLE ? AnimationReader.timeline(animation) : null)
                    : AnimationReader.legacyTimeline(contents);
            if (!GlTextures.GPU_ANIMATION && timeline != null && timeline.interpolated()) {
                timelines.put(contents, timeline);
            }
            sprites.add(new AnimationPrecoder.Sprite(contents, contents.width(), contents.height(),
                    GameSprites.padding(sprite), Math.max(1, images[0].getWidth() / contents.width()), frameLevels,
                    GameSprites.uniqueFrames(contents), timeline, Images.copy(images, 0, frameLevels)));
        }
        if (sprites.isEmpty()) {
            return;
        }
        long readMillis = (System.nanoTime() - readStart) / 1_000_000;
        int quality = Config.get(Config.COMPRESSION_QUALITY);
        int memory = Config.get(Config.ANIMATION_MEMORY_MB);
        int steps = maxSteps = AnimationPrecoder.maxSteps(sprites, target, (long) memory << 20);
        if (steps < Integer.MAX_VALUE) {
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Blended animation frames would take more than {} MB (animationMemoryMb): at most {} steps"
                    + " between two frames.", memory, steps);
        }
        running = true;
        AnimationWorker.encode(() -> {
            try {
                if (dropped) {
                    return;
                }
                long start = System.nanoTime();
                String key = AnimationPrecoder.cacheKey(sprites, quality, steps);
                AnimationPrecoder.Result stored = load(key, sprites, target, quality, steps);
                AnimationPrecoder.Result result = stored != null ? stored
                        : AnimationPrecoder.encode(sprites, target, quality, steps, () -> dropped);
                net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Precoded {} animation frames and {} blended frames ({} mip level(s)): {} ms copying"
                                + " sprite images on the render thread, {} ms {} in the background.",
                        result.stills(), result.blends(), levels + 1, readMillis, (System.nanoTime() - start) / 1_000_000,
                        stored != null ? "reading them from the disk cache" : "building and encoding");
                AnimationWorker.handOff(() -> {
                    if (dropped) {
                        return;
                    }
                    finish();
                    then.accept(result);
                });
                if (stored == null) {
                    store(key, result, target, quality); // the animations already have them
                }
            } catch (CancellationException e) {
                LOGGER.debug("Precoding of a dropped atlas's animations stopped");
            } catch (Throwable t) { // running out of memory included: the animations must move again
                LOGGER.warn("Precoding animation frames failed; they are encoded when first shown", t);
                AnimationWorker.handOff(this::finish);
            }
        });
    }

    /** Its animations move again, all drawn on the next tick (render thread). */
    private void finish() {
        running = false;
        redrawAll = true;
    }

    private static AnimationPrecoder.Result load(String key, List<AnimationPrecoder.Sprite> sprites,
                                                 Target target, int quality, int maxSteps) {
        try {
            return AnimationPrecoder.load(AtlasChains.cache(), key, sprites, target, quality, maxSteps);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Ignoring unreadable animation frames {}", key, e);
            return null;
        }
    }

    private static void store(String key, AnimationPrecoder.Result result, Target target, int quality) {
        try {
            AnimationPrecoder.store(AtlasChains.cache(), key, result, target, quality);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            LOGGER.debug("Animation frames not kept in the disk cache", e);
        }
    }
}

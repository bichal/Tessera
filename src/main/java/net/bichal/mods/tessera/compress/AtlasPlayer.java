package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.AnimationReader.Frame;
import net.bichal.mods.tessera.compress.AnimationReader.Timeline;
import net.bichal.mods.tessera.selftest.TesseraSelfTest;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shows the animations of one compressed atlas without the CPU touching a frame: the shaders that draw the atlas do
 * it ({@link ShaderAnimations}), or the GPU encodes and copies the frames ({@link GpuAnimations}). What it is told
 * is which frame each sprite is at, once per tick, from wherever the running version of the game keeps that.
 * Render thread.
 */
abstract class AtlasPlayer {

    private static final Map<TextureAtlas, AtlasPlayer> PLAYERS = new IdentityHashMap<>();
    /** The one whose atlas the game is going through (up to 1.21.10). */
    private static AtlasPlayer cycling;

    final TextureAtlas atlas;
    private final Map<Object, TextureAtlasSprite> spritesByState;
    private final Map<SpriteContents, Timeline> timelines = new IdentityHashMap<>();

    /** @param spritesByState 1.21.11+: {@link GameSprites#animatedSprites} */
    AtlasPlayer(TextureAtlas atlas, Collection<SpriteContents> animated, Map<Object, TextureAtlasSprite> spritesByState) {
        this.atlas = atlas;
        this.spritesByState = spritesByState;
        if (!GlTextures.GPU_ANIMATION) {
            for (SpriteContents contents : animated) {
                Timeline timeline = AnimationReader.legacyTimeline(contents);
                if (timeline != null) {
                    timelines.put(contents, timeline);
                }
            }
        }
        spritesByState.forEach((state, sprite) -> {
            Timeline timeline = AnimationReader.timeline(state);
            if (timeline != null) {
                timelines.put(sprite.contents(), timeline);
            }
        });
    }

    /** The whole sequence of an animation, or null when it cannot be read. */
    final Timeline timeline(SpriteContents contents) {
        return timelines.get(contents);
    }

    /** Whether it has the frames of this sprite. */
    abstract boolean has(SpriteContents contents);

    /** The sprite is at this frame now. */
    abstract void set(SpriteContents contents, Frame frame);

    /** Every {@link #set} of this tick has been made. */
    abstract void flush();

    /** Frees what it has on the GPU. */
    abstract void release();

    // ---- all of them ----

    /** From now on {@code player} shows its atlas's animations. */
    static void start(AtlasPlayer player) {
        stop(player.atlas);
        PLAYERS.put(player.atlas, player);
        if (GlTextures.GPU_ANIMATION) {
            player.draw(true);
        }
    }

    /** {@code atlas} is about to be uploaded again. */
    public static void stop(TextureAtlas atlas) {
        AtlasPlayer player = PLAYERS.remove(atlas);
        if (player != null) {
            player.release();
        }
    }

    /**
     * Has {@code atlas}'s animations stand still, while the GPU encodes them, until another player starts or
     * {@link #resume}.
     */
    static AtlasPlayer pause(TextureAtlas atlas) {
        AtlasPlayer paused = new AtlasPlayer(atlas, List.of(), Map.of()) {
            @Override
            boolean has(SpriteContents contents) {
                return false;
            }

            @Override
            void set(SpriteContents contents, Frame frame) {
            }

            @Override
            void flush() {
            }

            @Override
            void release() {
            }
        };
        start(paused);
        return paused;
    }

    /** The game animates its atlas again, unless another player has taken over. */
    static void resume(AtlasPlayer paused) {
        PLAYERS.remove(paused.atlas, paused);
    }

    static AtlasPlayer of(TextureAtlas atlas) {
        return PLAYERS.get(atlas);
    }

    /** Whether one of them has this sprite's frames: its images are then not needed any more. */
    static boolean plays(SpriteContents contents) {
        for (AtlasPlayer player : PLAYERS.values()) {
            if (player.has(contents)) {
                return true;
            }
        }
        return false;
    }

    /** Up to 1.21.10: the game goes through {@code atlas}'s animations, each arriving at {@link #show} or {@link #showBlend}. */
    static void beginCycle(TextureAtlas atlas) {
        cycling = PLAYERS.get(atlas);
    }

    static boolean cycling() {
        return cycling != null;
    }

    static void dropCycle() {
        cycling = null;
    }

    static void endCycle() {
        if (cycling != null) {
            AtlasPlayer player = cycling;
            cycling = null;
            player.flushTimed();
        }
    }

    /** A frame on its own, at a column and row of the sprite's image; false when no player shows it. */
    static boolean show(SpriteContents contents, int column, int row, boolean own) {
        if (cycling == null) {
            return false;
        }
        if (own) { // else a blend some mod made, of no use here
            cycling.set(contents, AnimationFrames.still(column, row));
        }
        return true;
    }

    static boolean showBlend(SpriteContents contents, int index, int subFrame) {
        if (cycling == null) {
            return false;
        }
        Timeline timeline = cycling.timelines.get(contents);
        if (timeline != null && index < timeline.indices().length && AnimationFrames.drawsBlend(timeline, index, subFrame)) {
            cycling.set(contents, AnimationFrames.blendAt(timeline, index, subFrame, Integer.MAX_VALUE));
        }
        return true;
    }

    /** From 1.21.11 on: what {@code TextureAtlas.uploadAnimationFrames} would draw. */
    static boolean drawFrames(TextureAtlas atlas) {
        AtlasPlayer player = PLAYERS.get(atlas);
        if (player == null) {
            return false;
        }
        player.draw(false);
        return true;
    }

    private void draw(boolean every) {
        spritesByState.forEach((animation, sprite) -> {
            if (every || AnimationReader.needsToDraw(animation)) {
                set(sprite.contents(), AnimationReader.read(animation, Integer.MAX_VALUE));
            }
        });
        flushTimed();
    }

    private void flushTimed() {
        long start = TesseraSelfTest.ENABLED ? System.nanoTime() : 0L;
        flush();
        if (TesseraSelfTest.ENABLED) {
            AnimationStats.addDraw(System.nanoTime() - start);
        }
    }
}

package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.ShaderMods;
import net.bichal.mods.tessera.compress.AnimationReader.Frame;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.AnimationReader.Timeline;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code animationsInShader}: the block atlas's animations played by the shaders that draw it, as game engines
 * play a flipbook. Every frame of every animated sprite is in the atlas from the start, below the game's own
 * sprites, compressed with it and kept in the disk cache with it. The shaders ({@link AnimationShaders}) move
 * the coordinates of an animated sprite to its current frame, and blend it with the next one where the sprite
 * asks for it. Each tick only a table of some dozens of coordinates goes to the GPU: no frame is ever copied
 * or uploaded.
 *
 * <p>The game's coordinates still point at the sprite's own place, which holds its first frame. A shader
 * that was not rewritten shows that one, still.
 *
 * <p>With {@code splitAnimations} the frames are not in the atlas: what is shown now is in a small texture of its own
 * ({@link MovingSprites}), where the shaders read it.
 *
 * <p>Off with Kerria, which draws frames into the atlas itself, and while a shader pack is in use, whose
 * shaders are its own. The settings are read once: the shaders are rewritten when they are compiled.
 */
public final class ShaderAnimations {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/ShaderAnimations");

    /** How the shaders play them. */
    enum Way {
        NONE,
        /** {@code animationsInShader}: every frame is in the atlas. */
        ATLAS,
        /** {@code splitAnimations}: those that are shown are in {@link MovingSprites}. */
        SPLIT
    }

    private static volatile Way way;

    private ShaderAnimations() {
    }

    /** Whether one of the two settings was on when the game started, and nothing speaks against it. Any thread. */
    public static boolean enabled() {
        return way() != Way.NONE;
    }

    static boolean split() {
        return way() == Way.SPLIT;
    }

    /** Whether the driver has a texture unit left for {@code splitAnimations}, as far as is known. Any thread. */
    public static boolean splitPossible() {
        return !ShaderUnits.cannotSplit();
    }

    private static Way way() {
        Way known = way;
        if (known == null) {
            Way wanted = Config.atStartup(Config.SPLIT_ANIMATIONS) ? Way.SPLIT : Config.atStartup(Config.ANIMATIONS_IN_SHADER) ? Way.ATLAS : Way.NONE;
            String against = wanted == Way.NONE ? null : ModCompat.isKerriaLoaded() ? "Kerria draws the animations"
                    : !AtlasShaders.possibleHere() ? "not possible on this system or in this version of Minecraft" : null;
            if (against != null) {
                LOGGER.info("{} stays off: {}.", wanted == Way.SPLIT ? "splitAnimations" : "animationsInShader", against);
            }
            way = known = against == null ? wanted : Way.NONE;
        }
        if (known == Way.SPLIT && ShaderUnits.cannotSplit()) { // which is only known once the driver was asked
            known = Config.atStartup(Config.ANIMATIONS_IN_SHADER) ? Way.ATLAS : Way.NONE;
        }
        return known != Way.NONE && Health.failed(Module.SHADERS) ? Way.NONE : known;
    }

    /** Reads the settings again. Only right before everything is loaded again, shaders and textures alike. */
    public static void settingChanged() {
        way = null;
    }

    // ---- where the frames go ----

    /** A sprite as laid out: its padded top left corner in the atlas. */
    public record Placed(SpriteContents contents, int x, int y, int padding) {
    }

    /**
     * An animated sprite and its frames.
     *
     * @param width  with padding, as {@code height}
     * @param frames the frames' indices in the sprite's image, without 0, which is where the sprite is
     * @param at     each one's place in the atlas: x, y
     */
    public record Strip(Placed sprite, int width, int height, int columns, int[] frames, int[] at) {
    }

    /**
     * The atlas with every frame: its height, and where they are.
     *
     * @param split {@code splitAnimations}: without any of them. As it was laid out, whatever {@link #way} says by the time it is encoded
     */
    public record Layout(int width, int height, List<Strip> strips, boolean split) {
    }

    /** The height the atlas being laid out on this thread needs for its frames, or 0 to leave it alone. */
    public static int extendedHeight(Collection<Placed> sprites, int width, int mipLevel, int maxHeight) {
        String atlas = AtlasShaders.stitchedAtlas();
        if (atlas == null || !AtlasShaders.isBlocks(atlas) || !enabled() || !compressesAnimated() || !split() && !AtlasKernel.available() && !GpuPipeline.enabled()
                || ShaderUnits.unsupported() || ShaderMods.packInUse() || !ShaderMods.gameShadersDrawTheBlocks()) {
            return 0;
        }
        Layout layout = layout(sprites, width, mipLevel, !split());
        if (layout != null && layout.height() > maxHeight) {
            TesseraLogs.detail(LOGGER, "animationsInShader is off with these resource packs: the atlas would be {} texels high, over the {} allowed.",
                    layout.height(), maxHeight);
            return 0;
        }
        return layout == null ? 0 : layout.height();
    }

    /** Where the frames of an atlas the game is uploading are; null when it was not laid out for them. */
    public static Layout layoutOf(String atlas, Collection<TextureAtlasSprite> sprites, int width, int height, int mipLevel) {
        if (!AtlasShaders.isBlocks(atlas) || !enabled() || !compressesAnimated() || !AtlasShaders.rewritten()
                || ShaderMods.packInUse() || !ShaderMods.gameShadersDrawTheBlocks()) {
            return null;
        }
        List<Placed> placed = new ArrayList<>(sprites.size());
        for (TextureAtlasSprite sprite : sprites) {
            placed.add(new Placed(sprite.contents(), sprite.getX(), sprite.getY(), GameSprites.padding(sprite)));
        }
        Layout layout = layout(placed, width, mipLevel, !split());
        // It may be higher: up to 1.21.10 an atlas never gets smaller than it was before a reload.
        if (layout == null || layout.height() > height || !AtlasShaders.tellsApart(width, height)) {
            TesseraLogs.detail(LOGGER, "The shaders do not play {}: it was not laid out for its frames ({} texels high, {} with them).", atlas, height,
                    layout == null ? "none" : layout.height());
            return null;
        }
        layout = new Layout(width, height, layout.strips(), layout.split());
        if (cell(layout) == 0 || layout.split() && !MovingSprites.possible(layout.strips(), mipLevel)) {
            LOGGER.warn("The shaders do not play the {} animations of {}: too many or too large for this graphics card, or their images cannot be read.",
                    layout.strips().size(), atlas);
            return null;
        }
        return layout;
    }

    /** The side of the squares that the map has a number for each of, or 0 when it or the table would be too large. Before the atlas is compressed. */
    private static int cell(Layout layout) {
        int cell = AtlasShaders.gcd(layout.width(), layout.height());
        for (Strip strip : layout.strips()) {
            cell = AtlasShaders.gcd(AtlasShaders.gcd(AtlasShaders.gcd(AtlasShaders.gcd(cell, strip.sprite().x()), strip.sprite().y()),
                    strip.width()), strip.height());
        }
        return cell <= 0 || (long) (layout.width() / cell) * (layout.height() / cell) > MAX_MAP_CELLS
                || layout.strips().size() > Math.min(65535, GpuCapabilities.maxTextureSize()) ? 0 : cell;
    }

    /**
     * The settings only, not whether frames can be written into a compressed atlas here
     * ({@code AtlasPolicy.mayCompressAnimated}): none is. Intel's integrated GPUs, which stall on that, can use this.
     */
    private static boolean compressesAnimated() {
        return Config.get(Config.COMPRESS_ANIMATED_ATLASES) && !Config.get(Config.DISABLE_NATIVE_COMPRESSION);
    }

    /**
     * The same for the same sprites, whatever their order: once while laying out, once while uploading.
     *
     * @param withFrames whether the frames go into the atlas
     */
    static Layout layout(Collection<Placed> sprites, int width, int mipLevel, boolean withFrames) {
        int bottom = 0;
        List<Placed> animated = new ArrayList<>();
        for (Placed sprite : sprites) {
            bottom = Math.max(bottom, sprite.y() + sprite.contents().height() + 2 * sprite.padding());
            if (GameSprites.isAnimated(sprite.contents())) {
                animated.add(sprite);
            }
        }
        if (animated.isEmpty()) {
            return null;
        }
        animated.sort(Comparator.<Placed>comparingInt(sprite -> -sprite.contents().height())
                .thenComparingInt(sprite -> -sprite.contents().width())
                .thenComparing(sprite -> sprite.contents().name().toString()));
        // Frames stay on the same grid as their sprites at every mip level, and no level ends in part of a block.
        int grid = 1 << mipLevel, unit = 4 << mipLevel;
        int x = 0, y = align(bottom, unit), rowHeight = 0;
        List<Strip> strips = new ArrayList<>();
        for (Placed sprite : animated) {
            SpriteContents contents = sprite.contents();
            int[] frames = !withFrames ? new int[0] : Arrays.stream(GameSprites.uniqueFrames(contents)).filter(frame -> frame != 0)
                    .sorted().distinct().toArray();
            int w = contents.width() + 2 * sprite.padding(), h = contents.height() + 2 * sprite.padding();
            int[] at = new int[frames.length * 2];
            for (int i = 0; i < frames.length; i++) {
                if (x + w > width) {
                    x = 0;
                    y += rowHeight;
                    rowHeight = 0;
                }
                at[i * 2] = x;
                at[i * 2 + 1] = y;
                x += align(w, grid);
                rowHeight = Math.max(rowHeight, align(h, grid));
            }
            strips.add(new Strip(sprite, w, h, Math.max(1, GameSprites.imageWidth(contents) / contents.width()), frames, at));
        }
        int height = align(y + rowHeight, unit);
        while (!AtlasShaders.tellsApart(width, height)) {
            height += unit;
        }
        return new Layout(width, height, List.copyOf(strips), !withFrames);
    }

    private static int align(int value, int unit) {
        return (value + unit - 1) / unit * unit;
    }

    // ---- playing them ----

    private static final int TABLES = 4;

    /**
     * Where in its sequence an animation is that the game only mentions when it shows another frame. Counts the ticks in
     * between, and follows the game whenever it does.
     */
    static final class Clock {
        private final Timeline timeline;
        private int position, elapsed;
        private boolean shown = true;

        Clock(Timeline timeline) {
            this.timeline = timeline;
        }

        /** The game shows this frame from this tick on. */
        void show(int frame) {
            int[] frames = timeline.indices();
            // Ahead of the game, or on time: a frame that lasts longer than the count comes from further on.
            for (int i = 0; i < frames.length; i++) {
                int at = (position + i) % frames.length;
                if (frames[at] == frame) {
                    position = at;
                    break;
                }
            }
            elapsed = 0;
            shown = true;
        }

        void tick() {
            if (shown) {
                shown = false;
            } else if (++elapsed >= timeline.times()[position]) {
                position = (position + 1) % timeline.indices().length; // the same picture again: the game says nothing
                elapsed = 0;
            }
        }

        int frame() {
            return timeline.indices()[position];
        }

        int next() {
            return timeline.indices()[(position + 1) % timeline.indices().length];
        }

        float progress() {
            return (float) elapsed / Math.max(1, timeline.times()[position]);
        }
    }

    /** The atlas being played. */
    private static final class Playing extends AtlasPlayer {
        final Layout layout;
        final Map<SpriteContents, Integer> indices = new IdentityHashMap<>();
        /** Two rows of four floats per animation: the shifts to its frame and to the next one; how much of that one, and the atlas's size. */
        final FloatBuffer table;
        final int map;
        /** {@code splitAnimations}: where the frames are, instead of in the atlas; null without. */
        final MovingSprites moving;
        private final int[] place = new int[2];
        /** {@code smoothAnimations}: per animation the game does not blend, where in its sequence it is; null for others. */
        final Clock[] clocks;
        /**
         * Copies of the table on the GPU, written in turn: the one last written may still be in use for the frame
         * before, and writing to it then would wait for that frame to be drawn.
         */
        final int[] frames;
        int current;
        boolean changed = true;
        boolean released;

        Playing(TextureAtlas atlas, Layout layout, Map<Object, TextureAtlasSprite> spritesByState, int map, int[] frames, int firstLevel,
                int mipLevel) {
            super(atlas, layout.strips().stream().map(strip -> strip.sprite().contents()).toList(), spritesByState);
            this.layout = layout;
            this.map = map;
            this.frames = frames;
            int animations = layout.strips().size();
            boolean split = layout.split();
            this.clocks = new Clock[animations];
            boolean[] blended = new boolean[animations];
            for (int i = 0; i < animations; i++) {
                Timeline timeline = Config.get(Config.SMOOTH_ANIMATIONS) ? timeline(layout.strips().get(i).sprite().contents()) : null;
                clocks[i] = timeline == null || timeline.interpolated() ? null : new Clock(timeline);
                Timeline own = split ? timeline(layout.strips().get(i).sprite().contents()) : null;
                blended[i] = clocks[i] != null || own != null && own.interpolated();
                indices.put(layout.strips().get(i).sprite().contents(), i);
            }
            this.moving = split ? new MovingSprites(layout.strips(), blended, mipLevel) : null;
            this.table = MemoryUtil.memCallocFloat(animations * 8);
            for (int i = 0; i < animations; i++) {
                table.put((animations + i) * 4 + 1, layout.width() >> firstLevel).put((animations + i) * 4 + 2, layout.height() >> firstLevel)
                        .put((animations + i) * 4 + 3, 1 << firstLevel);
            }
            for (int i = 0; split && i < animations; i++) {
                // Until the game says something of it, which may take long: as the atlas was.
                Timeline timeline = timeline(layout.strips().get(i).sprite().contents());
                show(i, layout.strips().get(i), timeline == null ? 0 : timeline.indices()[0], -1, 0.0F);
            }
        }

        /** Not when they are sent as they come up: then the images are needed. */
        @Override
        boolean has(SpriteContents contents) {
            return moving == null && indices.containsKey(contents);
        }

        @Override
        void set(SpriteContents contents, Frame frame) {
            Integer index = indices.get(contents);
            if (index == null) {
                return;
            }
            Strip strip = layout.strips().get(index);
            if (clocks[index] != null) {
                clocks[index].show(frame.row() * strip.columns() + frame.column());
                return; // flush() places it
            }
            boolean blended = frame.interpolated() && frame.progress() > 0.0;
            show(index, strip, frame.row() * strip.columns() + frame.column(),
                    blended ? frame.nextRow() * strip.columns() + frame.nextColumn() : -1, blended ? (float) frame.progress() : 0.0F);
        }

        /**
         * @param next     the frame it is blended with, or -1
         * @param progress how much of that one
         */
        private void show(int index, Strip strip, int frame, int next, float progress) {
            int at = index * 4, below = layout.strips().size() * 4 + at;
            if (moving == null) {
                place(strip, frame, at);
                place(strip, Math.max(next, 0), at + 2);
                put(below, progress);
                return;
            }
            boolean blended = next >= 0 && moving.blends(index);
            moving.place(index, frame, blended ? next : -1, place);
            move(strip, at);
            if (blended) {
                moving.place(index, next, frame, place);
                move(strip, at + 2);
            }
            put(below, blended ? progress : 0.0F);
        }

        /** The shift from where a sprite would be if its atlas began where the texture of the moving ones does, as a part of that one's size. */
        private void move(Strip strip, int at) {
            put(at, (float) (place[0] - strip.sprite().x()) / moving.width());
            put(at + 1, (float) (place[1] - strip.sprite().y()) / moving.height());
        }

        /** The shift from a sprite's place to one of its frames, as a part of the atlas's size. */
        private void place(Strip strip, int frame, int at) {
            int i = Arrays.binarySearch(strip.frames(), frame);
            int dx = i < 0 ? 0 : strip.at()[i * 2] - strip.sprite().x(), dy = i < 0 ? 0 : strip.at()[i * 2 + 1] - strip.sprite().y();
            put(at, (float) dx / layout.width());
            put(at + 1, (float) dy / layout.height());
        }

        private void put(int at, float value) {
            if (table.get(at) != value) {
                table.put(at, value);
                changed = true;
            }
        }

        /** Sends the table to the GPU if it changed. Binds both textures again: nothing else keeps their units. */
        @Override
        void flush() {
            for (int i = 0; i < clocks.length; i++) {
                if (clocks[i] != null) {
                    clocks[i].tick();
                    float progress = clocks[i].progress();
                    show(i, layout.strips().get(i), clocks[i].frame(), progress > 0 ? clocks[i].next() : -1, progress);
                }
            }
            if (moving != null) {
                moving.send();
            }
            ShaderUnits.bind(ShaderUnits.mapUnit(), map, 0);
            if (changed) {
                changed = false;
                current = (current + 1) % TABLES;
                ShaderUnits.update(frames[current], ShaderUnits.framesUnit(), layout.strips().size(), 2, table);
            } else {
                ShaderUnits.bind(ShaderUnits.framesUnit(), frames[current], 0);
            }
        }

        @Override
        void release() {
            if (released) {
                return;
            }
            released = true;
            bindEmpty();
            GL11.glDeleteTextures(map);
            GL11.glDeleteTextures(frames);
            MemoryUtil.memFree(table);
            if (moving != null) {
                moving.release();
            }
            if (playing == this) {
                playing = null;
            }
        }
    }

    private static Playing playing;
    private static int emptyMap, emptyFrames, emptyMoving;
    /** Cap the R16UI lookup map at 4 MiB (2M cells) so an odd-sized modded sprite never allocates 32-128 MB. */
    private static final long MAX_MAP_CELLS = 2L << 20;

    /**
     * {@code atlas} now holds {@code layout}'s frames, compressed, or with {@code splitAnimations} what does not move. Render thread.
     *
     * @param spritesByState 1.21.11+: {@link GameSprites#animatedSprites}
     * @param firstLevel     the mip level the atlas's texture begins with: what the shaders see as its size
     * @param mipLevel       the last one of the atlas
     */
    public static void register(TextureAtlas atlas, Layout layout, Map<Object, TextureAtlasSprite> spritesByState, int firstLevel, int mipLevel) {
        int cell = cell(layout), columns = layout.width() / cell, rows = layout.height() / cell;
        ShortBuffer cells = MemoryUtil.memCallocShort(columns * rows);
        Playing now = null;
        int[] textures = new int[TABLES + 1];
        try {
            for (int i = 0; i < layout.strips().size(); i++) {
                Strip strip = layout.strips().get(i);
                for (int y = 0; y < strip.height() / cell; y++) {
                    for (int x = 0; x < strip.width() / cell; x++) {
                        cells.put((strip.sprite().y() / cell + y) * columns + strip.sprite().x() / cell + x, (short) (i + 1));
                    }
                }
            }
            GL11.glGenTextures(textures);
            now = new Playing(atlas, layout, spritesByState, textures[TABLES], Arrays.copyOf(textures, TABLES), firstLevel, mipLevel);
            final Playing created = now;
            ShaderUnits.fill(created.map, ShaderUnits.mapUnit(), () -> {
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 2); // a row of an odd number of cells is not padded
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R16UI, columns, rows, 0, GL30.GL_RED_INTEGER,
                        GL11.GL_UNSIGNED_SHORT, cells);
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            });
            for (int table : created.frames) {
                ShaderUnits.fill(table, ShaderUnits.framesUnit(), () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, layout.strips().size(), 2, 0,
                        GL11.GL_RGBA, GL11.GL_FLOAT, created.table));
            }
        } catch (Throwable t) {
            if (now != null) {
                now.release();
            } else {
                GL11.glDeleteTextures(textures);
            }
            throw t;
        } finally {
            MemoryUtil.memFree(cells);
        }
        AtlasPlayer.start(now); // which frees the one before
        playing = now;
        if (!GlTextures.GPU_ANIMATION) {
            now.flush(); // later versions have just done it
        }
        if (now.moving != null) {
            TesseraLogs.detail(LOGGER, "The shaders play {} animations of {} from a texture of their own, of {}x{} ({} KB).", layout.strips().size(),
                    atlas.location(), now.moving.width(), now.moving.height(), now.moving.bytes() / 1024);
            return;
        }
        TesseraLogs.detail(LOGGER, "The shaders play {} animations of {}: {} frames in {} rows of texels below its sprites.",
                layout.strips().size(), atlas.location(),
                layout.strips().stream().mapToInt(strip -> strip.frames().length + 1).sum(),
                layout.height() - layout.strips().stream().filter(strip -> strip.at().length > 0)
                        .mapToInt(strip -> strip.at()[1]).min().orElse(layout.height()));
    }

    /** Whether the shaders play {@code atlas}'s animations. */
    public static boolean plays(TextureAtlas atlas) {
        return playing != null && playing.atlas == atlas;
    }

    /** Where the shaders take a sprite from now: x and y in the atlas of its frame, and of the next one, and how much of that. */
    public static float[] shown(TextureAtlasSprite sprite) {
        Integer index = playing == null ? null : playing.indices.get(sprite.contents());
        if (index == null) {
            return null;
        }
        int at = index * 4;
        return new float[]{sprite.getX() + playing.table.get(at) * playing.layout.width(),
                sprite.getY() + playing.table.get(at + 1) * playing.layout.height(),
                sprite.getX() + playing.table.get(at + 2) * playing.layout.width(),
                sprite.getY() + playing.table.get(at + 3) * playing.layout.height(),
                playing.table.get(playing.layout.strips().size() * 4 + at)};
    }

    /**
     * {@code splitAnimations}: the frame of a sprite that the shaders show now, the next one, or -1, and how much of that; null without
     * (self-test).
     */
    public static float[] shownFrames(TextureAtlasSprite sprite) {
        Integer index = playing == null || playing.moving == null ? null : playing.indices.get(sprite.contents());
        if (index == null) {
            return null;
        }
        float[] shown = new float[3];
        for (int i = 0; i < 2; i++) {
            shown[i] = playing.moving.heldAt(Math.round(playing.table.get(index * 4 + i * 2) * playing.moving.width()) + sprite.getX(),
                    Math.round(playing.table.get(index * 4 + i * 2 + 1) * playing.moving.height()) + sprite.getY());
        }
        shown[2] = playing.table.get((playing.layout.strips().size() + index) * 4);
        if (shown[2] == 0.0F) {
            shown[1] = -1; // what the table has there was never set, or is of an earlier frame
        }
        return shown;
    }

    /** For F3: the VRAM that the texture of the moving sprites takes. */
    static long movingBytes() {
        return playing == null || playing.moving == null ? 0 : playing.moving.bytes();
    }

    /** The layout being played (self-test). */
    public static Layout playingLayout() {
        return playing == null ? null : playing.layout;
    }

    // ---- GL ----

    static void bindEmpty() {
        if (emptyMap == 0) {
            emptyMap = GL11.glGenTextures();
            emptyFrames = GL11.glGenTextures();
            ShortBuffer nothing = MemoryUtil.memCallocShort(1);
            FloatBuffer nowhere = MemoryUtil.memCallocFloat(8);
            try {
                ShaderUnits.fill(emptyMap, ShaderUnits.mapUnit(), () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R16UI, 1, 1, 0,
                        GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT, nothing));
                ShaderUnits.fill(emptyFrames, ShaderUnits.framesUnit(), () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, 1, 2, 0,
                        GL11.GL_RGBA, GL11.GL_FLOAT, nowhere));
                if (!ShaderUnits.cannotSplit()) {
                    emptyMoving = GL11.glGenTextures();
                    ShaderUnits.fill(emptyMoving, ShaderUnits.movingUnit(), () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0,
                            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L));
                }
            } finally {
                MemoryUtil.memFree(nothing);
                MemoryUtil.memFree(nowhere);
            }
        } else {
            ShaderUnits.bind(ShaderUnits.mapUnit(), emptyMap, 0);
            ShaderUnits.bind(ShaderUnits.framesUnit(), emptyFrames, 0);
            if (emptyMoving != 0) {
                ShaderUnits.bind(ShaderUnits.movingUnit(), emptyMoving, 0);
            }
        }
    }
}

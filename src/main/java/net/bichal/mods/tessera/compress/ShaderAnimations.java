package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.AnimationReader.Frame;
import net.bichal.mods.tessera.compress.AnimationReader.Timeline;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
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
 * <p>Off with Kerria, which draws frames into the atlas itself, and while a shader pack is in use, whose
 * shaders are its own. The setting is read once: the shaders are rewritten when they are compiled.
 */
public final class ShaderAnimations {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/ShaderAnimations");

    private static volatile Boolean enabled;

    /** The atlas a thread is laying out, for {@link #extendedHeight}. */
    private static final ThreadLocal<String> STITCHING = new ThreadLocal<>();

    private ShaderAnimations() {
    }

    /** Whether the setting was on when the game started, and nothing speaks against it. Any thread. */
    public static boolean enabled() {
        Boolean known = enabled;
        if (known == null) {
            boolean on = Config.atStartup(Config.ANIMATIONS_IN_SHADER, "animationsInShader");
            String against = !on ? null : ModCompat.isKerriaLoaded() ? "Kerria draws the animations"
                    : !possibleHere() ? "not possible on this system or in this version of Minecraft" : null;
            if (against != null) {
                LOGGER.info("animationsInShader stays off: {}.", against);
            }
            enabled = known = on && against == null;
        }
        return known;
    }

    /**
     * Whether the shaders can be rewritten at all: not on macOS, whose OpenGL is too old, nor from Minecraft 26.3
     * on, which turns them into another language and back before OpenGL sees them. The driver is asked later.
     */
    public static boolean possibleHere() {
        return !System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("mac")
                && (TesseraCompat.hasClass("com.mojang.blaze3d.opengl.GlStateManager")
                || TesseraCompat.hasClass("com.mojang.blaze3d.platform.GlStateManager"));
    }

    // ---- shaders ----

    private static volatile int mapUnit, framesUnit;
    private static volatile boolean unitsKnown;
    private static boolean shadersRewritten;

    /** A fragment shader about to be compiled; returns the source to compile. Render thread. */
    public static String rewrite(String source) {
        if (!enabled() || !source.contains("sampler2D") || !supported()) {
            return source;
        }
        String patched = AnimationShaders.patch(source, mapUnit, framesUnit);
        if (patched == null) {
            return source;
        }
        shadersRewritten = true;
        return patched;
    }

    /** An atlas was created: asks the driver now, before any is laid out on other threads. Render thread. */
    public static void prepare() {
        if (enabled()) {
            supported();
        }
    }

    /** Whether the driver has what the rewritten shaders need; binds the empty map the first time. */
    private static boolean supported() {
        if (!unitsKnown) {
            unitsKnown = true;
            org.lwjgl.opengl.GLCapabilities caps;
            try {
                caps = GL.getCapabilities();
            } catch (IllegalStateException e) {
                LOGGER.info("animationsInShader stays off: the game does not draw with OpenGL.");
                return false;
            }
            int units = GL11.glGetInteger(GL20.GL_MAX_TEXTURE_IMAGE_UNITS);
            if ((caps.OpenGL42 || caps.GL_ARB_shading_language_420pack) && caps.OpenGL33 && units >= 16) {
                // The last two: the game uses the first twelve at most.
                mapUnit = Math.min(units, 32) - 2;
                framesUnit = mapUnit + 1;
                bindEmpty();
            } else {
                LOGGER.info("animationsInShader stays off: this driver cannot (GL_ARB_shading_language_420pack {}, {} texture units).",
                        caps.GL_ARB_shading_language_420pack, units);
            }
        }
        return framesUnit != 0;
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

    /** The atlas with every frame: its height, and where they are. */
    public record Layout(int width, int height, List<Strip> strips) {
    }

    /** The game starts laying out {@code atlas} on this thread; null when it is done. */
    public static void stitching(String atlas) {
        if (atlas == null) {
            STITCHING.remove();
        } else {
            STITCHING.set(atlas);
        }
    }

    /** The height the atlas being laid out on this thread needs for its frames, or 0 to leave it alone. */
    public static int extendedHeight(Collection<Placed> sprites, int width, int mipLevel, int maxHeight) {
        String atlas = STITCHING.get();
        if (atlas == null || !isBlocks(atlas) || !enabled() || !compressesAnimated() || !AtlasKernel.available()
                || unitsKnown && framesUnit == 0 || shaderPackInUse() || !blocksAreDrawnByShadersOfOurs()) {
            return 0;
        }
        Layout layout = layout(sprites, width, mipLevel);
        if (layout != null && layout.height() > maxHeight) {
            LOGGER.info("animationsInShader is off with these resource packs: the atlas would be {} texels high, over the {} allowed.",
                    layout.height(), maxHeight);
            return 0;
        }
        return layout == null ? 0 : layout.height();
    }

    /** Where the frames of an atlas the game is uploading are; null when it was not laid out for them. */
    public static Layout layoutOf(String atlas, Collection<TextureAtlasSprite> sprites, int width, int height, int mipLevel) {
        if (!isBlocks(atlas) || !enabled() || !compressesAnimated() || !shadersRewritten || !supported() || shaderPackInUse()
                || !blocksAreDrawnByShadersOfOurs()) {
            return null;
        }
        List<Placed> placed = new ArrayList<>(sprites.size());
        for (TextureAtlasSprite sprite : sprites) {
            placed.add(new Placed(sprite.contents(), sprite.getX(), sprite.getY(), TesseraCompat.padding(sprite)));
        }
        Layout layout = layout(placed, width, mipLevel);
        // It may be higher: up to 1.21.10 an atlas never gets smaller than it was before a reload.
        if (layout == null || layout.height() > height || !tellsApart(width, height)) {
            LOGGER.info("The shaders do not play {}: it was not laid out for its frames ({} texels high, {} with them).", atlas, height,
                    layout == null ? "none" : layout.height());
            return null;
        }
        return new Layout(width, height, layout.strips());
    }

    /**
     * The settings only, not whether frames can be written into a compressed atlas here
     * ({@code AtlasPolicy.mayCompressAnimated}): none is. Intel's integrated GPUs, which stall on that, can use this.
     */
    private static boolean compressesAnimated() {
        return Config.get(Config.COMPRESS_ANIMATED_ATLASES) && !Config.get(Config.DISABLE_NATIVE_COMPRESSION);
    }

    private static volatile Boolean rewritesBlockShaders;

    /**
     * Whether the shaders that draw the blocks pass through {@link #rewrite}: the game's do, and Sodium's, which
     * compiled them itself until Minecraft 26.2, where it leaves that to the game. Any thread.
     */
    private static boolean blocksAreDrawnByShadersOfOurs() {
        Boolean known = rewritesBlockShaders;
        if (known == null) {
            String other = ModCompat.isLoaded("nvidium") ? "nvidium" : ModCompat.isLoaded("embeddium") ? "embeddium"
                    : ModCompat.isLoaded("sodium") && !sodiumIsHooked() ? "this version of Sodium" : null;
            if (other != null) {
                LOGGER.info("animationsInShader stays off: {} draws the blocks with shaders Tessera does not reach.", other);
            }
            rewritesBlockShaders = known = other == null;
        }
        return known;
    }

    private static boolean sodiumIsHooked() {
        String shaders = "net.caffeinemc.mods.sodium.client.gl.shader.";
        try {
            Class.forName(shaders + "ShaderWorkarounds", false, ShaderAnimations.class.getClassLoader()).getDeclaredField("tessera$REWRITES");
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            return !TesseraCompat.hasClass(shaders + "GlShader")
                    && TesseraCompat.hasClass("net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer");
        }
    }

    private static boolean isBlocks(String atlas) {
        return atlas.endsWith("textures/atlas/blocks.png");
    }

    /** The same for the same sprites, whatever their order: once while laying out, once while uploading. */
    static Layout layout(Collection<Placed> sprites, int width, int mipLevel) {
        int bottom = 0;
        List<Placed> animated = new ArrayList<>();
        for (Placed sprite : sprites) {
            bottom = Math.max(bottom, sprite.y() + sprite.contents().height() + 2 * sprite.padding());
            if (TesseraCompat.isAnimated(sprite.contents())) {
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
            int[] frames = java.util.Arrays.stream(TesseraCompat.uniqueFrames(contents)).filter(frame -> frame != 0)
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
            strips.add(new Strip(sprite, w, h, Math.max(1, TesseraCompat.imageWidth(contents) / contents.width()), frames, at));
        }
        int height = align(y + rowHeight, unit);
        while (!tellsApart(width, height)) {
            height += unit;
        }
        return new Layout(width, height, List.copyOf(strips));
    }

    /**
     * The shaders tell the atlas by its size and proportions. It gets a size textures do not come in: those of
     * entities or the GUI are square, or a power of two high.
     */
    private static boolean tellsApart(int width, int height) {
        return Integer.bitCount(height) != 1 && height != width;
    }

    private static int align(int value, int unit) {
        return (value + unit - 1) / unit * unit;
    }

    // ---- playing them ----

    private static final int TABLES = 4;

    /** The atlas being played. */
    private static final class Playing {
        final TextureAtlas atlas;
        final Layout layout;
        final Map<SpriteContents, Integer> indices = new IdentityHashMap<>();
        final Map<SpriteContents, Timeline> timelines = new IdentityHashMap<>();
        final Map<Object, TextureAtlasSprite> spritesByState;
        /** Two rows of four floats per animation: the shifts to its frame and to the next one; how much of that one, and the atlas's size. */
        final FloatBuffer table;
        final int map;
        /**
         * Copies of the table on the GPU, written in turn: the one last written may still be in use for the frame
         * before, and writing to it then would wait for that frame to be drawn.
         */
        final int[] frames;
        int current;
        boolean changed = true;

        Playing(TextureAtlas atlas, Layout layout, Map<Object, TextureAtlasSprite> spritesByState, int map, int[] frames) {
            this.atlas = atlas;
            this.layout = layout;
            this.spritesByState = spritesByState;
            this.map = map;
            this.frames = frames;
            int animations = layout.strips().size();
            this.table = MemoryUtil.memCallocFloat(animations * 8);
            for (int i = 0; i < animations; i++) {
                table.put((animations + i) * 4 + 1, layout.width()).put((animations + i) * 4 + 2, layout.height());
            }
        }
    }

    private static Playing playing;
    private static boolean cycling;
    private static int emptyMap, emptyFrames;

    /**
     * {@code atlas} now holds {@code layout}'s frames, compressed. Render thread.
     *
     * @param spritesByState 1.21.11+: {@link TesseraCompat#animatedSprites}
     */
    public static void register(TextureAtlas atlas, Layout layout, Map<Object, TextureAtlasSprite> spritesByState) {
        stop();
        int cell = 0;
        for (Strip strip : layout.strips()) {
            cell = gcd(gcd(gcd(gcd(cell, strip.sprite().x()), strip.sprite().y()), strip.width()), strip.height());
        }
        cell = gcd(gcd(cell, layout.width()), layout.height());
        int columns = layout.width() / cell, rows = layout.height() / cell;
        ShortBuffer cells = MemoryUtil.memCallocShort(columns * rows);
        Playing now;
        try {
            for (int i = 0; i < layout.strips().size(); i++) {
                Strip strip = layout.strips().get(i);
                for (int y = 0; y < strip.height() / cell; y++) {
                    for (int x = 0; x < strip.width() / cell; x++) {
                        cells.put((strip.sprite().y() / cell + y) * columns + strip.sprite().x() / cell + x, (short) (i + 1));
                    }
                }
            }
            int[] frames = new int[TABLES];
            GL11.glGenTextures(frames);
            now = new Playing(atlas, layout, spritesByState, GL11.glGenTextures(), frames);
            fill(now.map, mapUnit, () -> {
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 2); // a row of an odd number of cells is not padded
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R16UI, columns, rows, 0, GL30.GL_RED_INTEGER,
                        GL11.GL_UNSIGNED_SHORT, cells);
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            });
        } finally {
            MemoryUtil.memFree(cells);
        }
        for (int table : now.frames) {
            fill(table, framesUnit, () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, layout.strips().size(), 2, 0,
                    GL11.GL_RGBA, GL11.GL_FLOAT, now.table));
        }
        for (int i = 0; i < layout.strips().size(); i++) {
            SpriteContents contents = layout.strips().get(i).sprite().contents();
            now.indices.put(contents, i);
            Timeline timeline = TesseraCompat.GPU_ANIMATION ? null : AnimationReader.legacyTimeline(contents);
            if (timeline != null) {
                now.timelines.put(contents, timeline);
            }
        }
        playing = now;
        if (TesseraCompat.GPU_ANIMATION) {
            draw(now, true);
        }
        LOGGER.info("The shaders play {} animations of {}: {} frames in {} rows of texels below its sprites.",
                layout.strips().size(), atlas.location(),
                layout.strips().stream().mapToInt(strip -> strip.frames().length + 1).sum(),
                layout.height() - layout.strips().stream().filter(strip -> strip.at().length > 0)
                        .mapToInt(strip -> strip.at()[1]).min().orElse(layout.height()));
    }

    /** {@code atlas} is about to be uploaded again. */
    public static void unregister(TextureAtlas atlas) {
        if (playing != null && playing.atlas == atlas) {
            stop();
        }
    }

    private static void stop() {
        if (playing != null) {
            bindEmpty();
            GL11.glDeleteTextures(playing.map);
            GL11.glDeleteTextures(playing.frames);
            MemoryUtil.memFree(playing.table);
            playing = null;
        }
    }

    /** Whether the shaders play {@code atlas}'s animations. */
    public static boolean plays(TextureAtlas atlas) {
        return playing != null && playing.atlas == atlas;
    }

    /** Whether they play this sprite: its images are then not needed any more. */
    static boolean plays(SpriteContents contents) {
        return playing != null && playing.indices.containsKey(contents);
    }

    /** Up to 1.21.10: the game goes through {@code atlas}'s animations, each arriving at {@link #show} or {@link #showBlend}. */
    static void beginCycle(TextureAtlas atlas) {
        cycling = plays(atlas);
    }

    static void endCycle() {
        if (cycling) {
            cycling = false;
            flush(playing);
        }
    }

    /** A frame on its own, at a column and row of the sprite's image; false when the shaders do not play it. */
    static boolean show(SpriteContents contents, int column, int row, boolean own) {
        if (!cycling) {
            return false;
        }
        if (own) { // else a blend some mod made, of no use here
            set(playing, contents, AnimationFrames.still(column, row));
        }
        return true;
    }

    static boolean showBlend(SpriteContents contents, int index, int subFrame) {
        if (!cycling) {
            return false;
        }
        Timeline timeline = playing.timelines.get(contents);
        if (timeline != null && index < timeline.indices().length && AnimationFrames.drawsBlend(timeline, index, subFrame)) {
            set(playing, contents, AnimationFrames.blendAt(timeline, index, subFrame, Integer.MAX_VALUE));
        }
        return true;
    }

    /** From 1.21.11 on: what {@code TextureAtlas.uploadAnimationFrames} would draw. */
    static boolean drawFrames(TextureAtlas atlas) {
        if (!plays(atlas)) {
            return false;
        }
        draw(playing, false);
        flush(playing);
        return true;
    }

    private static void draw(Playing now, boolean all) {
        now.spritesByState.forEach((animation, sprite) -> {
            if (all || AnimationReader.needsToDraw(animation)) {
                set(now, sprite.contents(), AnimationReader.read(animation, Integer.MAX_VALUE));
            }
        });
        if (all) {
            flush(now);
        }
    }

    private static void set(Playing now, SpriteContents contents, Frame frame) {
        Integer index = now.indices.get(contents);
        if (index == null) {
            return;
        }
        Strip strip = now.layout.strips().get(index);
        boolean blended = frame.interpolated() && frame.progress() > 0.0;
        int at = index * 4, below = now.layout.strips().size() * 4 + at;
        place(now, strip, frame.row() * strip.columns() + frame.column(), at);
        place(now, strip, blended ? frame.nextRow() * strip.columns() + frame.nextColumn() : 0, at + 2);
        put(now, below, blended ? (float) frame.progress() : 0.0F);
    }

    /** The shift from a sprite's place to one of its frames, as a part of the atlas's size. */
    private static void place(Playing now, Strip strip, int frame, int at) {
        int i = java.util.Arrays.binarySearch(strip.frames(), frame);
        int dx = i < 0 ? 0 : strip.at()[i * 2] - strip.sprite().x(), dy = i < 0 ? 0 : strip.at()[i * 2 + 1] - strip.sprite().y();
        put(now, at, (float) dx / now.layout.width());
        put(now, at + 1, (float) dy / now.layout.height());
    }

    private static void put(Playing now, int at, float value) {
        if (now.table.get(at) != value) {
            now.table.put(at, value);
            now.changed = true;
        }
    }

    /** Sends the table to the GPU if it changed. Binds both textures again: nothing else keeps their units. */
    private static void flush(Playing now) {
        bind(mapUnit, now.map, null);
        if (now.changed) {
            now.current = (now.current + 1) % TABLES;
        }
        bind(framesUnit, now.frames[now.current], !now.changed ? null : () -> {
            TesseraCompat.resetUnpackState();
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, now.layout.strips().size(), 2, GL11.GL_RGBA, GL11.GL_FLOAT, now.table);
        });
        now.changed = false;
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

    /** The layout being played (self-test). */
    public static Layout playingLayout() {
        return playing == null ? null : playing.layout;
    }

    // ---- a shader pack turned on or off ----

    private static boolean packWasInUse;
    private static int ticks;

    /** Once per client tick: with a shader pack turned on or off, the atlas has to be laid out again. */
    public static void tick() {
        if (!enabled() || ++ticks % 20 != 0) {
            return;
        }
        boolean inUse = shaderPackInUse();
        if (inUse != packWasInUse) {
            packWasInUse = inUse;
            if (inUse == (playing != null)) {
                LOGGER.info("A shader pack was turned {}; reloading resources so that the {} the animations.",
                        inUse ? "on" : "off", inUse ? "game draws" : "shaders play");
                net.minecraft.client.Minecraft.getInstance().reloadResourcePacks();
            }
        }
    }

    private static java.lang.reflect.Method loadedPack, packQuery;
    private static Object packApi;
    private static boolean packApiKnown;

    /**
     * Iris (Oculus has the same classes). Its API only answers in a world, so the pack it has loaded, which it does
     * before the first atlas is laid out, comes first: else the game would load its resources twice. Any thread.
     */
    public static synchronized boolean shaderPackInUse() {
        if (!packApiKnown) {
            packApiKnown = true;
            try {
                loadedPack = Class.forName("net.irisshaders.iris.Iris").getMethod("getCurrentPack");
            } catch (ReflectiveOperationException | LinkageError e) {
                try {
                    Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                    packApi = api.getMethod("getInstance").invoke(null);
                    packQuery = api.getMethod("isShaderPackInUse");
                } catch (ReflectiveOperationException | LinkageError none) {
                    return false; // not installed
                }
            }
        }
        try {
            return loadedPack != null ? ((java.util.Optional<?>) loadedPack.invoke(null)).isPresent()
                    : packQuery != null && (boolean) packQuery.invoke(packApi);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    // ---- GL ----

    private static void bindEmpty() {
        if (emptyMap == 0) {
            emptyMap = GL11.glGenTextures();
            emptyFrames = GL11.glGenTextures();
            ShortBuffer nothing = MemoryUtil.memCallocShort(1);
            FloatBuffer nowhere = MemoryUtil.memCallocFloat(8);
            try {
                fill(emptyMap, mapUnit, () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R16UI, 1, 1, 0,
                        GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_SHORT, nothing));
                fill(emptyFrames, framesUnit, () -> GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, 1, 2, 0,
                        GL11.GL_RGBA, GL11.GL_FLOAT, nowhere));
            } finally {
                MemoryUtil.memFree(nothing);
                MemoryUtil.memFree(nowhere);
            }
        } else {
            bind(mapUnit, emptyMap, null);
            bind(framesUnit, emptyFrames, null);
        }
    }

    private static void fill(int texture, int unit, Runnable upload) {
        bind(unit, texture, () -> {
            TesseraCompat.resetUnpackState();
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
            upload.run();
        });
    }

    /** Binds a texture to one of our units, does something with it there, and makes the game's unit the active one again. */
    private static void bind(int unit, int texture, Runnable then) {
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL33.glBindSampler(unit, 0);
        if (then != null) {
            then.run();
        }
        GL13.glActiveTexture(active);
    }

    private static int gcd(int a, int b) {
        return b == 0 ? a : gcd(b, a % b);
    }
}

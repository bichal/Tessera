package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.AnimationReader.Frame;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.GpuFrames.Place;
import net.bichal.mods.tessera.compress.gpu.GlState;
import net.bichal.mods.tessera.compress.gpu.GpuBlocks;
import net.bichal.mods.tessera.compress.gpu.GpuEncodeJob;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.compress.gpu.GpuProgram;
import net.bichal.mods.tessera.compress.gpu.GpuQuads;
import net.bichal.mods.tessera.config.Config;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code everythingOnGpu}: the animations of a compressed atlas, kept going by the GPU. Every frame, and every step
 * of those that are blended with the next one, is encoded there once, into a buffer that stays there; showing one is
 * a copy from that buffer into the atlas. When the steps would take more than {@code animationMemoryMb} (a
 * high-resolution pack's), each is made and encoded in the tick that shows it instead, all of a tick's in one draw
 * call. The mip levels where a sprite is smaller than a block, and shares it with its neighbours, are drawn into a
 * small uncompressed copy of those levels, and the blocks they touch encoded again, a few times per second.
 *
 * <p>The CPU sends which frames to show and how much of each: a few hundred bytes per tick. Render thread.
 */
final class GpuAnimations extends AtlasPlayer {

    /** Pixels in a row of the targets that runs of blocks are drawn to. */
    private static final int ACROSS = 1024;
    /** Rows of that target encoded in one go. */
    private static final int BAND = 64;
    /** Copies of the buffer the blends of a tick go through. */
    private static final int COPIES = 3;
    /** Ticks between two updates of the smallest mip levels, only seen from afar. */
    private static final int DEEP_TICKS = 4;

    private static final List<GpuAnimations> ALL = new ArrayList<>();

    private final int glId, width, height, alignedLevel, maxLevel;
    private final Target target;
    private final boolean exact;
    private final int effort;
    private final List<Place> places;
    private final Map<SpriteContents, Integer> indices = new IdentityHashMap<>();

    // ---- until it starts ----
    private GpuFrames frames;
    private final GpuQuads quads = new GpuQuads();
    /** For each of them, the first and the last row its run is in; they are in order. */
    private final List<int[]> quadRows = new ArrayList<>();
    private int step, stillRow, stillTotal, stillTarget, firstQuad;

    // ---- on the GPU ----
    /** The blocks of every frame, and where each one's are: by sprite and {@link AnimationFrames#key}, at each level. */
    private int stills;
    private final List<Map<Long, int[]>> stillAt = new ArrayList<>();
    /** Whether the steps of the blends are there too. */
    private boolean stepsStored;
    /** The frames that are blended, and every sprite's at the smallest levels. */
    private GpuFrames blends, deepFrames;
    /** The same sprites as {@link #places}, where those textures have them. */
    private Place[] blendPlaces, deepPlaces;
    private int blendTarget, blendRows, blendCopy;
    private final int[] blendBuffers = new int[COPIES];
    private int deep, deepTarget, deepCopy;
    private final int[] deepBuffers = new int[COPIES];
    private long bytes;

    // ---- what is shown ----
    private final Frame[] next, shown;
    private final int[] deepNext, deepShown;
    private int ticks;
    private boolean released;

    /**
     * @param alignedLevel the deepest mip level at which every animated sprite is made of whole blocks
     * @param frames       the images of the atlas's animated sprites, not sent yet; this now owns them
     */
    GpuAnimations(TextureAtlas atlas, int glId, int width, int height, Target target, boolean exact, int quality,
                  int alignedLevel, int maxLevel, GpuFrames frames, Map<Object, TextureAtlasSprite> spritesByState) {
        super(atlas, frames.places.stream().map(Place::contents).toList(), spritesByState);
        this.glId = glId;
        this.width = width;
        this.height = height;
        this.target = target;
        this.exact = exact;
        this.effort = GpuBlocks.effort(target, quality);
        this.alignedLevel = alignedLevel;
        this.maxLevel = maxLevel;
        this.frames = frames;
        this.places = frames.places;
        for (int i = 0; i < places.size(); i++) {
            indices.put(places.get(i).contents(), i);
        }
        next = new Frame[places.size()];
        shown = new Frame[places.size()];
        deepNext = new int[places.size()];
        deepShown = new int[places.size()];
        Arrays.fill(deepNext, -1);
        Arrays.fill(deepShown, -1);
    }

    /** Has its shaders compiling. Before the frames are given a texture: this may fail. */
    static void compile(Target target) {
        GpuBlocks.frames(target);
        GpuBlocks.copy();
    }

    /** VRAM all of them take. */
    static long totalBytes() {
        return ALL.stream().mapToLong(player -> player.bytes).sum();
    }

    // ---- getting ready ----

    /** Does some of what has to be done before it can start; true once there is nothing left. */
    boolean prepare(int budget) {
        switch (step) {
            case 0 -> {
                if (frames.send(budget * 16)) {
                    layOutStills();
                    step++;
                }
            }
            case 1 -> {
                if (GpuBlocks.frames(target).ready() && GpuBlocks.copy().ready() && encodeStills(budget)) {
                    step++;
                }
            }
            case 2 -> {
                keepWhatIsNeeded();
                step++;
            }
            default -> {
                return true;
            }
        }
        return false;
    }

    /** Runs of blocks one after the other in rows of {@link #ACROSS}; one longer than a row has whole rows. */
    private static final class Rows {
        int x, y;

        /** Room for that many blocks; returns where, counted in blocks from the start. */
        int take(int blocks) {
            if (blocks > ACROSS || x + blocks > ACROSS) {
                end();
            }
            int at = y * ACROSS + x;
            if (blocks > ACROSS) {
                y += (blocks + ACROSS - 1) / ACROSS;
            } else {
                x += blocks;
            }
            return at;
        }

        int end() {
            if (x > 0) {
                x = 0;
                y++;
            }
            return y;
        }
    }

    /** One frame, or two blended, at one mip level: a run of blocks starting at {@code at}. */
    private void addRun(Place place, int at, int frame, int second, float share, int level, GpuFrames from) {
        int across = (place.width() >> level) / 4, blocks = across * ((place.height() >> level) / 4);
        SpriteContents contents = place.contents();
        quads.add(at % ACROSS, at / ACROSS, Math.min(blocks, ACROSS), (blocks + ACROSS - 1) / ACROSS,
                place.x(frame, level), place.y(frame, level), place.x(second, level), place.y(second, level), share,
                place.padding() >> level, Math.max(1, contents.width() >> level), Math.max(1, contents.height() >> level),
                across, level - from.firstLevel);
    }

    private static int blocks(Place place, int level) {
        return (place.width() >> level) / 4 * ((place.height() >> level) / 4);
    }

    /** Every step of a sprite's blends, by key. */
    private static Map<Long, Frame> steps(Place place) {
        Map<Long, Frame> steps = new LinkedHashMap<>();
        AnimationReader.Timeline timeline = place.timeline();
        if (timeline != null && timeline.interpolated()) {
            for (int index = 0; index < timeline.indices().length; index++) {
                for (int subFrame = 0; subFrame < timeline.times()[index]; subFrame++) {
                    if (AnimationFrames.drawsBlend(timeline, index, subFrame)) {
                        Frame frame = AnimationFrames.blendAt(timeline, index, subFrame, Integer.MAX_VALUE);
                        steps.put(AnimationFrames.key(frame), frame);
                    }
                }
            }
        }
        return steps;
    }

    private void layOutStills() {
        List<Map<Long, Frame>> steps = places.stream().map(GpuAnimations::steps).toList();
        long stepBlocks = 0;
        boolean known = true;
        for (int i = 0; i < places.size(); i++) {
            known &= places.get(i).timeline() != null;
            for (int level = 0; level <= alignedLevel; level++) {
                stepBlocks += (long) steps.get(i).size() * blocks(places.get(i), level);
            }
        }
        stepsStored = known && stepBlocks * target.bytesPerBlock() <= (long) Config.get(Config.ANIMATION_MEMORY_MB) << 20;
        Rows rows = new Rows();
        for (int i = 0; i < places.size(); i++) {
            Place place = places.get(i);
            Map<Long, int[]> runs = new HashMap<>();
            stillAt.add(runs);
            for (int frame : place.frames()) {
                runs.put(AnimationFrames.key(AnimationFrames.still(frame % place.columns(), frame / place.columns())),
                        layOut(rows, place, frame, frame, -1.0F));
            }
            if (stepsStored) {
                steps.get(i).forEach((key, frame) -> runs.put(key, layOut(rows, place, frame.row() * place.columns() + frame.column(),
                        frame.nextRow() * place.columns() + frame.nextColumn(), (float) frame.progress())));
            }
        }
        stillTotal = rows.end();
        long size = (long) stillTotal * ACROSS * target.bytesPerBlock();
        stills = GpuEncodeJob.buffer(size, GL15.GL_STATIC_COPY);
        bytes += size;
        quads.upload();
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        stillTarget = GpuBlocks.blockTexture(target, ACROSS, BAND);
    }

    /** Room for one frame at every level made of whole blocks. */
    private int[] layOut(Rows rows, Place place, int first, int second, float share) {
        int[] at = new int[alignedLevel + 1];
        for (int level = 0; level <= alignedLevel; level++) {
            int blocks = blocks(place, level);
            at[level] = rows.take(blocks);
            addRun(place, at[level], first, second, share, level, frames);
            quadRows.add(new int[]{at[level] / ACROSS, (at[level] + blocks - 1) / ACROSS});
        }
        return at;
    }

    private boolean encodeStills(int budget) {
        while (budget > 0 && stillRow < stillTotal) {
            int rows = Math.min(Math.min(BAND, stillTotal - stillRow), Math.max(1, budget / ACROSS));
            while (firstQuad < quadRows.size() && quadRows.get(firstQuad)[1] < stillRow) {
                firstQuad++;
            }
            int end = firstQuad;
            while (end < quadRows.size() && quadRows.get(end)[0] < stillRow + rows) {
                end++;
            }
            drawRuns(stillTarget, frames.texture, frames.levels(), firstQuad, end - firstQuad, stillRow, rows, effort);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, stills);
            GL11.glReadPixels(0, 0, ACROSS, rows, GpuBlocks.pixelFormat(target), GL11.GL_UNSIGNED_INT,
                    (long) stillRow * ACROSS * target.bytesPerBlock());
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            stillRow += rows;
            budget -= rows * ACROSS;
        }
        return stillRow == stillTotal;
    }

    /** Encodes the runs in {@link #quads}, in some rows of all they take. */
    private void drawRuns(int to, int from, int levels, int first, int number, int firstRow, int rows, int effort) {
        GpuProgram program = GpuBlocks.frames(target);
        program.use();
        program.set("uHidden", exact ? GpuBlocks.HIDDEN_EXACT : GpuBlocks.HIDDEN_BLED);
        program.set("uEffort", effort);
        GpuBlocks.drawTo(to, 0, ACROSS, rows);
        quads.draw(program, from, levels, AnimationFrames.BLEND.ordinal(), first, number, firstRow, ACROSS, rows);
    }

    /** With every frame encoded, only those that are blended, and the smallest levels, are needed as they were. */
    private void keepWhatIsNeeded() {
        Rows rows = new Rows();
        for (Place place : places) {
            for (int level = 0; level <= alignedLevel && place.blended(); level++) {
                rows.take(blocks(place, level));
            }
        }
        blendRows = rows.end();
        blends = stepsStored ? null : frames.part(Place::blended, 0, alignedLevel);
        deepFrames = frames.part(place -> true, alignedLevel + 1, maxLevel);
        frames.release();
        frames = null;
        GpuBlocks.detach();
        GL11.glDeleteTextures(stillTarget);
        stillTarget = 0;
        blendPlaces = inOrder(blends);
        deepPlaces = inOrder(deepFrames);
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        if (blends != null) {
            blendTarget = GpuBlocks.blockTexture(target, ACROSS, blendRows);
            long size = (long) blendRows * ACROSS * target.bytesPerBlock();
            for (int i = 0; i < COPIES; i++) {
                blendBuffers[i] = GpuEncodeJob.buffer(size, GL15.GL_STREAM_COPY);
            }
            bytes += blends.bytes() + size * (COPIES + 1);
        }
        if (deepFrames != null) {
            int first = alignedLevel + 1, w = Math.max(1, width >> first), h = Math.max(1, height >> first);
            deep = GpuBlocks.rgbaTexture(w, h, maxLevel - alignedLevel);
            Rows most = new Rows();
            for (Place place : places) {
                for (int level = first; level <= maxLevel; level++) {
                    int[] area = deepArea(place, level);
                    if (area != null) {
                        most.take((area[2] + 3) / 4 * ((area[3] + 3) / 4));
                    }
                }
            }
            int high = Math.max(1, most.end());
            deepTarget = GpuBlocks.blockTexture(target, ACROSS, high);
            long size = (long) high * ACROSS * target.bytesPerBlock();
            for (int i = 0; i < COPIES; i++) {
                deepBuffers[i] = GpuEncodeJob.buffer(size, GL15.GL_STREAM_COPY);
            }
            bytes += deepFrames.bytes() + 4L * w * h * 4 / 3 + size * (COPIES + 1);
        }
    }

    private Place[] inOrder(GpuFrames part) {
        Place[] order = new Place[places.size()];
        if (part != null) {
            for (Place place : part.places) {
                order[indices.get(place.contents())] = place;
            }
        }
        return order;
    }

    /** The atlas is about to become a compressed texture: takes the smallest levels while they can still be read. */
    void beforeCompressed() {
        for (int level = alignedLevel + 1; level <= maxLevel && deep != 0; level++) {
            GpuBlocks.drawTo(glId, level, 1, 1); // to read from it
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, deep);
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, level - alignedLevel - 1, 0, 0, 0, 0,
                    Math.max(1, width >> level), Math.max(1, height >> level));
        }
        GpuBlocks.detach();
        ALL.add(this);
    }

    // ---- while the game runs ----

    @Override
    boolean has(SpriteContents contents) {
        return indices.containsKey(contents);
    }

    @Override
    void set(SpriteContents contents, Frame frame) {
        Integer index = indices.get(contents);
        if (index != null) {
            next[index] = frame;
        }
    }

    @Override
    void flush() {
        if (released) {
            return; // it failed, and the textures are about to be loaded again
        }
        try {
            showNext();
        } catch (Throwable e) {
            GpuPipeline.disable("showing the frames of " + atlas.location() + " failed: " + e.getMessage());
            release();
            net.minecraft.client.Minecraft.getInstance().reloadResourcePacks();
        }
    }

    private void showNext() {
        Rows rows = new Rows();
        List<Run> stored = new ArrayList<>(), blended = new ArrayList<>();
        for (int i = 0; i < next.length; i++) {
            Frame frame = next[i];
            if (frame == null) {
                continue;
            }
            next[i] = null;
            if (frame.equals(shown[i])) {
                continue;
            }
            shown[i] = frame;
            Place place = places.get(i);
            int first = frame.row() * place.columns() + frame.column(), second = frame.nextRow() * place.columns() + frame.nextColumn();
            boolean still = !frame.interpolated() || frame.progress() <= 0.0 || first == second;
            int[] at = stillAt.get(i).get(AnimationFrames.key(still ? AnimationFrames.still(frame.column(), frame.row()) : frame));
            if (still && at != null) {
                deepNext[i] = first; // the smallest levels show frames as they are, not the blends between
            }
            for (int level = 0; level <= alignedLevel; level++) {
                if (at != null) {
                    stored.add(new Run(place, level, at[level]));
                } else if (!still && blendPlaces[i] != null) {
                    if (blended.isEmpty()) {
                        quads.clear();
                    }
                    int run = rows.take(blocks(place, level));
                    addRun(blendPlaces[i], run, first, second, (float) frame.progress(), level, blends);
                    blended.add(new Run(place, level, run));
                }
            }
        }
        if (!stored.isEmpty()) {
            // Copies within the GPU, by the game's own way of binding a texture: nothing else is touched.
            GlTextures.bindTexture(glId);
            GlTextures.resetUnpackState();
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, stills);
            stored.forEach(this::write);
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        }
        boolean deepDue = deep != 0 && ++ticks % DEEP_TICKS == 0 && !Arrays.equals(deepNext, deepShown);
        if (blended.isEmpty() && !deepDue || !GlState.canDraw()) {
            return;
        }
        int used = rows.end();
        try (GlState state = new GlState()) {
            if (!blended.isEmpty()) {
                quads.upload();
                // More than a high-resolution pack has: the quick way, which is still BC7 with its two usual modes.
                drawRuns(blendTarget, blends.texture, blends.levels(), 0, quads.count(), 0, used, used * ACROSS > 8192 ? 0 : Math.min(effort, 0x33));
                blendCopy = (blendCopy + 1) % COPIES;
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, blendBuffers[blendCopy]);
                GL11.glReadPixels(0, 0, ACROSS, used, GpuBlocks.pixelFormat(target), GL11.GL_UNSIGNED_INT, 0L);
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, glId);
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, blendBuffers[blendCopy]);
                blended.forEach(this::write);
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            }
            if (deepDue) {
                drawDeep();
            }
        }
    }

    /** The blocks of a frame of a sprite at a level: from one of the buffers, counted in blocks. */
    private record Run(Place place, int level, int at) {
    }

    /** From the bound buffer to the sprite's region of the bound atlas. */
    private void write(Run run) {
        Place place = run.place();
        int level = run.level(), w = place.width() >> level, h = place.height() >> level;
        GL13.glCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, level, place.sprite().getX() >> level, place.sprite().getY() >> level,
                w, h, target.glFormat(), (int) target.levelBytes(w, h), (long) run.at() * target.bytesPerBlock());
    }

    /**
     * Draws the sprites that changed into the uncompressed copy of the smallest levels, and encodes the blocks they
     * touch, with whatever else is in them.
     */
    private void drawDeep() {
        for (int level = alignedLevel + 1; level <= maxLevel; level++) {
            quads.clear();
            for (int i = 0; i < places.size(); i++) {
                Place place = places.get(i);
                int across = place.width() >> level, down = place.height() >> level;
                if (deepNext[i] != deepShown[i] && across > 0 && down > 0) {
                    quads.add(place.sprite().getX() >> level, place.sprite().getY() >> level, across, down,
                            deepPlaces[i].x(deepNext[i], level), deepPlaces[i].y(deepNext[i], level), 0, 0, -1.0F,
                            place.padding() >> level, Math.max(1, place.contents().width() >> level),
                            Math.max(1, place.contents().height() >> level), 0, level - deepFrames.firstLevel);
                }
            }
            if (quads.count() > 0) {
                int w = Math.max(1, width >> level), h = Math.max(1, height >> level);
                quads.upload();
                GpuBlocks.drawTo(deep, level - alignedLevel - 1, w, h);
                quads.draw(GpuBlocks.copy(), deepFrames.texture, deepFrames.levels(), 0, 0, quads.count(), 0, w, h);
            }
        }
        Rows rows = new Rows();
        quads.clear();
        List<int[]> runs = new ArrayList<>();
        for (int i = 0; i < places.size(); i++) {
            for (int level = alignedLevel + 1; level <= maxLevel && deepNext[i] != deepShown[i]; level++) {
                int[] area = deepArea(places.get(i), level);
                if (area != null) {
                    int across = (area[2] + 3) / 4, blocks = across * ((area[3] + 3) / 4), at = rows.take(blocks);
                    quads.add(at % ACROSS, at / ACROSS, Math.min(blocks, ACROSS), (blocks + ACROSS - 1) / ACROSS, area[0], area[1],
                            0, 0, -1.0F, 0, area[2], area[3], across, level - alignedLevel - 1);
                    runs.add(new int[]{level, area[0], area[1], area[2], area[3], at});
                }
            }
        }
        System.arraycopy(deepNext, 0, deepShown, 0, deepNext.length);
        if (runs.isEmpty()) {
            return;
        }
        int used = rows.end();
        quads.upload();
        drawRuns(deepTarget, deep, maxLevel - alignedLevel, 0, quads.count(), 0, used, Math.min(effort, 0x01));
        deepCopy = (deepCopy + 1) % COPIES;
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, deepBuffers[deepCopy]);
        GL11.glReadPixels(0, 0, ACROSS, used, GpuBlocks.pixelFormat(target), GL11.GL_UNSIGNED_INT, 0L);
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, glId);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, deepBuffers[deepCopy]);
        for (int[] run : runs) {
            GL13.glCompressedTexSubImage2D(GL11.GL_TEXTURE_2D, run[0], run[1], run[2], run[3], run[4], target.glFormat(),
                    (int) target.levelBytes(run[3], run[4]), (long) run[5] * target.bytesPerBlock());
        }
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
    }

    /** The whole blocks a sprite is in at one of the smallest levels: x, y, width and height; null where it is gone. */
    private int[] deepArea(Place place, int level) {
        int x = place.sprite().getX() >> level, y = place.sprite().getY() >> level;
        int across = place.width() >> level, down = place.height() >> level;
        if (across < 1 || down < 1) {
            return null;
        }
        int left = x & ~3, top = y & ~3;
        int right = Math.min(Math.max(1, width >> level), x + across + 3 & ~3), bottom = Math.min(Math.max(1, height >> level), y + down + 3 & ~3);
        return new int[]{left, top, right - left, bottom - top};
    }

    @Override
    void release() {
        if (released) {
            return; // OpenGL may have given its names to others since
        }
        released = true;
        ALL.remove(this);
        try (GlState state = new GlState()) {
            GpuBlocks.detach();
            for (GpuFrames part : new GpuFrames[]{frames, blends, deepFrames}) {
                if (part != null) {
                    part.release();
                }
            }
            frames = blends = deepFrames = null;
            quads.close();
            GL11.glDeleteTextures(new int[]{stillTarget, blendTarget, deep, deepTarget});
            GL15.glDeleteBuffers(stills);
            GL15.glDeleteBuffers(deepBuffers);
            GL15.glDeleteBuffers(blendBuffers);
        }
    }
}

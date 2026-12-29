package net.bichal.mods.tessera.compress;

import net.bichal.mods.celeris.client.gl.GlProgram;
import net.bichal.mods.tessera.atlas.AtlasFormats.Alpha;
import net.bichal.mods.tessera.atlas.CompressedAtlas;
import net.bichal.mods.tessera.atlas.CompressedLevel;
import net.bichal.mods.tessera.atlas.Encoding;
import net.bichal.mods.tessera.atlas.Fingerprint;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.GpuFrames.Place;
import net.bichal.mods.tessera.compress.gpu.GpuBlocks;
import net.bichal.mods.tessera.compress.gpu.GpuEncodeJob;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.compress.gpu.GpuQuads;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code everythingOnGpu}: one atlas, from the texture the game has just uploaded to a compressed one in its place.
 * What its alpha holds, which decides the format, is asked of the GPU too. Until all of it is ready, animations
 * included, the game goes on with the texture it made. Render thread.
 */
public final class GpuAtlasTask implements GpuPipeline.Task {

    /** What the rest of Tessera has to say about the atlas, and what it does with it. */
    public interface Host {

        /** False once the game has uploaded the atlas again, or is about to: nothing may be read or written then. */
        boolean current();

        /** The format and the rest, now that the alpha is known; null to leave the atlas as it is. */
        Plan plan(Alpha alpha);

        /** Puts the compressed levels in place, still in their buffer, and starts the animations if there are any. */
        void compressed(CompressedAtlas atlas, Plan plan, GpuAnimations animations);

        /** The GPU cannot: do it in the usual way. */
        void onCpu(String why);
    }

    /**
     * @param fallback     the format for when {@code target} turns out too poor, or null
     * @param alignedLevel the deepest mip level at which every animated sprite is made of whole blocks
     * @param animations   the atlas's animation states and their sprites, or null when it has none of its own to run
     */
    public record Plan(Target target, Target fallback, int alignedLevel, Map<Object, TextureAtlasSprite> animations) {
    }

    /**
     * What the disk cache says about the atlas, where its texels could be looked at before.
     *
     * @param plan   made from what its alpha was found to hold, so the GPU is not asked
     * @param stored its blocks from an earlier start: only the animations are left to do; or null to encode it, and
     *               keep it under {@code fingerprint}
     */
    public record Known(Fingerprint fingerprint, Plan plan, CompressedAtlas stored) {
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/GpuPipeline");
    /** Rows of texels asked about at once. */
    private static final int PROBE_ROWS = 256;

    private final TextureAtlas atlas;
    private final String name;
    private final int glId, width, height, mipLevel;
    private final Collection<TextureAtlasSprite> sprites;
    private final ShaderAnimations.Layout layout;
    private final boolean exact;
    private final Host host;
    private final Known known;
    private final long started = System.nanoTime();

    private int step;
    private boolean cleared;
    private GpuFrames frames;
    private AtlasPlayer paused;
    private int[] queries;
    private Plan plan;
    private Target target;
    private GpuEncodeJob job;
    private Encoding encoding;
    private GpuAnimations animations;
    private CompressedAtlas result;
    private int buffer;

    /**
     * @param layout where the shaders expect the frames of its animations, or null when they do not play them
     * @param exact  whether texels that are 0 must stay exactly 0
     * @param known  null without the native bridge, which looks at the texels
     */
    public GpuAtlasTask(TextureAtlas atlas, int glId, int width, int height, int mipLevel,
                        Collection<TextureAtlasSprite> sprites, ShaderAnimations.Layout layout, boolean exact, Host host,
                        Known known) {
        this.atlas = atlas;
        this.name = atlas.location().toString();
        this.glId = glId;
        this.width = width;
        this.height = height;
        this.mipLevel = mipLevel;
        this.sprites = sprites;
        this.layout = layout;
        this.exact = exact;
        this.host = host;
        this.known = known;
    }

    /** What the game has just uploaded is what stays in the atlas: its animations stand still until it is encoded. */
    GpuAtlasTask still() {
        paused = AtlasPlayer.pause(atlas);
        return this;
    }

    @Override
    public boolean advance(int budget) {
        if (!host.current()) {
            step = -1;
            return true;
        }
        switch (step) {
            case 0 -> { // the frames the shaders will look for
                if (known != null && known.stored() != null) {
                    plan = known.plan();
                    target = known.stored().target();
                    animate();
                    step = 6;
                } else if (!cleared) {
                    AtlasGaps.clear(glId, sprites, width, height, mipLevel);
                    cleared = true;
                } else if (layout == null) {
                    step = 2;
                } else {
                    frames = GpuFrames.of(sprites, mipLevel, contents -> null);
                    if (frames == null) {
                        throw new GpuPipeline.Unsuitable("Atlas " + name + ": its animations are too large for the GPU to encode");
                    }
                    GpuBlocks.copy();
                    step++;
                }
            }
            case 1 -> {
                if (frames.send(budget * 16) && GpuBlocks.copy().ready()) {
                    paused = AtlasPlayer.pause(atlas); // each sprite's own place has to keep its first frame
                    drawFrames();
                    frames.release();
                    frames = null;
                    step++;
                }
            }
            case 2 -> {
                if (known != null) {
                    plan = known.plan();
                    begin(plan.target());
                    step = 4;
                } else if (GpuBlocks.probe().ready()) {
                    probe();
                    step++;
                }
            }
            case 3 -> {
                Alpha alpha = answer();
                if (alpha != null) {
                    plan = host.plan(alpha);
                    if (plan == null) {
                        step = -1;
                        return true;
                    }
                    begin(plan.target());
                    step++;
                }
            }
            case 4 -> {
                job.draw(budget);
                if (job.drawn()) {
                    step++;
                }
            }
            case 5 -> {
                boolean ready = animations == null || animations.prepare(budget);
                GpuEncodeJob.Verdict verdict = job.verdict();
                if (verdict == GpuEncodeJob.Verdict.BROKEN) {
                    throw new IllegalStateException("this GPU does not encode " + target + " right (" + name + ": " + job.detail() + ")");
                }
                if (verdict == GpuEncodeJob.Verdict.POOR) {
                    GpuPipeline.countRefused();
                    if (plan.fallback() == null || target == plan.fallback()) {
                        TesseraLogs.detail(LOGGER, "Atlas {}: {} is too far from the original ({}); kept as RGBA8888.", name, target, job.detail());
                        step = -1;
                        return true;
                    }
                    TesseraLogs.detail(LOGGER, "Atlas {}: {} is too far from the original ({}); {} instead.", name, target, job.detail(), plan.fallback());
                    job.release();
                    if (animations != null) {
                        animations.release(); // its frames are in the other format
                        animations = null;
                    }
                    begin(plan.fallback());
                    step = 4;
                } else if (verdict == GpuEncodeJob.Verdict.GOOD && ready) {
                    if (animations != null) {
                        animations.beforeCompressed();
                    }
                    List<CompressedLevel> levels = new ArrayList<>();
                    buffer = job.takeBuffer();
                    for (int level = 0; level <= mipLevel; level++) {
                        levels.add(new CompressedLevel(level, Math.max(1, width >> level), Math.max(1, height >> level), null,
                                buffer, job.offset(level), job.bytes(level)));
                    }
                    result = new CompressedAtlas(name, target, levels, mipLevel, Map.of(), null);
                    return true;
                }
            }
            case 6 -> {
                if (animations == null || animations.prepare(budget)) {
                    if (animations != null) {
                        animations.beforeCompressed();
                    }
                    result = known.stored();
                    return true;
                }
            }
            default -> {
                return true;
            }
        }
        return false;
    }

    private void begin(Target format) {
        target = format;
        encoding = Encoding.onGpu();
        double enough = target == Target.BC1_ALPHA ? CompressionPipeline.MIN_PUNCH_THROUGH_PSNR : exact ? 30.0 : 0.0;
        job = new GpuEncodeJob(glId, width, height, mipLevel + 1, target, exact, GpuBlocks.effort(target, encoding.quality()), enough);
        animate();
    }

    /** Starts on the frames of the animations, unless the shaders play them or there are none. */
    private void animate() {
        if (plan.animations() != null && animations == null) {
            GpuAnimations.compile(target);
            Map<SpriteContents, AnimationReader.Timeline> timelines = new IdentityHashMap<>();
            plan.animations().forEach((state, sprite) -> timelines.put(sprite.contents(), AnimationReader.timeline(state)));
            GpuFrames own = GpuFrames.of(sprites, mipLevel,
                    GlTextures.GPU_ANIMATION ? timelines::get : AnimationReader::legacyTimeline);
            if (own == null) {
                throw new GpuPipeline.Unsuitable("Atlas " + name + ": its animations are too large for the GPU to encode");
            }
            animations = new GpuAnimations(atlas, glId, width, height, target, exact, Config.get(Config.COMPRESSION_QUALITY), plan.alignedLevel(), mipLevel,
                    own, plan.animations());
        }
    }

    /**
     * Every frame of every animation in its place below the game's sprites, at every mip level; and the first in the
     * sprite's own, where the game has been playing the animation since it uploaded the atlas.
     */
    private void drawFrames() {
        Map<SpriteContents, Place> byContents = new IdentityHashMap<>();
        frames.places.forEach(place -> byContents.put(place.contents(), place));
        try (GpuQuads quads = new GpuQuads()) {
            for (int level = 0; level <= mipLevel; level++) {
                quads.clear();
                for (ShaderAnimations.Strip strip : layout.strips()) {
                    Place place = byContents.get(strip.sprite().contents());
                    for (int i = -1; i < strip.frames().length; i++) {
                        int frame = i < 0 ? 0 : strip.frames()[i];
                        int x = i < 0 ? strip.sprite().x() : strip.at()[i * 2], y = i < 0 ? strip.sprite().y() : strip.at()[i * 2 + 1];
                        quads.add(x >> level, y >> level, strip.width() >> level, strip.height() >> level,
                                place.x(frame, level), place.y(frame, level), 0, 0, -1.0F,
                                place.padding() >> level, Math.max(1, place.contents().width() >> level),
                                Math.max(1, place.contents().height() >> level), 0, level);
                    }
                }
                if (quads.count() > 0) {
                    quads.upload();
                    int w = Math.max(1, width >> level), h = Math.max(1, height >> level);
                    GpuBlocks.drawTo(glId, level, w, h);
                    quads.draw(GpuBlocks.copy(), frames.texture, frames.levels(), 0, 0, quads.count(), 0, w, h);
                }
            }
        } finally {
            GpuBlocks.detach();
        }
    }

    /**
     * Asks whether any texel of a sprite is not opaque, and whether any is neither that nor empty. The space
     * between sprites, which is empty, does not count.
     */
    private void probe() {
        try (GpuQuads quads = new GpuQuads()) {
            probe(quads);
        } finally {
            GpuBlocks.detach();
        }
    }

    private void probe(GpuQuads quads) {
        for (TextureAtlasSprite sprite : sprites) {
            int padding = GameSprites.padding(sprite);
            quads.add(sprite.getX(), sprite.getY(), sprite.contents().width() + 2 * padding,
                    sprite.contents().height() + 2 * padding, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }
        for (ShaderAnimations.Strip strip : layout != null ? layout.strips() : List.<ShaderAnimations.Strip>of()) {
            for (int i = 0; i < strip.frames().length; i++) {
                quads.add(strip.at()[i * 2], strip.at()[i * 2 + 1], strip.width(), strip.height(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
            }
        }
        quads.upload();
        queries = new int[]{GL15.glGenQueries(), GL15.glGenQueries()};
        GL13.glActiveTexture(GL13.GL_TEXTURE1);
        int nothing = GpuBlocks.texture(GL30.GL_R8, width, PROBE_ROWS, 1, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE);
        try {
            GlProgram program = GpuBlocks.probe();
            for (int ask = 0; ask < 2; ask++) {
                program.use();
                program.set("uAsk", ask);
                GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, queries[ask]);
                try {
                    for (int row = 0; row < height; row += PROBE_ROWS) {
                        GpuBlocks.drawTo(nothing, 0, width, PROBE_ROWS);
                        quads.draw(program, glId, mipLevel + 1, 0, 0, quads.count(), row, width, PROBE_ROWS);
                    }
                } finally {
                    GL15.glEndQuery(GL15.GL_SAMPLES_PASSED); // the game could begin none of its own
                }
            }
        } finally {
            GpuBlocks.detach();
            GL11.glDeleteTextures(nothing);
        }
    }

    /** What the queries found, or null while the GPU has not got there. */
    private Alpha answer() {
        for (int query : queries) {
            if (GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT_AVAILABLE) == GL11.GL_FALSE) {
                return null;
            }
        }
        boolean clear = GL15.glGetQueryObjecti(queries[0], GL15.GL_QUERY_RESULT) != 0;
        boolean blended = GL15.glGetQueryObjecti(queries[1], GL15.GL_QUERY_RESULT) != 0;
        GL15.glDeleteQueries(queries);
        queries = null;
        return blended ? Alpha.BLENDED : clear ? Alpha.BINARY : Alpha.OPAQUE;
    }

    @Override
    public void finished() {
        if (result == null || !host.current()) {
            free();
            return;
        }
        GpuAnimations player = animations;
        animations = null;
        try {
            host.compressed(result, plan, player);
            if (known != null && known.stored() == null) {
                GpuPipeline.submit(new GpuStoreTask(known.fingerprint(), result, target != plan.target(), encoding));
                buffer = 0; // the store's now
            }
        } finally {
            free();
        }
        if (job == null) {
            TesseraLogs.detail(LOGGER, "Atlas {}: its blocks came from the disk cache, {} ms from upload to use.", name,
                    (System.nanoTime() - started) / 1_000_000);
            return;
        }
        GpuPipeline.countEncoded();
        TesseraLogs.detail(LOGGER, "Atlas {} compressed on the GPU to {}: {}, {} ms from upload to use.", name, target, job.detail(),
                (System.nanoTime() - started) / 1_000_000);
    }

    /** What finished() still needed. */
    private void free() {
        if (paused != null) {
            AtlasPlayer.resume(paused);
            paused = null;
        }
        if (buffer != 0) {
            GL15.glDeleteBuffers(buffer);
            buffer = 0;
        }
        if (animations != null) {
            animations.release();
            animations = null;
        }
    }

    @Override
    public void failed(String why) {
        free();
        if (host.current()) {
            host.onCpu(why);
        }
    }

    @Override
    public void release() {
        if (frames != null) {
            frames.release();
            frames = null;
        }
        if (queries != null) {
            GL15.glDeleteQueries(queries);
            queries = null;
        }
        if (job != null) {
            job.release();
        }
    }
}

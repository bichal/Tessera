package net.bichal.mods.tessera.compress;

import net.bichal.mods.tessera.api.AtlasCompressEvent;
import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.atlas.AtlasEncoder;
import net.bichal.mods.tessera.atlas.AtlasFormats;
import net.bichal.mods.tessera.atlas.SpriteDeduplication;
import net.bichal.mods.tessera.atlas.AtlasPixels;
import net.bichal.mods.tessera.atlas.AtlasPolicy;
import net.bichal.mods.tessera.atlas.AtlasUpload;
import net.bichal.mods.tessera.atlas.CompressedAtlas;
import net.bichal.mods.tessera.atlas.Encoding;
import net.bichal.mods.tessera.atlas.Fingerprint;
import net.bichal.mods.tessera.atlas.ReusedBlocks;
import net.bichal.mods.tessera.atlas.TiledAtlasEncoder;
import net.bichal.mods.tessera.compat.GameSprites;
import net.bichal.mods.tessera.compat.GlTextures;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.compress.GpuAtlasTask.Plan;
import net.bichal.mods.tessera.compress.backend.AtlasKernel;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.util.TesseraLogs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/**
 * Compresses an atlas the game has just uploaded, in place: decides whether and into which format, has it encoded,
 * by the CPU in the background or by the GPU ({@link GpuAtlasTask}), and puts the result in the same texture.
 * Render thread, but for the encoding.
 */
public final class InPlaceAtlasCompressor implements GpuAtlasTask.Host {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/InPlaceAtlasCompressor");

    private final TextureAtlas atlas;
    private final String name;
    private final SpriteDeduplication layout;
    private final Collection<TextureAtlasSprite> sprites;
    private final int width, height, mipLevel;
    private final boolean animated;
    private final boolean procedural;
    private final boolean sharedBlocks;
    private final BooleanSupplier current;
    /** The shaders play its animations: it is then compressed like a static one. Null when they do not. */
    private final ShaderAnimations.Layout played;
    /** The same if the atlas was laid out with room for every frame (animationsInShader), which are then compressed with it. */
    private final ShaderAnimations.Layout frames;

    /**
     * @param current false once the game uploads the atlas again
     */
    private InPlaceAtlasCompressor(TextureAtlas atlas, SpriteLoader.Preparations preparations, BooleanSupplier current) {
        this.atlas = atlas;
        this.name = atlas.location().toString();
        this.layout = SpriteDeduplication.of(preparations);
        var regions = preparations.regions().values();
        this.sprites = layout == null ? regions : layout.physical(regions);
        this.width = preparations.width();
        this.height = preparations.height();
        // The full vanilla mip chain.
        this.mipLevel = preparations.mipLevel();
        this.current = current;
        var ticking = sprites.stream().filter(s -> DynamicSprites.procedural(s.contents())).toList();
        this.procedural = !ticking.isEmpty();
        this.sharedBlocks = ticking.stream().anyMatch(s -> !DynamicSprites.ownsBlocks(
                s.getX(), s.getY(), s.contents().width(), s.contents().height(), mipLevel));
        this.animated = procedural || AtlasPolicy.classify(sprites) == AtlasPolicy.Kind.ANIMATED;
        this.played = animated && !sharedBlocks
                ? ShaderAnimations.layoutOf(name, sprites, width, height, mipLevel) : null;
        if (procedural) {
            LOGGER.info("Atlas {}: {} procedural sprites, shared mip blocks={}, shader playback={}.",
                    name, ticking.size(), sharedBlocks, played != null);
        }
        this.frames = played == null || played.split() ? null : played;
    }

    /** Compresses {@code atlas}, if it should be. */
    public static void compress(TextureAtlas atlas, SpriteLoader.Preparations preparations, BooleanSupplier current) {
        if (Config.get(Config.DISABLE_NATIVE_COMPRESSION) || !AtlasPolicy.isCompressible(atlas.location().toString())
                || preparations.regions().isEmpty()) {
            return;
        }
        InPlaceAtlasCompressor compressor = new InPlaceAtlasCompressor(atlas, preparations, current);
        if (GpuPipeline.enabled() && !compressor.sharedBlocks && !compressor.streams()) {
            compressor.onGpu();
        } else {
            compressor.onCpu();
        }
    }

    /** Whether its detail is to wait in a file: the CPU encodes it then, whatever the settings say. */
    private boolean streams() {
        return AtlasShaders.isBlocks(name) && AtlasStreaming.wanted() && AtlasStreaming.ready() && SplitAtlas.likely(sprites, width, height, mipLevel);
    }

    // ---- what to do with it ----

    @Override
    public Plan plan(AtlasFormats.Alpha alpha) {
        return plan(alpha, true);
    }

    /**
     * The format for this atlas and how its animations go on, or null to leave it as the game uploaded it.
     *
     * @param onGpu whether the GPU encodes it: the CPU takes over the atlases that are not for the GPU, whatever the settings say
     */
    private Plan plan(AtlasFormats.Alpha alpha, boolean onGpu) {
        if (procedural) {
            // Later ticker frames can introduce transparency even when the first frame is opaque.
            alpha = AtlasFormats.Alpha.BLENDED;
        }
        if (animated && played == null && alpha == AtlasFormats.Alpha.OPAQUE && !AtlasPolicy.animationFramesOpaque(sprites)) {
            // Only frame 0 was looked at; a later frame with transparency needs a format with alpha.
            alpha = AtlasFormats.Alpha.BLENDED;
        }
        // Default format by content and driver: BC1 / ASTC 6x6 when every texel is opaque, BC1 with
        // one-bit alpha when every texel is opaque or transparent and there are no mip levels, BC7 /
        // ASTC 4x4 otherwise (keeps alpha). Listeners may cancel or pick another one.
        Target chosen = AtlasFormats.choose(alpha, mipLevel);
        if (chosen == Target.BC1_ALPHA && (animated && played == null || TextureFiltering.blends(name))) {
            // A later frame may have the alpha that the first one does not; and this format makes invisible texels
            // black, which a filter would blend into the edges.
            chosen = AtlasFormats.fallback(chosen);
        }
        if (chosen == null) {
            TesseraLogs.detail(LOGGER, "Atlas {}: this driver takes none of BC1, BC7, ASTC; kept as RGBA8888.", name);
            return null;
        }
        AtlasCompressEvent.Pre pre = AtlasCompressEvent.post(new AtlasCompressEvent.Pre(atlas.location(), chosen.cacheFormat()));
        if (pre.isCanceled()) {
            return null;
        }
        Target target = Target.of(pre.getTargetFormat());
        if (target == Target.ASTC_6X6 && (onGpu || procedural || animated && played == null)) {
            target = Target.ASTC_4X4; // the GPU encodes ASTC in blocks of this size only, and frames are written per 4x4 block
        }
        // Procedural frames always use CPU sub-image writes, even alongside a GPU player.
        if (procedural && (!AtlasPolicy.mayCompressAnimated(target, false)
                || target == Target.BC1_ALPHA || target == Target.BC1)) {
            return null;
        }
        if (!target.gpuSupported()) {
            return null;
        }
        if (target.isAstc() && AtlasPolicy.isGuiAtlas(name) && !onGpu) {
            // Its transparent texels must decode as exactly 0, which only the BC formats are checked for.
            TesseraLogs.detail(LOGGER, "Atlas {}: GUI atlas kept as RGBA8888 ({} cannot keep its transparent texels exact).", name, target);
            return null;
        }

        // Animated atlases: compressed with every frame encoded beforehand, or left RGBA8888 as vanilla uploaded
        // them (Kerria installed, setting off, format without 4x4 blocks).
        int alignedLevel = mipLevel;
        IdentityHashMap<Object, TextureAtlasSprite> states = null;
        if (animated) {
            states = GameSprites.animatedSprites(atlas);
            if (played == null) {
                // Frames are written per 4x4 block, so each animated region (with its padding, 1.21.11+)
                // must stay block aligned; past that level their blocks are encoded with what is around them.
                alignedLevel = CompressedAnimationUploader.alignedMipLevels(mipLevel, CompressedAnimationUploader.animatedRects(sprites));
            }
            String keptBecause = played == null && !AtlasPolicy.mayCompressAnimated(target, onGpu)
                    ? (ModCompat.isKerriaLoaded() ? "Kerria writes its frames" : "animated atlases are not compressed with " + target)
                    : !CompressedAnimationUploader.canAnimate(true) ? "animation states cannot be read"
                    : states == null ? "animation states do not match its animated sprites"
                    // As from 1.21.11 with mipmaps off: sprites one texel apart, in cells of 18x18.
                    : alignedLevel < 0 ? "not every animated sprite is made of whole 4x4 blocks"
                    : null;
            if (keptBecause != null) {
                TesseraLogs.detail(LOGGER, "Atlas {} has animated sprites: kept as RGBA8888 ({}).", name, keptBecause);
                CompressedAtlases.keepForAnimations(atlas, AtlasPolicy.rgbaChainBytes(width, height, mipLevel));
                return null;
            }
            if (alignedLevel < mipLevel) {
                TesseraLogs.detail(LOGGER, "Atlas {}: animated sprites patched per block at mip levels {}..{}.", name, alignedLevel + 1, mipLevel);
            }
        }
        // Where the chosen format can refuse an image (BC1 with one-bit alpha below its quality floor), the
        // format to encode instead.
        return new Plan(target, AtlasFormats.fallback(target), alignedLevel, played == null ? states : null);
    }

    // ---- by the GPU ----

    /**
     * The texels are read once, natively, to look the atlas up in the disk cache: that takes a few milliseconds, where
     * encoding takes seconds on a weak GPU. Blocks the CPU encoded in an earlier start serve too: they are no worse.
     */
    private void onGpu() {
        GpuAtlasTask.Known known = null;
        Fingerprint fingerprint = AtlasKernel.available()
                ? Fingerprint.of(sprites, width, height, mipLevel, frames) : null;
        if (fingerprint != null) {
            Plan plan = plan(fingerprint.alpha(), true);
            if (plan == null) {
                return;
            }
            CompressedAtlas stored = null;
            for (Encoding encoding : new Encoding[]{
                    Encoding.byNative(), Encoding.onGpu()}) {
                if (stored == null) {
                    stored = AtlasChains.load(name, plan.target(), fingerprint, mipLevel, false, encoding);
                }
                if (stored == null && plan.fallback() != null) {
                    stored = AtlasChains.load(name, plan.fallback(), fingerprint, mipLevel, true, encoding);
                }
            }
            if (stored != null && plan.animations() == null) {
                compressed(stored, plan, null);
                return;
            }
            known = new GpuAtlasTask.Known(fingerprint, plan, stored);
        }
        GpuAtlasTask task = new GpuAtlasTask(atlas, GlTextures.glId(atlas), width, height, mipLevel, sprites, frames,
                AtlasPolicy.isGuiAtlas(name), this, known);
        GpuPipeline.submit(played != null && frames == null ? task.still() : task);
    }

    // ---- by the CPU ----

    @Override
    public void onCpu(String why) {
        try {
            onCpu();
        } catch (RuntimeException e) {
            Health.fail(Module.COMPRESSION, name + " could not be compressed", e);
        }
    }

    private void onCpu() {
        // Sprite images may be closed once this reload completes, so everything that reads
        // them (the fingerprint, and the pixel assembly on a miss) stays synchronous.
        long started = System.nanoTime();
        Fingerprint fingerprint =
                Fingerprint.of(sprites, width, height, mipLevel, frames);
        if (fingerprint == null) {
            LOGGER.warn("Atlas {}: the frames of its animations could not be read; kept as RGBA8888.", name);
            return;
        }
        Plan plan = plan(fingerprint.alpha(), false);
        if (plan == null) {
            return;
        }
        int retainFrom = plan.alignedLevel() < mipLevel ? plan.alignedLevel() + 1 : Integer.MAX_VALUE;

        if (TiledAtlasEncoder.required(width, height)) {
            if (frames != null) {
                LOGGER.warn("Atlas {}: tiled compression cannot pack shader frame layouts.", name);
                return;
            }
            LOGGER.info("Atlas {}: starting tiled CPU compression.", name);
            TextureAtlasSprite[] regions = sprites.toArray(new TextureAtlasSprite[0]);
            CompressedAtlas result = TiledAtlasEncoder.encode(name, plan.target(), regions,
                    width, height, mipLevel, retainFrom);
            if (result == null && plan.fallback() != null) {
                result = TiledAtlasEncoder.encode(name, plan.fallback(), regions, width, height, mipLevel, retainFrom);
            }
            if (result == null || !result.isComplete()) {
                LOGGER.warn("Atlas {}: tiled compression incomplete, keeping RGBA.", name);
                return;
            }
            LOGGER.info("Atlas {}: synchronous tiled CPU stage took {} ms including fingerprint and retries.",
                    name, (System.nanoTime() - started) / 1_000_000L);
            finishCpu(CompletableFuture.completedFuture(result), plan);
            return;
        }

        // An atlas identical to one encoded on an earlier run comes straight off the disk cache. The chain of the
        // fallback format is cached apart, so it is only found for an atlas that was refused before.
        CompletableFuture<CompressedAtlas> job;
        CompressedAtlas stored = AtlasChains.load(name, plan.target(), fingerprint, mipLevel, false);
        if (stored == null && plan.fallback() != null) {
            stored = AtlasChains.load(name, plan.fallback(), fingerprint, mipLevel, true);
        }
        if (stored != null && retainFrom <= mipLevel) {
            // From the cache, but the deep levels' RGBA (for per-block frame patches) is rebuilt.
            AtlasPixels atlasPixels = AtlasPixels.assemble(sprites, width, height, mipLevel, null);
            CompressedAtlas chain = stored;
            try {
                job = CompletableFuture.supplyAsync(() -> {
                    try (atlasPixels) {
                        return chain.withRetained(AtlasEncoder.retainedLevels(
                                atlasPixels, width, height, mipLevel, retainFrom));
                    }
                }, TesseraCompat.backgroundExecutor());
            } catch (Throwable t) {
                atlasPixels.close();
                throw t;
            }
        } else if (stored != null) {
            job = CompletableFuture.completedFuture(stored);
        } else {
            AtlasPixels atlasPixels = AtlasPixels.assemble(
                    sprites, width, height, mipLevel, frames);
            if (atlasPixels == null) {
                return;
            }
            try {
                ReusedBlocks reuse = ReusedBlocks.of(GameSprites.nativeSprites(sprites.toArray(new TextureAtlasSprite[0]), frames));
                // Encoding (and mip generation) runs off the render thread; only the GL
                // upload hops back.
                job = CompletableFuture.supplyAsync(() -> {
                    CompressedAtlas encoded;
                    boolean refused;
                    try (atlasPixels) {
                        encoded = AtlasEncoder.encode(name, plan.target(), atlasPixels, width, height, mipLevel, retainFrom, reuse);
                        refused = !encoded.isComplete() && plan.fallback() != null;
                        if (refused) {
                            encoded = AtlasEncoder.encode(name, plan.fallback(), atlasPixels, width, height, mipLevel, Integer.MAX_VALUE, reuse);
                        }
                    }
                    // Written to the disk cache on its own task: the upload does not wait for zstd.
                    CompressedAtlas chain = encoded;
                    boolean inFallback = refused;
                    CompletableFuture.runAsync(() -> AtlasChains.store(fingerprint, chain, inFallback, reuse),
                            TesseraCompat.backgroundExecutor());
                    return encoded;
                }, TesseraCompat.backgroundExecutor());
            } catch (Throwable t) {
                atlasPixels.close();
                throw t;
            }
        }

        finishCpu(job, plan);
    }

    private void finishCpu(CompletableFuture<CompressedAtlas> job, Plan plan) {
        if (AtlasShaders.isBlocks(name) && AtlasStreaming.wanted() && AtlasStreaming.ready()) {
            job.thenApplyAsync(whole -> {
                SplitAtlas prepared = whole.levels().isEmpty() || !current() ? null : AtlasStreaming.prepare(whole, sprites, this::current);
                return prepared != null ? prepared : whole;
            }, TesseraCompat.backgroundExecutor()).whenComplete((result, failure) -> {
                SplitAtlas prepared = result instanceof SplitAtlas split ? split : null;
                arrived(prepared != null ? prepared.rest() : (CompressedAtlas) result, prepared, failure, plan);
            });
            return;
        }
        job.whenComplete((compressed, failure) -> arrived(compressed, null, failure, plan));
    }

    /**
     * It is encoded, and on its way to the GPU. Any thread.
     *
     * @param prepared what is streamed of it, or null
     */
    private void arrived(CompressedAtlas compressed, SplitAtlas prepared, Throwable failure, Plan plan) {
        if (failure != null) {
            Health.fail(Module.COMPRESSION, name + " could not be compressed", failure);
        } else if (compressed != null && !compressed.levels().isEmpty()) {
            // A stale chain never overwrites a newer atlas.
            Minecraft.getInstance().execute(() -> Health.guard(Module.COMPRESSION, () -> StreamedUpload.start(compressed,
                    Config.get(Config.ASYNC_UPLOAD) && !Vulkan.active(), this::current, ready -> compressed(ready, plan, null, prepared))));
        }
    }

    // ---- once it is encoded ----

    @Override
    public boolean current() {
        return current.getAsBoolean();
    }

    @Override
    public void compressed(CompressedAtlas compressed, Plan plan, GpuAnimations animations) {
        compressed(compressed, plan, animations, null);
    }

    /** @param prepared what is streamed of it, or null */
    private void compressed(CompressedAtlas ready, Plan plan, GpuAnimations animations, SplitAtlas prepared) {
        SplitAtlas streamed = null;
        try {
            // With Vulkan the atlas gets another image, and that a number of ours.
            int glId = Vulkan.active() ? VulkanTextures.replace(atlas, ready) : GlTextures.glId(atlas);
            streamed = prepared != null && AtlasStreaming.start(prepared, glId, GlTextures.gpuTexture(atlas)) ? prepared : null;
            CompressedAtlas compressed = prepared != null && streamed == null ? prepared.whole() : ready;
            AtlasUpload.Footprint footprint = Vulkan.active() ? AtlasUpload.elsewhere(compressed, glId != 0) : AtlasUpload.toTexture(glId, compressed);
            if (footprint == null) {
                if (animations != null) {
                    animations.release();
                }
                if (streamed != null) {
                    AtlasStreaming.release();
                }
                return;
            }
            if (Vulkan.active()) {
                TextureFiltering.replaced(atlas);
            }
            if (layout != null) {
                var levels = compressed.levels();
                layout.report(name, compressed.target(), levels.get(0).level(), levels.get(levels.size() - 1).level());
            }
            CompressedAtlases.register(atlas, compressed.target());
            if (TiledAtlasEncoder.required(width, height)) {
                LOGGER.info("Atlas {}: large atlas upload succeeded with {}.", name, compressed.target());
            }
            UncompressedAnimationBank.unregister(atlas); // its frames from until now
            if (played != null) {
                ShaderAnimations.register(atlas, played, GameSprites.animatedSprites(atlas), streamed == null ? 0 : streamed.first(), mipLevel);
                SpriteImages.uploaded(atlas); // with every frame in the atlas, the animated ones' are not needed any more either
            } else if (animations != null) {
                AtlasPlayer.start(animations);
                SpriteImages.uploaded(atlas);
            } else if (plan.animations() != null) {
                // From now on animation frames are written as compressed blocks.
                int uploadedLevels = Math.min(mipLevel, compressed.levels().get(compressed.levels().size() - 1).level());
                CompressedAnimationUploader.register(atlas, glId, compressed.target(), uploadedLevels,
                        plan.alignedLevel(), compressed.retainedRgba(), plan.animations());
            }
            if (procedural && (played != null || animations != null)) {
                CompressedAnimationUploader.registerProcedural(atlas, glId, compressed.target(),
                        Math.min(mipLevel, compressed.levels().get(compressed.levels().size() - 1).level()));
            }
            if (animated && CompressedAnimationUploader.holds(atlas)) {
                GameSprites.closeFrameTextures(atlas);
            }
            AtlasCompressEvent.post(new AtlasCompressEvent.Post(
                    atlas.location(), compressed.target().cacheFormat(), footprint.saved(), footprint.resident()));
        } catch (Throwable t) {
            Health.fail(Module.COMPRESSION, name + " could not be uploaded", t);
            if (streamed != null) {
                AtlasStreaming.release();
            }
            if (animations != null && AtlasPlayer.of(atlas) != animations) {
                animations.release();
            }
        }
    }
}

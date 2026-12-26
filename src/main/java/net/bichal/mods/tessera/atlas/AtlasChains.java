package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.cache.AtlasCache;
import net.bichal.mods.tessera.compat.Platform;
import net.bichal.mods.tessera.compress.CompressionPipeline.Target;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The encoded atlases of earlier starts, in the disk cache. Any thread. */
public final class AtlasChains {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasChains");

    /**
     * Bump when the encoders' output for identical input changes. v2: alpha bleeding before the encode; v3: bc7f and
     * bc7enc, whichever is closer, for BC7; v4: icbc for BC1; v5: blocks without a visible texel keep their colour;
     * v6: BC7 blocks with the wrong hue are searched again.
     */
    private static final String CACHE_VERSION = "v6";

    private static AtlasCache cache;

    private AtlasChains() {
    }

    /** The disk cache, in the directory configured now. */
    public static synchronized AtlasCache cache() {
        if (cache == null) {
            String directory = Config.get(Config.CACHE_DIRECTORY);
            // An empty name, which only the file can have, would put it in the game directory itself.
            cache = new AtlasCache(Platform.gameDir().resolve(directory.isBlank() ? Config.CACHE_DIRECTORY.getDefault() : directory), Health.ok(Module.CACHE));
            // Once per session, or when the directory setting changes; a directory listing, negligible next to encoding.
            cache.prune(AtlasCache.configuredMaxBytes());
        }
        return cache;
    }

    /** Has the next {@link #cache()} open the directory that is configured by then. */
    public static synchronized void invalidateCache() {
        cache = null;
    }

    /** What the names of all chains encoded the same way have in them; the GUI's blocks are not for other atlases. */
    static String encodedLike(String atlasLocation, Encoding encoding, Target target) {
        // ASTC changed its native preset scale. Keep the native BC chains and their sprite indexes.
        String version = target.isAstc() ? "v7" : CACHE_VERSION;
        return AtlasCache.CHAIN_KEY + (AtlasPolicy.isGuiAtlas(atlasLocation) ? "gui-q" : "q") + encoding.quality() + encoding.encoder() + version;
    }

    /**
     * @param refused the chain of the fallback format for an atlas whose chosen format refused it
     *                (kept apart, so it is never served for an atlas that format would take)
     */
    private static String key(String atlasLocation, Fingerprint fingerprint, Encoding encoding, Target target, boolean refused) {
        return fingerprint.digest() + encodedLike(atlasLocation, encoding, target) + (refused ? "-r" : "");
    }

    /**
     * The encoded chain stored for this exact atlas, or {@code null} when there is none or it
     * cannot be read; the caller then assembles and encodes.
     *
     * @param refused look for the chain stored after the preferred format refused this atlas
     */
    public static CompressedAtlas load(String atlasLocation, Target target, Fingerprint fingerprint, int requestedMaxLevel, boolean refused) {
        return load(atlasLocation, target, fingerprint, requestedMaxLevel, refused, Encoding.current(target));
    }

    /** @param encoding what the chain was encoded with */
    public static CompressedAtlas load(String atlasLocation, Target target, Fingerprint fingerprint, int requestedMaxLevel, boolean refused,
                                       Encoding encoding) {
        try {
            List<AtlasCache.ChainLevel> stored = cache().readChain(key(atlasLocation, fingerprint, encoding, target, refused), target.cacheFormat(),
                    encoding.quality()).orElse(null);
            if (stored == null || stored.size() != requestedMaxLevel + 1 || !areMipLevels(stored, fingerprint.width(), fingerprint.height(), target)) {
                return null;
            }
            List<CompressedLevel> levels = new ArrayList<>(stored.size());
            for (int level = 0; level < stored.size(); level++) {
                AtlasCache.ChainLevel one = stored.get(level);
                levels.add(new CompressedLevel(level, one.width(), one.height(), one.blocks()));
            }
            VramBudgetEngine.warnIfOver(atlasLocation, levels.stream().mapToLong(CompressedLevel::bytes).sum());
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "Atlas {}: all {} mip level(s) served from one disk cache entry.", atlasLocation, levels.size());
            return new CompressedAtlas(atlasLocation, target, levels, requestedMaxLevel, Map.of(), encoding);
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Ignoring unreadable chain entry for atlas {}", atlasLocation, e);
            return null;
        }
    }

    /** Whether these are the levels of an image of this size, each half the one before and with the blocks it needs: the file may be damaged. */
    static boolean areMipLevels(List<AtlasCache.ChainLevel> levels, int width, int height, Target target) {
        for (AtlasCache.ChainLevel level : levels) {
            if (level.width() != width || level.height() != height || level.blocks().remaining() != target.levelBytes(width, height)) {
                return false;
            }
            width = Math.max(width / 2, 1);
            height = Math.max(height / 2, 1);
        }
        return !levels.isEmpty();
    }

    /**
     * Stores a complete chain under the atlas fingerprint for the next run, with the settings it was encoded
     * with: they may have changed since.
     *
     * @param refused {@code compressed} is in the fallback format, after the preferred one refused the atlas
     * @param reuse   what {@code compressed} was made with, so that other atlases find its sprites; or null
     */
    public static void store(Fingerprint fingerprint, CompressedAtlas compressed, boolean refused, ReusedBlocks reuse) {
        if (compressed == null || compressed.encoding() == null || !compressed.isComplete() || compressed.levels().get(0).level() != 0) {
            return;
        }
        Encoding encoding = compressed.encoding();
        List<AtlasCache.ChainLevel> levels = new ArrayList<>(compressed.levels().size());
        for (CompressedLevel level : compressed.levels()) {
            // A view of its own: the chain may be uploading on the render thread meanwhile.
            levels.add(new AtlasCache.ChainLevel(level.width(), level.height(), level.compressedBlocks().duplicate()));
        }
        try {
            cache().writeChain(key(compressed.atlasLocation(), fingerprint, encoding, compressed.target(), refused), compressed.target().cacheFormat(),
                    encoding.quality(), levels, reuse == null ? null : reuse.list());
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("Failed writing chain entry for atlas {}", compressed.atlasLocation(), e);
        }
    }
}

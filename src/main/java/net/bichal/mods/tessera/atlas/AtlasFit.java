package net.bichal.mods.tessera.atlas;

import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.util.ParallelWork;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.Stitcher;
import net.minecraft.client.renderer.texture.StitcherException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Settles the size of every sprite before its atlas is laid out, as an engine does when it imports textures.
 *
 * <ul>
 *   <li>{@code evenTextureSizes}: the game gives an atlas no more mip levels than its worst sprite can be halved to
 *       whole texels. A single 17x17 texture, of any mod, leaves every block without any. Such a one is enlarged, each
 *       texel to a square of the same: it looks as before.</li>
 *   <li>{@code maxTextureResolution}: larger textures of blocks and items are halved, but not so far that the atlas would
 *       lose mip levels.</li>
 *   <li>{@code fitToBudget}: with an atlas over the VRAM budget, that limit is lowered until it fits.</li>
 *   <li>Where an atlas would be larger than the GPU allows, the same, whatever the settings: the game would crash.</li>
 * </ul>
 *
 * All of it is decided at once, on sizes alone, and tried out with the game's own stitcher; then each image is changed
 * once at most.
 */
public final class AtlasFit {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/AtlasFit");

    /** A sprite is not enlarged beyond this: its odd size would cost more than the mip levels are worth. */
    private static final int MAX_ENLARGED = 512;
    private static final int SMALLEST_LIMIT = 16;
    private static final int NO_LIMIT = Integer.MAX_VALUE;
    /** What enlarging may add to a small atlas; to a large one, half of it. */
    private static final long MAX_GROWTH = 1L << 20;

    private AtlasFit() {
    }

    /**
     * @param image texels of all its frames together
     * @param world whether it may be made smaller: a texture of a block or an item
     */
    record Sprite(int width, int height, long image, boolean world) {

        /** How often it can be halved to whole texels. */
        int halvings() {
            return Math.min(Integer.numberOfTrailingZeros(width), Integer.numberOfTrailingZeros(height));
        }

        int size() {
            return Math.max(width, height);
        }
    }

    /** Lays out sprites of these sizes for an atlas of {@code mipLevel}; the texels it takes, or -1 when it is too large. */
    interface Packer {
        long pack(int[] widths, int[] heights, int mipLevel);
    }

    /**
     * @param change   for each sprite, what to multiply it by, or less than 0 for how often to halve it, or 0
     * @param mipLevel what the atlas will have
     * @param limit    the size textures were held to
     */
    record Plan(int[] change, int mipLevel, int limit, boolean fits) {
    }

    // ---- what to do ----

    /**
     * @param even  whether to enlarge sprites of odd sizes
     * @param limit for the longer side of textures, a power of two, or {@link #NO_LIMIT}
     * @param most  bytes the atlas may take
     */
    static Plan plan(List<Sprite> sprites, int mipLevel, boolean even, int limit, long most, int bytesPerTexel, Packer packer) {
        int have = mipLevel;
        for (Sprite sprite : sprites) {
            have = Math.min(have, sprite.halvings());
        }
        int level = even ? reachable(sprites, have, mipLevel) : have;
        Plan plan = fit(sprites, level, limit, most, bytesPerTexel, packer);
        return !plan.fits() && level > have ? fit(sprites, have, limit, most, bytesPerTexel, packer) : plan;
    }

    /** The mip level the atlas gets if every sprite in its way is enlarged. If one cannot be, the others need not be either. */
    private static int reachable(List<Sprite> sprites, int have, int mipLevel) {
        int level = mipLevel;
        long texels = 0;
        for (Sprite sprite : sprites) {
            int own = Math.min(sprite.halvings(), mipLevel);
            while (own < level && (long) sprite.size() << own + 1 - sprite.halvings() <= MAX_ENLARGED
                    && sprite.image() << 2 * (own + 1 - sprite.halvings()) <= SpriteMips.MAX_ENLARGED) {
                own++;
            }
            level = Math.min(level, own);
            texels += (long) sprite.width() * sprite.height();
        }
        for (; level > have; level--) {
            long added = 0;
            for (Sprite sprite : sprites) {
                long area = (long) sprite.width() * sprite.height();
                added += sprite.halvings() < level ? (area << 2 * (level - sprite.halvings())) - area : 0;
            }
            if (added <= Math.max(MAX_GROWTH, texels / 2)) {
                break;
            }
        }
        return level;
    }

    private static Plan fit(List<Sprite> sprites, int level, int limit, long most, int bytesPerTexel, Packer packer) {
        while (true) {
            int count = sprites.size(), largest = 0;
            int[] change = new int[count], widths = new int[count], heights = new int[count];
            for (int i = 0; i < count; i++) {
                Sprite sprite = sprites.get(i);
                int times = 0;
                if (sprite.halvings() < level) {
                    int factor = 1 << level - sprite.halvings();
                    change[i] = factor;
                    widths[i] = sprite.width() * factor;
                    heights[i] = sprite.height() * factor;
                    continue;
                }
                while (sprite.world() && sprite.size() >> times > limit && sprite.halvings() - times > level) {
                    times++;
                }
                change[i] = -times;
                widths[i] = sprite.width() >> times;
                heights[i] = sprite.height() >> times;
                largest = Math.max(largest, sprite.world() ? Math.min(limit, sprite.size()) : 0);
            }
            long texels = packer.pack(widths, heights, level);
            if (texels >= 0 && texels * bytesPerTexel / 3 * (level > 0 ? 4 : 3) <= most) {
                return new Plan(change, level, limit, true);
            }
            int next = Integer.highestOneBit(Math.max(1, largest - 1));
            if (next < SMALLEST_LIMIT) {
                return new Plan(change, level, limit, false); // as small as they get
            }
            limit = next;
        }
    }

    // ---- doing it ----

    /** The game is about to lay out {@code atlas}. Worker thread. */
    public static void beforeStitch(String atlas, List<SpriteContents> contents, int mipLevel, int maxSize) {
        Config.inUse();
        List<Sprite> sprites = contents.stream().map(sprite -> new Sprite(sprite.width(), sprite.height(),
                (long) sprite.byMipLevel[0].getWidth() * sprite.byMipLevel[0].getHeight(), isWorldTexture(sprite.name().getPath()))).toList();
        int resolution = Config.get(Config.MAX_TEXTURE_RESOLUTION);
        int wanted = resolution <= 0 ? NO_LIMIT : Integer.highestOneBit(Math.max(SMALLEST_LIMIT, resolution));
        boolean budgeted = Config.get(Config.FIT_TO_BUDGET);
        long most = budgeted ? (long) VramBudgetEngine.getEffectiveBudgetMb() << 20 : Long.MAX_VALUE;
        int bytesPerTexel = Config.get(Config.DISABLE_NATIVE_COMPRESSION) ? 4 : 1; // a block format takes one
        long start = System.nanoTime();
        Plan plan = plan(sprites, mipLevel, Config.get(Config.EVEN_TEXTURE_SIZES), wanted, most, bytesPerTexel, (widths, heights, level) -> {
            long rough = 0;
            for (int i = 0; i < widths.length; i++) {
                rough += (widths[i] + 2L * padding(level)) * (heights[i] + 2L * padding(level));
            }
            // Laying it out takes some milliseconds; one that is this far from too large needs no trial.
            return rough * 4 <= (long) maxSize * maxSize && rough * 4 * bytesPerTexel <= most / 2 ? rough
                    : pack(contents, widths, heights, maxSize, mipLevel, level);
        });
        int[] done = apply(contents, plan.change());
        if (done[0] > 0) {
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "{}: enlarged {} textures of odd sizes, that would have cost the atlas mip levels; it has {} of {} now.",
                    atlas, done[0], plan.mipLevel(), mipLevel);
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        if (plan.limit() != wanted) {
            LOGGER.warn("{} would not fit {}: made {} textures smaller, to {} texels where they can be, in {} ms.{}", atlas,
                    budgeted ? "the VRAM budget or this GPU" : "this GPU (" + maxSize + "x" + maxSize + " at most)", done[1],
                    plan.limit(), millis, plan.fits() ? "" : " It still does not.");
        } else if (done[1] > 0) {
            net.bichal.mods.tessera.util.TesseraLogs.detail(LOGGER, "{}: made {} textures smaller, to {} texels where they can be, in {} ms.", atlas, done[1], wanted, millis);
        }
    }

    /** How many were enlarged and how many made smaller. */
    private static int[] apply(List<SpriteContents> contents, int[] change) {
        int count = change.length, chunk = 16;
        boolean[] done = new boolean[count];
        ParallelWork.forEach((count + chunk - 1) / chunk, group -> {
            for (int i = group * chunk; i < Math.min(count, (group + 1) * chunk); i++) {
                ResizableSprite sprite = (ResizableSprite) contents.get(i);
                done[i] = change[i] > 0 ? sprite.tessera$enlarge(change[i]) : change[i] < 0 && sprite.tessera$shrink(-change[i]);
            }
        });
        int[] both = new int[2];
        for (int i = 0; i < count; i++) {
            if (done[i]) {
                both[change[i] > 0 ? 0 : 1]++;
            }
        }
        return both;
    }

    private static boolean isWorldTexture(String sprite) {
        return sprite.startsWith("block/") || sprite.startsWith("item/");
    }

    // ---- the game's stitcher ----

    /** A sprite as it would be. */
    private record Entry(SpriteContents of, int width, int height) implements Stitcher.Entry {
        @Override
        //? >=1.21.11 {
        /*public net.minecraft.resources.Identifier name() {
        *///?} else
        public net.minecraft.resources.ResourceLocation name() {
            return of.name();
        }
    }

    private static long pack(List<SpriteContents> contents, int[] widths, int[] heights, int maxSize, int requested, int level) {
        //? >=1.21.11 {
        /*Stitcher<Entry> stitcher = new Stitcher<>(maxSize, maxSize, level, anisotropyBit());
        *///?} else
        Stitcher<Entry> stitcher = new Stitcher<>(maxSize, maxSize, requested);
        for (int i = 0; i < widths.length; i++) {
            stitcher.registerSprite(new Entry(contents.get(i), widths[i], heights[i]));
        }
        try {
            stitcher.stitch();
        } catch (StitcherException tooLarge) {
            return -1;
        }
        return (long) stitcher.getWidth() * stitcher.getHeight();
    }

    /** What the game leaves around each sprite, on each side. */
    private static int padding(int level) {
        //? >=1.21.11 {
        /*return 1 << level << Math.max(0, Math.min(4, anisotropyBit() - 1));
        *///?} else
        return 0;
    }

    //? >=1.21.11 {
    /*private static int anisotropyBit() {
        net.minecraft.client.Options options = net.minecraft.client.Minecraft.getInstance().options;
        return options.textureFiltering().get() != net.minecraft.client.TextureFilteringMethod.ANISOTROPIC ? 0
                : options.maxAnisotropyBit().get();
    }
    *///?}
}

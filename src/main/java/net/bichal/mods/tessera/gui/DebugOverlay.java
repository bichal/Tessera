package net.bichal.mods.tessera.gui;

import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compress.CompressedAtlases;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tessera's lines in the F3 screen: a summary (compression on or off, atlas
 * VRAM and savings, budget, GPU memory) and a per-atlas breakdown. Up to
 * 1.21.1 they are appended to F3's right column, the breakdown toggled with
 * F3+4. From 1.21.10 they are two debug screen entries,
 * {@code tessera:atlas_compression} (shown with F3 by default) and
 * {@code tessera:atlas_compression_breakdown}, toggled in vanilla's debug options.
 */
public final class DebugOverlay {

    private static final int GL_GPU_MEM_INFO_TOTAL_AVAILABLE_NVX = 0x9048;
    private static final int GL_GPU_MEM_INFO_CURRENT_AVAILABLE_NVX = 0x9049;
    private static final int GL_VBO_FREE_MEMORY_ATI = 0x87FC;

    private static final long HARDWARE_VRAM_REFRESH_INTERVAL_MS = 1000L;
    private static final Map<String, AtlasStats> perAtlasStats = new ConcurrentHashMap<>();
    private static final Map<String, AtlasStats> perBucketStats = new ConcurrentHashMap<>();
    public static boolean isCompressedAtlasActive = false;
    public static long bytesSavedByBC7 = 0;
    public static long totalCompressedAtlasBytes = 0;
    private static volatile String cachedHardwareVramUsage = "§7N/A (Driver Limited)§r";
    private static volatile long lastHardwareVramQueryMs = -1L;
    private static final long LINES_REFRESH_INTERVAL_MS = 1000L;
    /** Bumped whenever the stats change, so F3 shows a new value at once. */
    private static volatile int statsVersion;
    private static List<String> cachedSummary;
    private static List<String> cachedBreakdown = List.of();
    private static int cachedVersion;
    private static long cachedAtMs;

    private DebugOverlay() {
    }

    @SuppressWarnings("unused")
    public static synchronized void recordCompression(String atlasLocation, long savedBytes, long compressedBytes) {
        // Replace, not accumulate: an atlas holds exactly one compressed chain at a
        // time, so a reload or quality change must not add it twice. Totals move
        // by the delta only.
        AtlasStats previous = perAtlasStats.put(atlasLocation, new AtlasStats(savedBytes, compressedBytes));
        if (previous != null) {
            bytesSavedByBC7 -= previous.bytesSaved();
            totalCompressedAtlasBytes -= previous.compressedBytes();
        }
        isCompressedAtlasActive = true;
        bytesSavedByBC7 += savedBytes;
        totalCompressedAtlasBytes += compressedBytes;
        statsVersion++;
    }

    /**
     * Same accumulation as {@link #recordCompression}, scoped to a single
     * bucket within an atlas. Called once per non-empty bucket (up to 3x
     * per atlas) in addition to the atlas-wide call, so the two maps stay
     * consistent: summing a given atlas's entries in {@link #perBucketStats}
     * always equals its single entry in {@link #perAtlasStats}.
     */
    @SuppressWarnings("unused")
    public static void recordBucketCompression(String atlasLocation, String bucketName, long savedBytes, long compressedBytes) {
        String key = atlasLocation + "/" + bucketName;
        // Replace for the same reason as recordCompression.
        perBucketStats.put(key, new AtlasStats(savedBytes, compressedBytes));
        statsVersion++;
    }


    /** Called when vanilla re-uploads an atlas as RGBA (reload), until it is compressed again. */
    public static synchronized void resetAtlas(String atlasLocation) {
        AtlasStats removed = perAtlasStats.remove(atlasLocation);
        if (removed != null) {
            bytesSavedByBC7 -= removed.bytesSaved();
            totalCompressedAtlasBytes -= removed.compressedBytes();
        }
        isCompressedAtlasActive = !perAtlasStats.isEmpty();
        String prefix = atlasLocation + "/";
        perBucketStats.keySet().removeIf(key -> key.startsWith(prefix));
        statsVersion++;
    }

    /** Compression status, atlas VRAM (static atlases compressed, animated ones RGBA), budget and GPU memory. */
    public static List<String> summaryLines() {
        return Health.guard(Module.DEBUG, () -> {
            refreshLines();
            return cachedSummary;
        }, List.of());
    }

    /**
     * F3 asks for the lines every frame; they are rebuilt once a second (the GPU memory query's own
     * interval) or as soon as the compression stats change, not per frame.
     */
    private static void refreshLines() {
        long now = System.currentTimeMillis();
        int version = statsVersion;
        if (cachedSummary != null && version == cachedVersion && now - cachedAtMs < LINES_REFRESH_INTERVAL_MS) {
            return;
        }
        cachedSummary = List.copyOf(buildSummaryLines());
        List<String> breakdown = new ArrayList<>();
        appendPerAtlasBreakdown(breakdown);
        cachedBreakdown = List.copyOf(breakdown);
        cachedVersion = version;
        cachedAtMs = now;
    }

    private static List<String> buildSummaryLines() {
        List<String> lines = new ArrayList<>();
        lines.add("§d[Tessera]");

        int budgetTargetMB = VramBudgetEngine.getEffectiveBudgetMb();

        // Whether anything was compressed is what counts, not the platform: macOS takes BC1 for
        // opaque atlases, ARM GPUs take ASTC.
        if (!isCompressedAtlasActive || bytesSavedByBC7 <= 0) {
            lines.add("Compression: §cDISABLED§r");
        } else {
            lines.add("Compression: §aENABLED§r");

            double savedMB = bytesSavedByBC7 / (1024.0 * 1024.0);
            double compressedMB = totalCompressedAtlasBytes / (1024.0 * 1024.0);
            double originalMB = compressedMB + savedMB;
            double percentageSaved = originalMB > 0 ? (savedMB / originalMB) * 100.0 : 0;

            lines.add(String.format("Atlas VRAM: §b%.2f MB§r / §7%.2f MB§r (§a-%.1f%%§r)",
                    compressedMB, originalMB, percentageSaved));
            lines.add(String.format("Saved: §a%.2f MB§r", savedMB));
        }
        String filtering = net.bichal.mods.tessera.compress.TextureFiltering.description();
        String mipmaps = net.bichal.mods.tessera.atlas.SpriteMips.enabled()
                ? Config.get(Config.MIPMAP_FILTER).name().toLowerCase(java.util.Locale.ROOT) : null;
        if (filtering != null || mipmaps != null) {
            lines.add("Textures: §b" + (filtering == null ? "" : filtering) + (filtering != null && mipmaps != null ? "§r, §b" : "")
                    + (mipmaps == null ? "" : mipmaps + " mipmaps") + "§r");
        }
        String streaming = net.bichal.mods.tessera.compress.AtlasStreaming.description();
        if (streaming != null) {
            lines.add("Mip streaming: §b" + streaming + "§r");
        }
        List<Health.Failure> failures = Health.failures();
        if (!failures.isEmpty()) {
            lines.add("§cTurned off, see the settings: " + failures.stream().map(failure -> failure.module().key())
                    .collect(java.util.stream.Collectors.joining(", ")) + "§r");
        }
        long animatedBytes = CompressedAtlases.keptForAnimationsBytes();
        if (animatedBytes > 0) {
            lines.add(String.format("Animated atlases (RGBA): §7%.2f MB§r%s", animatedBytes / (1024.0 * 1024.0),
                    ModCompat.isKerriaLoaded() ? " §7(Kerria)§r" : ""));
        }
        long bankBytes = net.bichal.mods.tessera.compress.CompressedAnimationUploader.frameBankBytes();
        if (bankBytes > 0) {
            lines.add(String.format("Animation frame bank (GPU): §e%.0f MB§r", bankBytes / (1024.0 * 1024.0)));
        }
        lines.add("Encoder: " + (GpuPipeline.enabled() ? "§eGPU (everything, very experimental)§r"
                : GpuPipeline.failure() != null ? "CPU §c(the GPU could not: " + GpuPipeline.failure() + ")§r" : GpuCompression.overlayLabel()));
        long frameBytes = net.bichal.mods.tessera.compress.CompressedAnimationUploader.gpuAnimationBytes();
        if (frameBytes > 0) {
            lines.add(String.format("Animation frames (GPU): §e%.1f MB§r", frameBytes / (1024.0 * 1024.0)));
        }
        double usedMB = (VramBudgetEngine.totalResidentBytes() + bankBytes + frameBytes) / (1024.0 * 1024.0);
        lines.add(String.format("VRAM Budget: %s%.0f§r / %d MB §7(%s)§r",
                usedMB > budgetTargetMB ? "§c" : "§a", usedMB, budgetTargetMB, VramBudgetEngine.budgetSource()));
        lines.add("GPU VRAM: " + getHardwareVramUsage());
        return lines;
    }

    /** Savings per atlas, and per bucket within an atlas. */
    public static List<String> breakdownLines() {
        refreshLines();
        return cachedBreakdown;
    }

    // Shown while F3 is open (renamed from IN_F3 to IN_OVERLAY in 1.21.11). In a holder
    // class so DebugOverlay itself loads where that enum does not exist (the 1.21.10
    // build on 1.21.5 - 1.21.8).
    //? >=1.21.11 {
    /*private static final class F3 {
        static final net.minecraft.client.gui.components.debug.DebugScreenEntryStatus SHOWN =
                net.minecraft.client.gui.components.debug.DebugScreenEntryStatus.IN_OVERLAY;
    }
    *///?} else if >=1.21.10 {
    /*private static final class F3 {
        static final net.minecraft.client.gui.components.debug.DebugScreenEntryStatus SHOWN =
                net.minecraft.client.gui.components.debug.DebugScreenEntryStatus.IN_F3;
    }
    *///?}

    //? if >=1.21.10 {
    /*public static net.minecraft.client.gui.components.debug.DebugScreenEntryStatus shownStatus() {
        return F3.SHOWN;
    }
    *///?}

    //? if neoforge && >=1.21.10 {
    /*public static void registerDebugEntries(net.neoforged.neoforge.client.event.RegisterDebugEntriesEvent event) {
        var summary = net.bichal.mods.tessera.compat.TesseraCompat.id("atlas_compression");
        var breakdown = net.bichal.mods.tessera.compat.TesseraCompat.id("atlas_compression_breakdown");
        event.register(summary, (displayer, level, clientChunk, serverChunk) -> displayer.addToGroup(summary, summaryLines()));
        event.register(breakdown, (displayer, level, clientChunk, serverChunk) -> displayer.addToGroup(breakdown, breakdownLines()));
        event.includeInProfile(summary, net.minecraft.client.gui.components.debug.DebugScreenProfile.DEFAULT, F3.SHOWN);
    }
    *///?}

    //? if neoforge && <1.21.10 {
    @net.neoforged.fml.common.EventBusSubscriber(modid = net.bichal.mods.tessera.Tessera.MOD_ID,
            value = net.neoforged.api.distmarker.Dist.CLIENT)
    public static final class F3Text {

        private F3Text() {
        }

        @net.neoforged.bus.api.SubscribeEvent
        public static void onRenderDebugText(net.neoforged.neoforge.client.event.CustomizeGuiOverlayEvent.DebugText event) {
            if (!net.minecraft.client.Minecraft.getInstance().gui.getDebugOverlay().showDebugScreen()) {
                return;
            }
            addF3Lines(event.getRight());
        }
    }
    //?}

    //? if <1.21.10 {
    /** Appends Tessera's lines to F3's right column, after the GPU "... - Build" line when there is one. */
    public static void addF3Lines(List<String> rightList) {
        List<String> tesseraLines = new ArrayList<>();
        tesseraLines.add("");
        tesseraLines.addAll(summaryLines());
        if (isCompressedAtlasActive && bytesSavedByBC7 > 0 && Config.get(Config.SHOW_EXTENDED_DEBUG_BREAKDOWN)) {
            tesseraLines.addAll(breakdownLines());
        }
        int insertIndex = getIndex(rightList);
        if (insertIndex != -1 && insertIndex <= rightList.size()) {
            rightList.addAll(insertIndex, tesseraLines);
        } else {
            rightList.addAll(tesseraLines);
        }
    }
    //?}

    private static int getIndex(List<String> rightList) {
        for (int i = 0; i < rightList.size(); i++) {
            String line = rightList.get(i);
            // example "4.6.0 - Build 31.0.101.4502"
            if (line.contains(" - Build")) {
                return i + 1;
            }
        }
        return -1;
    }

    private static void appendPerAtlasBreakdown(List<String> rightList) {
        if (perAtlasStats.isEmpty()) {
            return;
        }

        rightList.add("");
        rightList.add("§7Per-atlas:§r");
        perAtlasStats.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue().bytesSaved(), a.getValue().bytesSaved()))
                .forEach(entry -> {
                    double atlasSavedMB = entry.getValue().bytesSaved() / (1024.0 * 1024.0);
                    rightList.add(String.format("§7%s: §a%.2f MB§r", entry.getKey(), atlasSavedMB));
                    appendBucketBreakdownFor(rightList, entry.getKey());
                });
    }

    /**
     * Appends the per-bucket lines (OPAQUE_BC1 / ALPHA_BC7 / DYNAMIC_RGBA8)
     * nested under a single atlas's line in the breakdown, when that atlas
     * has more than one bucket recorded -- a single-bucket atlas (e.g. one
     * with no alpha sprites at all) skips this since the atlas-level line
     * already says everything the bucket line would.
     */
    private static void appendBucketBreakdownFor(List<String> rightList, String atlasLocation) {
        String prefix = atlasLocation + "/";
        List<Map.Entry<String, AtlasStats>> bucketEntries = perBucketStats.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith(prefix))
                .sorted((a, b) -> Long.compare(b.getValue().bytesSaved(), a.getValue().bytesSaved()))
                .toList();

        if (bucketEntries.size() <= 1) {
            return;
        }

        for (Map.Entry<String, AtlasStats> bucketEntry : bucketEntries) {
            String bucketName = bucketEntry.getKey().substring(prefix.length());
            double bucketSavedMB = bucketEntry.getValue().bytesSaved() / (1024.0 * 1024.0);
            double bucketResidentMB = bucketEntry.getValue().compressedBytes() / (1024.0 * 1024.0);
            rightList.add(String.format("   §8%s: §a%.2f MB§r saved, §7%.2f MB§r resident",
                    bucketName, bucketSavedMB, bucketResidentMB));
        }
    }

    private static String getHardwareVramUsage() {
        long now = System.currentTimeMillis();
        if (now - lastHardwareVramQueryMs < HARDWARE_VRAM_REFRESH_INTERVAL_MS) {
            return cachedHardwareVramUsage;
        }
        lastHardwareVramQueryMs = now;
        cachedHardwareVramUsage = queryHardwareVramUsage();
        return cachedHardwareVramUsage;
    }

    private static String queryHardwareVramUsage() {
        try {
            var caps = GL.getCapabilities();

            if (caps.GL_NVX_gpu_memory_info) {
                int totalKb = GL11.glGetInteger(GL_GPU_MEM_INFO_TOTAL_AVAILABLE_NVX);
                int freeKb = GL11.glGetInteger(GL_GPU_MEM_INFO_CURRENT_AVAILABLE_NVX);
                int usedKb = totalKb - freeKb;
                return String.format("%dMB / %dMB", usedKb / 1024, totalKb / 1024);
            }

            if (caps.GL_ATI_meminfo) {
                int[] info = new int[4];
                GL11.glGetIntegerv(GL_VBO_FREE_MEMORY_ATI, info);
                return String.format("Free: %dMB", info[0] / 1024);
            }
        } catch (Throwable ignored) {

        }

        return "§7N/A (Driver Limited)§r";
    }

    public record AtlasStats(long bytesSaved, long compressedBytes) {
    }
}

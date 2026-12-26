package net.bichal.mods.tessera.gui;

import net.bichal.mods.tessera.atlas.SpriteMips;
import net.bichal.mods.tessera.compat.ModCompat;
import net.bichal.mods.tessera.compress.AtlasStreaming;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.CompressedAtlases;
import net.bichal.mods.tessera.compress.TextureFiltering;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.bichal.mods.tessera.compress.gpu.GpuPipeline;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.bichal.mods.tessera.vram.VramBudgetEngine;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Tessera's lines in the F3 screen: a summary (compression on or off, atlas
 * VRAM and savings, budget, GPU memory) and a per-atlas breakdown. Up to
 * 1.21.8 they are appended to F3's right column, the breakdown as
 * {@code showExtendedDebugBreakdown} says (on NeoForge up to 1.21.4, F3+4
 * toggles it). From 1.21.9 on they are two debug screen entries,
 * {@code tessera:atlas_compression} (shown with F3 by default) and
 * {@code tessera:atlas_compression_breakdown}, toggled in vanilla's debug options.
 */
public final class DebugOverlay {

    /** The first of the lines. */
    public static final String TITLE = "§d[Tessera]";

    private static final int GL_GPU_MEM_INFO_TOTAL_AVAILABLE_NVX = 0x9048;
    private static final int GL_GPU_MEM_INFO_CURRENT_AVAILABLE_NVX = 0x9049;
    private static final int GL_VBO_FREE_MEMORY_ATI = 0x87FC;

    private static final long HARDWARE_VRAM_REFRESH_INTERVAL_MS = 5000L;
    private static final Map<String, AtlasStats> perAtlasStats = new ConcurrentHashMap<>();
    public static boolean isCompressedAtlasActive = false;
    public static long bytesSavedByBC7 = 0;
    public static long totalCompressedAtlasBytes = 0;
    private static volatile String cachedHardwareVramUsage = "§7N/A (Driver Limited)§r";
    private static volatile String cachedPlainHardwareVram = "N/A";
    private static volatile long lastHardwareVramQueryMs = -1L;
    private static final long LINES_REFRESH_INTERVAL_MS = 1000L;
    /** Bumped whenever the stats change, so F3 shows a new value at once. */
    private static volatile int statsVersion;
    private static List<String> cachedSummary;
    private static List<String> cachedBreakdown;
    //? if >=26.4 {
    /*private static List<FactEntry> cachedFacts;
    private static List<FactEntry> cachedBreakdownFacts;
    private record FactEntry(String label, String value, String suffix) {}
    *///?}
    private static int cachedVersion;
    private static long cachedAtMs;

    private DebugOverlay() {
    }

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

    /** Called when vanilla re-uploads an atlas as RGBA (reload), until it is compressed again. */
    public static synchronized void resetAtlas(String atlasLocation) {
        AtlasStats removed = perAtlasStats.remove(atlasLocation);
        if (removed != null) {
            bytesSavedByBC7 -= removed.bytesSaved();
            totalCompressedAtlasBytes -= removed.compressedBytes();
        }
        isCompressedAtlasActive = !perAtlasStats.isEmpty();
        statsVersion++;
    }

    /** Compression status, atlas VRAM, budget and GPU memory. */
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
        cachedBreakdown = null;
        //? if >=26.4 {
        /*cachedFacts = null;
        cachedBreakdownFacts = null;
        *///?}
        cachedVersion = version;
        cachedAtMs = now;
    }

    //? if >=26.4 {
    /*// MC 26.4+ redesigned F3 HUD: structured DebugFact rows inside Tessera's titled DebugGroup card.
    public static void displaySummary(net.minecraft.client.gui.components.debug.DebugScreenDisplayer displayer,
                                      net.minecraft.client.gui.components.debug.DebugGroup group) {
        Health.guard(Module.DEBUG, () -> {
            refreshLines();
            if (cachedFacts == null) {
                cachedFacts = List.copyOf(buildFacts());
            }
            for (FactEntry entry : cachedFacts) {
                displayer.addFactToGroup(group, entry.label(), fact -> {
                    fact.value(entry.value());
                    if (!entry.suffix().isEmpty()) {
                        fact.text(entry.suffix());
                    }
                });
            }
        });
    }

    // MC 26.4+ redesigned F3 HUD: per-atlas VRAM savings card.
    public static void displayBreakdown(net.minecraft.client.gui.components.debug.DebugScreenDisplayer displayer,
                                        net.minecraft.client.gui.components.debug.DebugGroup group) {
        Health.guard(Module.DEBUG, () -> {
            refreshLines();
            if (cachedBreakdownFacts == null) {
                List<FactEntry> rows = new ArrayList<>();
                perAtlasStats.entrySet().stream()
                        .sorted((a, b) -> Long.compare(b.getValue().bytesSaved(), a.getValue().bytesSaved()))
                        .forEach(entry -> {
                            String shortName = entry.getKey();
                            int slash = shortName.lastIndexOf('/');
                            if (slash >= 0 && slash + 1 < shortName.length()) {
                                shortName = shortName.substring(slash + 1);
                            }
                            double savedMB = entry.getValue().bytesSaved() / (1024.0 * 1024.0);
                            double compressedMB = entry.getValue().compressedBytes() / (1024.0 * 1024.0);
                            rows.add(new FactEntry(shortName, String.format("%.2f MB", compressedMB),
                                    String.format(" (saved %.2f MB)", savedMB)));
                        });
                cachedBreakdownFacts = List.copyOf(rows);
            }
            for (FactEntry entry : cachedBreakdownFacts) {
                displayer.addFactToGroup(group, entry.label(), fact -> {
                    fact.value(entry.value());
                    if (!entry.suffix().isEmpty()) {
                        fact.text(entry.suffix());
                    }
                });
            }
        });
    }

    private static List<FactEntry> buildFacts() {
        List<FactEntry> facts = new ArrayList<>();
        if (!isCompressedAtlasActive) {
            facts.add(new FactEntry("Compression", "Disabled", ""));
        } else {
            double savedMB = bytesSavedByBC7 / (1024.0 * 1024.0);
            double compressedMB = totalCompressedAtlasBytes / (1024.0 * 1024.0);
            double originalMB = compressedMB + savedMB;
            double change = originalMB > 0 ? -savedMB / originalMB * 100.0 : 0;
            facts.add(new FactEntry("Atlas VRAM",
                    String.format("%.2f / %.2f MB", compressedMB, originalMB),
                    String.format(" (%+.1f%%)", change)));
        }
        String filtering = TextureFiltering.description();
        String mipmaps = SpriteMips.enabled()
                ? Config.get(Config.MIPMAP_FILTER).name().toLowerCase(Locale.ROOT) : null;
        if (filtering != null || mipmaps != null) {
            String tex = (filtering == null ? "" : filtering)
                    + (filtering != null && mipmaps != null ? ", " : "")
                    + (mipmaps == null ? "" : mipmaps + " mips");
            facts.add(new FactEntry("Textures", tex, ""));
        }
        String streaming = AtlasStreaming.description();
        if (streaming != null) {
            facts.add(new FactEntry("Mip streaming", streaming, ""));
        }
        long bankBytes = CompressedAnimationUploader.frameBankBytes();
        long frameBytes = CompressedAnimationUploader.gpuAnimationBytes();
        String encoder = GpuPipeline.enabled() ? "GPU"
                : GpuPipeline.failure() != null ? "CPU" : stripColors(GpuCompression.overlayLabel());
        String animSuffix = bankBytes > 0 ? String.format(" · %.0f MB bank", bankBytes / (1024.0 * 1024.0))
                : frameBytes > 0 ? String.format(" · %.1f MB anim", frameBytes / (1024.0 * 1024.0)) : "";
        facts.add(new FactEntry("Encoder", encoder, animSuffix));
        int budgetTargetMB = VramBudgetEngine.getEffectiveBudgetMb();
        double usedMB = (VramBudgetEngine.totalResidentBytes() + bankBytes + frameBytes) / (1024.0 * 1024.0);
        String gpuVram = getPlainHardwareVramUsage();
        String budgetSuffix = !"N/A".equals(gpuVram) ? " · GPU " + gpuVram : " (" + VramBudgetEngine.budgetSource() + ")";
        facts.add(new FactEntry("VRAM Budget", String.format("%.0f / %d MB", usedMB, budgetTargetMB), budgetSuffix));
        long animatedBytes = CompressedAtlases.keptForAnimationsBytes();
        if (animatedBytes > 0) {
            facts.add(new FactEntry("Animated RGBA", String.format("%.2f MB", animatedBytes / (1024.0 * 1024.0)),
                    ModCompat.isKerriaLoaded() ? " (Kerria)" : ""));
        }
        List<Health.Failure> failures = Health.failures();
        if (!failures.isEmpty()) {
            facts.add(new FactEntry("Turned off", failures.stream().map(f -> f.module().key()).collect(Collectors.joining(", ")), ""));
        }
        return facts;
    }

    private static String stripColors(String s) {
        return s == null ? "" : s.replaceAll("§.", "");
    }

    private static String getPlainHardwareVramUsage() {
        getHardwareVramUsage();
        return cachedPlainHardwareVram;
    }
    *///?}

    private static List<String> buildSummaryLines() {
        List<String> lines = new ArrayList<>();
        lines.add(TITLE);

        int budgetTargetMB = VramBudgetEngine.getEffectiveBudgetMb();

        // Whether anything was compressed is what counts, not the platform: macOS takes BC1 for
        // opaque atlases, ARM GPUs take ASTC.
        if (!isCompressedAtlasActive) {
            lines.add("Compression: §cDISABLED§r");
        } else {
            lines.add("Compression: §aENABLED§r");

            double savedMB = bytesSavedByBC7 / (1024.0 * 1024.0);
            double compressedMB = totalCompressedAtlasBytes / (1024.0 * 1024.0);
            double originalMB = compressedMB + savedMB;
            double change = originalMB > 0 ? -savedMB / originalMB * 100.0 : 0;

            lines.add(String.format("Atlas VRAM: §b%.2f MB§r / §7%.2f MB§r (%s%+.1f%%§r)",
                    compressedMB, originalMB, change > 0 ? "§c" : "§a", change));
            lines.add(String.format(savedMB < 0 ? "Extra: §c%.2f MB§r" : "Saved: §a%.2f MB§r", Math.abs(savedMB)));
        }
        String filtering = TextureFiltering.description();
        String mipmaps = SpriteMips.enabled()
                ? Config.get(Config.MIPMAP_FILTER).name().toLowerCase(Locale.ROOT) : null;
        if (filtering != null || mipmaps != null) {
            lines.add("Textures: §b" + (filtering == null ? "" : filtering) + (filtering != null && mipmaps != null ? "§r, §b" : "")
                    + (mipmaps == null ? "" : mipmaps + " mipmaps") + "§r");
        }
        String streaming = AtlasStreaming.description();
        if (streaming != null) {
            lines.add("Mip streaming: §b" + streaming + "§r");
        }
        List<Health.Failure> failures = Health.failures();
        if (!failures.isEmpty()) {
            lines.add("§cTurned off, see the settings: " + failures.stream().map(failure -> failure.module().key())
                    .collect(Collectors.joining(", ")) + "§r");
        }
        long animatedBytes = CompressedAtlases.keptForAnimationsBytes();
        if (animatedBytes > 0) {
            lines.add(String.format("Animated atlases (RGBA): §7%.2f MB§r%s", animatedBytes / (1024.0 * 1024.0),
                    ModCompat.isKerriaLoaded() ? " §7(Kerria)§r" : ""));
        }
        long bankBytes = CompressedAnimationUploader.frameBankBytes();
        if (bankBytes > 0) {
            lines.add(String.format("Animation frame bank (GPU): §e%.0f MB§r", bankBytes / (1024.0 * 1024.0)));
        }
        lines.add("Encoder: " + (GpuPipeline.enabled() ? "§eGPU (everything, very experimental)§r"
                : GpuPipeline.failure() != null ? "CPU §c(the GPU could not: " + GpuPipeline.failure() + ")§r" : GpuCompression.overlayLabel()));
        long frameBytes = CompressedAnimationUploader.gpuAnimationBytes();
        if (frameBytes > 0) {
            lines.add(String.format("Animation frames (GPU): §e%.1f MB§r", frameBytes / (1024.0 * 1024.0)));
        }
        double usedMB = (VramBudgetEngine.totalResidentBytes() + bankBytes + frameBytes) / (1024.0 * 1024.0);
        lines.add(String.format("VRAM Budget: %s%.0f§r / %d MB §7(%s)§r",
                usedMB > budgetTargetMB ? "§c" : "§a", usedMB, budgetTargetMB, VramBudgetEngine.budgetSource()));
        lines.add("GPU VRAM: " + getHardwareVramUsage());
        return lines;
    }

    /** Sort and format the individual atlases only if the player asks for them. */
    public static List<String> breakdownLines() {
        return Health.guard(Module.DEBUG, () -> {
            refreshLines();
            if (cachedBreakdown == null) {
                List<String> breakdown = new ArrayList<>();
                appendPerAtlasBreakdown(breakdown);
                cachedBreakdown = List.copyOf(breakdown);
            }
            return cachedBreakdown;
        }, List.of());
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

    //? if <1.21.11 {
    /** Appends Tessera's lines to F3's right column, after the GPU "... - Build" line when there is one. */
    public static void addF3Lines(List<String> rightList) {
        List<String> tesseraLines = new ArrayList<>();
        tesseraLines.add("");
        tesseraLines.addAll(summaryLines());
        if (isCompressedAtlasActive && Config.get(Config.SHOW_EXTENDED_DEBUG_BREAKDOWN)) {
            tesseraLines.addAll(breakdownLines());
        }
        int insertIndex = getIndex(rightList);
        if (insertIndex != -1 && insertIndex <= rightList.size()) {
            rightList.addAll(insertIndex, tesseraLines);
        } else {
            rightList.addAll(tesseraLines);
        }
    }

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
    //?}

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
                });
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
                String formatted = String.format("%dMB / %dMB", usedKb / 1024, totalKb / 1024);
                cachedPlainHardwareVram = formatted;
                return formatted;
            }

            if (caps.GL_ATI_meminfo) {
                int[] info = new int[4];
                GL11.glGetIntegerv(GL_VBO_FREE_MEMORY_ATI, info);
                String formatted = String.format("Free: %dMB", info[0] / 1024);
                cachedPlainHardwareVram = formatted;
                return formatted;
            }
        } catch (Throwable ignored) {

        }

        cachedPlainHardwareVram = "N/A";
        return "§7N/A (Driver Limited)§r";
    }

    public record AtlasStats(long bytesSaved, long compressedBytes) {
    }
}

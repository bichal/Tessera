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
import java.util.stream.Stream;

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
            display(displayer, group, cachedFacts);
        });
    }

    // MC 26.4+ redesigned F3 HUD: per-atlas VRAM savings card.
    public static void displayBreakdown(net.minecraft.client.gui.components.debug.DebugScreenDisplayer displayer,
                                        net.minecraft.client.gui.components.debug.DebugGroup group) {
        Health.guard(Module.DEBUG, () -> {
            refreshLines();
            if (cachedBreakdownFacts == null) {
                cachedBreakdownFacts = atlases().map(entry -> new FactEntry(shortName(entry.getKey()),
                        String.format(Locale.ROOT, "%.2f MB", megabytes(entry.getValue().compressedBytes())),
                        String.format(Locale.ROOT, " (saved %.2f MB)", megabytes(entry.getValue().bytesSaved())))).toList();
            }
            display(displayer, group, cachedBreakdownFacts);
        });
    }

    private static void display(net.minecraft.client.gui.components.debug.DebugScreenDisplayer displayer,
                                net.minecraft.client.gui.components.debug.DebugGroup group, List<FactEntry> facts) {
        for (FactEntry entry : facts) {
            displayer.addFactToGroup(group, entry.label(), fact -> {
                fact.value(entry.value());
                if (!entry.suffix().isEmpty()) {
                    fact.text(entry.suffix());
                }
            });
        }
    }

    private static List<FactEntry> buildFacts() {
        List<FactEntry> facts = new ArrayList<>();
        Status now = Status.now();
        if (now.active) {
            facts.add(new FactEntry("Atlas VRAM", String.format(Locale.ROOT, "%.2f / %.2f MB", now.atlases, now.before), String.format(Locale.ROOT, " (%+.1f%%)", now.change)));
        } else {
            facts.add(new FactEntry("Compression", "Disabled", ""));
        }
        if (now.filtering != null || now.mipmaps != null) {
            facts.add(new FactEntry("Textures", now.filtering == null ? now.mipmaps + " mips"
                    : now.mipmaps == null ? now.filtering : now.filtering + ", " + now.mipmaps + " mips", ""));
        }
        if (now.streaming != null) {
            facts.add(new FactEntry("Mip streaming", now.streaming, ""));
        }
        facts.add(new FactEntry("Encoder", GpuPipeline.enabled() ? "GPU"
                : GpuPipeline.failure() != null ? "CPU" : GpuCompression.overlayLabel().replaceAll("§.", ""),
                now.bank > 0 ? String.format(Locale.ROOT, " · %.0f MB bank", now.bank) : now.frames > 0 ? String.format(Locale.ROOT, " · %.1f MB anim", now.frames) : ""));
        getHardwareVramUsage();
        facts.add(new FactEntry("VRAM Budget", String.format(Locale.ROOT, "%.0f / %d MB", now.used, now.budget),
                "N/A".equals(cachedPlainHardwareVram) ? " (" + VramBudgetEngine.budgetSource() + ")" : " · GPU " + cachedPlainHardwareVram));
        if (now.uncompressed > 0) {
            facts.add(new FactEntry("Animated RGBA", String.format(Locale.ROOT, "%.2f MB", now.uncompressed), ModCompat.isKerriaLoaded() ? " (Kerria)" : ""));
        }
        if (!now.failed.isEmpty()) {
            facts.add(new FactEntry("Turned off", now.failed, ""));
        }
        return facts;
    }

    *///?}

    /**
     * What there is to say, for either way of writing it. In MB.
     *
     * @param atlases      what they take, and {@code before} what they would without Tessera
     * @param change       between the two, in percent
     * @param filtering    null without; so {@code mipmaps} and {@code streaming}
     * @param uncompressed atlases kept as they are for their animations
     * @param bank         frames of animations that are copied on the GPU, and {@code frames} those that are drawn there
     * @param failed       parts of Tessera that are turned off, or an empty text
     */
    private record Status(boolean active, double atlases, double before, double change, String filtering, String mipmaps, String streaming,
                          double uncompressed, double bank, double frames, double used, int budget, String failed) {

        static Status now() {
            double atlases = megabytes(totalCompressedAtlasBytes), saved = megabytes(bytesSavedByBC7), before = atlases + saved;
            long bank = CompressedAnimationUploader.frameBankBytes(), frames = CompressedAnimationUploader.gpuAnimationBytes();
            return new Status(isCompressedAtlasActive, atlases, before, before > 0 ? -saved / before * 100.0 : 0, TextureFiltering.description(),
                    SpriteMips.enabled() ? Config.get(Config.MIPMAP_FILTER).name().toLowerCase(Locale.ROOT) : null, AtlasStreaming.description(),
                    megabytes(CompressedAtlases.keptForAnimationsBytes()), megabytes(bank), megabytes(frames),
                    megabytes(VramBudgetEngine.totalResidentBytes() + bank + frames), VramBudgetEngine.getEffectiveBudgetMb(),
                    Health.off());
        }
    }

    private static double megabytes(long bytes) {
        return bytes / (1024.0 * 1024.0);
    }

    /** The one that saves most comes first. */
    private static Stream<Map.Entry<String, AtlasStats>> atlases() {
        return perAtlasStats.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().bytesSaved(), a.getValue().bytesSaved()));
    }

    private static List<String> buildSummaryLines() {
        List<String> lines = new ArrayList<>();
        lines.add(TITLE);
        Status now = Status.now();
        // Whether anything was compressed is what counts, not the platform: macOS takes BC1 for
        // opaque atlases, ARM GPUs take ASTC.
        if (now.active) {
            double saved = now.before - now.atlases;
            lines.add("Compression: §aENABLED§r");
            lines.add(String.format(Locale.ROOT, "Atlas VRAM: §b%.2f MB§r / §7%.2f MB§r (%s%+.1f%%§r)",
                    now.atlases, now.before, now.change > 0 ? "§c" : "§a", now.change));
            lines.add(String.format(Locale.ROOT, saved < 0 ? "Extra: §c%.2f MB§r" : "Saved: §a%.2f MB§r", Math.abs(saved)));
        } else {
            lines.add("Compression: §cDISABLED§r");
        }
        if (now.filtering != null || now.mipmaps != null) {
            lines.add("Textures: §b" + (now.filtering == null ? now.mipmaps + " mipmaps"
                    : now.mipmaps == null ? now.filtering : now.filtering + "§r, §b" + now.mipmaps + " mipmaps") + "§r");
        }
        if (now.streaming != null) {
            lines.add("Mip streaming: §b" + now.streaming + "§r");
        }
        if (!now.failed.isEmpty()) {
            lines.add("§cTurned off, see the settings: " + now.failed + "§r");
        }
        if (now.uncompressed > 0) {
            lines.add(String.format(Locale.ROOT, "Animated atlases (RGBA): §7%.2f MB§r%s", now.uncompressed, ModCompat.isKerriaLoaded() ? " §7(Kerria)§r" : ""));
        }
        if (now.bank > 0) {
            lines.add(String.format(Locale.ROOT, "Animation frame bank (GPU): §e%.0f MB§r", now.bank));
        }
        lines.add("Encoder: " + (GpuPipeline.enabled() ? "§eGPU (everything, very experimental)§r"
                : GpuPipeline.failure() != null ? "CPU §c(the GPU could not: " + GpuPipeline.failure() + ")§r" : GpuCompression.overlayLabel()));
        if (now.frames > 0) {
            lines.add(String.format(Locale.ROOT, "Animation frames (GPU): §e%.1f MB§r", now.frames));
        }
        lines.add(String.format(Locale.ROOT, "VRAM Budget: %s%.0f§r / %d MB §7(%s)§r",
                now.used > now.budget ? "§c" : "§a", now.used, now.budget, VramBudgetEngine.budgetSource()));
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
        atlases().forEach(entry -> rightList.add(String.format(Locale.ROOT, "§7%s: §a%.2f MB§r", shortName(entry.getKey()), megabytes(entry.getValue().bytesSaved()))));
    }

    /** Without its folders: the whole one reaches into F3's other column. */
    private static String shortName(String atlas) {
        return atlas.substring(atlas.lastIndexOf('/') + 1);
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
                String formatted = String.format(Locale.ROOT, "%dMB / %dMB", usedKb / 1024, totalKb / 1024);
                cachedPlainHardwareVram = formatted;
                return formatted;
            }

            if (caps.GL_ATI_meminfo) {
                int[] info = new int[4];
                GL11.glGetIntegerv(GL_VBO_FREE_MEMORY_ATI, info);
                String formatted = String.format(Locale.ROOT, "Free: %dMB", info[0] / 1024);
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

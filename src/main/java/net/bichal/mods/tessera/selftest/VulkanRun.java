package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.CompressedAtlases;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Without OpenGL no texture can be read back here: the block atlas has to be compressed, and after a reload the same
 * atlases have to be again, in the same formats.
 */
final class VulkanRun implements TesseraSelfTest.Run {

    private static final int SETTLE_TICKS = 400, GIVE_UP_TICKS = 6000;

    private final List<String> lines = new ArrayList<>();
    private TreeSet<String> before;
    private int seenRegistrations = -1, registrationsBefore, lastChange, reloaded;

    @Override
    public void tick(Minecraft mc, int tick) {
        if (CompressedAtlases.registrations() != seenRegistrations || CompressedAnimationUploader.pendingUpgrades() > 0 || TesseraCompat.isLoading()) {
            seenRegistrations = CompressedAtlases.registrations();
            lastChange = tick;
        }
        boolean settled = tick - lastChange >= SETTLE_TICKS;
        if (!settled && tick - reloaded < GIVE_UP_TICKS) {
            return;
        }
        TreeSet<String> atlases = new TreeSet<>();
        CompressedAtlases.all().forEach((atlas, target) -> atlases.add(atlas.location() + " " + target));
        lines.add((before == null ? "at first: " : "after a reload: ") + atlases.size() + " atlases compressed"
                + (settled ? "" : ", NOT done after " + GIVE_UP_TICKS + " ticks"));
        atlases.forEach(atlas -> lines.add("  " + atlas));
        boolean pass = settled && CompressedAtlases.all().keySet().stream().anyMatch(AtlasCheck::isBlocks);
        if (before == null && pass) {
            before = atlases;
            reloaded = lastChange = tick;
            registrationsBefore = seenRegistrations;
            mc.reloadResourcePacks();
            return;
        }
        boolean again = before != null && CompressedAtlases.registrations() - registrationsBefore >= before.size();
        TesseraSelfTest.finish(mc, " (Vulkan)", pass && again && atlases.equals(before), lines);
    }
}

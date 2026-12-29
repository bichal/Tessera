package net.bichal.mods.tessera.selftest;

import net.bichal.mods.celeris.client.ClientGame;
import net.bichal.mods.celeris.health.Failsafe;
import net.bichal.mods.tessera.compress.AtlasShaders;
import net.bichal.mods.tessera.compress.CompressedAnimationUploader;
import net.bichal.mods.tessera.compress.CompressedAtlases;
import net.bichal.mods.tessera.compress.EntityMipmaps;
import net.bichal.mods.tessera.compress.LooseTextures;
import net.bichal.mods.tessera.compress.ShaderAnimations;
import net.bichal.mods.tessera.config.Config;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * With Vulkan: the block atlas has to be compressed, and after a reload the same atlases have to be again, in the same
 * formats. With {@code compressLooseTextures}, those textures are read back and compared with their files.
 */
final class VulkanRun implements TesseraSelfTest.Run {

    private static final int SETTLE_TICKS = 400, GIVE_UP_TICKS = 6000;

    private final List<String> lines = new ArrayList<>();
    private final LooseTexturesCheck loose = Config.get(Config.COMPRESS_LOOSE_TEXTURES) ? new LooseTexturesCheck() : null;
    private boolean loaded, asked;
    private TreeSet<String> before;
    private int seenRegistrations = -1, registrationsBefore, lastChange, reloaded;

    @Override
    public void tick(Minecraft mc, int tick) {
        if (loose != null && !loaded && !ClientGame.isLoading()) {
            loose.load(mc);
            loaded = true;
        }
        if (loose != null && !LooseTextures.idle() || CompressedAtlases.registrations() != seenRegistrations || CompressedAnimationUploader.pendingUpgrades() > 0 || ClientGame.isLoading()) {
            seenRegistrations = CompressedAtlases.registrations();
            lastChange = tick;
        }
        boolean settled = tick - lastChange >= SETTLE_TICKS;
        if (!settled && tick - reloaded < GIVE_UP_TICKS) {
            return;
        }
        if (loose != null) {
            if (!asked) {
                loose.ask();
                asked = true;
            }
            if (!loose.answered() && tick - reloaded < GIVE_UP_TICKS + 200) {
                return;
            }
        }
        TreeSet<String> atlases = new TreeSet<>();
        CompressedAtlases.all().forEach((atlas, target) -> atlases.add(atlas.location() + " " + target));
        lines.add((before == null ? "at first: " : "after a reload: ") + atlases.size() + " atlases compressed"
                + (settled ? "" : ", NOT done after " + GIVE_UP_TICKS + " ticks"));
        atlases.forEach(atlas -> lines.add("  " + atlas));
        boolean pass = settled && CompressedAtlases.all().keySet().stream().anyMatch(AtlasCheck::isBlocks);
        if (AtlasShaders.possibleHere() && (Config.get(Config.SPLIT_ANIMATIONS) || Config.get(Config.ANIMATIONS_IN_SHADER))) {
            boolean played = CompressedAtlases.all().keySet().stream().anyMatch(ShaderAnimations::plays);
            lines.add("animations played by the shaders: " + (played ? "yes" : "NO"));
            pass &= played;
        }
        pass &= loose == null || loose.compare(lines);
        if (EntityMipmaps.wanted()) {
            lines.add("entity textures given mip levels: " + EntityMipmaps.made() + (EntityMipmaps.made() > 0 ? "" : ", NOT enough"));
            pass &= EntityMipmaps.made() > 0;
        }
        List<Failsafe.Failure<Module>> failures = Health.failures();
        failures.forEach(failure -> lines.add("turned off: " + failure.part() + ", " + failure.why()));
        pass &= failures.isEmpty();
        asked = false;
        if (before == null && pass) {
            before = atlases;
            reloaded = lastChange = tick;
            registrationsBefore = seenRegistrations;
            mc.reloadResourcePacks();
            return;
        }
        boolean again = before != null && CompressedAtlases.registrations() - registrationsBefore >= before.size();
        TesseraSelfTest.finish(mc, " (Vulkan)", MixinCheck.run(lines) && pass && again && atlases.equals(before), lines);
    }
}

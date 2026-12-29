package net.bichal.mods.tessera.client;

import net.bichal.mods.celeris.health.Failsafe;
import net.bichal.mods.tessera.compat.GameVersions;
import net.bichal.mods.tessera.health.Health;
import net.bichal.mods.tessera.health.Module;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static net.bichal.mods.tessera.client.TesseraConfigScreen.text;

/** Why an option cannot be changed as things are, and what it counts as meanwhile, whatever it says. */
record Lock(Component reason, boolean on, Kind kind) {

    enum Kind {
        AS_THINGS_ARE, OTHER_MOD, SYSTEM, VERSION, FAILED
    }

    static Lock on(Component reason) {
        return new Lock(reason, true, Kind.AS_THINGS_ARE);
    }

    static Lock off(Component reason) {
        return new Lock(reason, false, Kind.AS_THINGS_ARE);
    }

    /** The driver, the operating system or the files that are there cannot. */
    static Lock system(Component reason) {
        return new Lock(reason, false, Kind.SYSTEM);
    }

    /** @param key of a message with room for the mod's name */
    static Lock otherMod(String key, String mod) {
        return new Lock(text(key, mod), false, Kind.OTHER_MOD);
    }

    /** The first of these that locks, when asked; null if none does. */
    @SafeVarargs
    static Supplier<Lock> first(Supplier<Lock>... locks) {
        return () -> Stream.of(locks).map(Supplier::get).filter(Objects::nonNull).findFirst().orElse(null);
    }

    /** Null where the feature works; elsewhere, on which versions it does. */
    static Lock version(GameVersions.Feature feature) {
        return feature.worksHere() ? null : new Lock(Component.empty()
                .append(line("incompatible", GameVersions.running(), ChatFormatting.RED)).append("\n")
                .append(line("compatible", feature.worksOn(), ChatFormatting.GREEN)).append("\n")
                .append(line("excluded", feature.doesNotWorkOn(), ChatFormatting.RED)), false, Kind.VERSION);
    }

    static Lock failed(Failsafe.Failure<Module> failure) {
        return new Lock(Component.empty()
                .append(text("failed", ProblemsScreen.module(failure)).withStyle(ChatFormatting.RED)).append("\n")
                .append(ProblemsScreen.why(failure).copy().withStyle(ChatFormatting.GRAY)).append("\n")
                .append(text("failed.fix").withStyle(ChatFormatting.GOLD)), false, Kind.FAILED);
    }

    private static Component line(String key, String versions, ChatFormatting colour) {
        return text("version." + key, versions).withStyle(colour);
    }
}

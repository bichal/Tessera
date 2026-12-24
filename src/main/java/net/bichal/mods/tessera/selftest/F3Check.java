package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.ModCompat;
//? if >=1.21.10 {
/*import net.bichal.mods.tessera.compat.TesseraCompat;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenProfile;
*///?}
//? if >=26.4 {
/*import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.resources.ResourceKey;
*///?}
//? if <1.21.11 {
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.DebugScreenOverlay;

import java.lang.reflect.Method;
//?}
import java.util.Arrays;
import java.util.List;

/** Whether F3 has Tessera's lines: they get there in another way from Minecraft 1.21.9 on, and one build runs on both sides of that. */
final class F3Check {

    private F3Check() {
    }

    static boolean run(List<String> out) {
        boolean there;
        try {
            there = shown();
        } catch (ReflectiveOperationException e) {
            String mod = ModCompat.worldMod();
            Throwable cause = e.getCause();
            boolean theirs = mod != null && cause != null && Arrays.stream(cause.getStackTrace())
                    .takeWhile(at -> !at.getClassName().equals(F3Check.class.getName()))
                    .noneMatch(at -> at.getClassName().startsWith("net.bichal."));
            out.add("F3 could not be asked: " + (cause != null ? cause : e) + (theirs ? " (" + mod + "'s lines need a world)" : ""));
            return theirs;
        }
        out.add("F3 " + (there ? "shows" : "does NOT show") + " Tessera's lines");
        return there;
    }

    private static boolean shown() throws ReflectiveOperationException {
        //? if >=26.4 {
        /*var summary = ResourceKey.create(ClientRegistries.DEBUG_SCREEN_ENTRY, TesseraCompat.id("atlas_compression"));
        return DebugScreenEntries.PROFILES.get(DebugScreenProfile.DEFAULT).containsKey(summary)
                && BuiltInClientRegistries.DEBUG_SCREEN_ENTRY.containsKey(summary)
                && BuiltInClientRegistries.DEBUG_SCREEN_ENTRY.containsKey(TesseraCompat.id("atlas_compression_breakdown"));
        *///?} else if >=1.21.10 {
        /*try {
            return DebugScreenEntries.PROFILES.get(DebugScreenProfile.DEFAULT).containsKey(TesseraCompat.id("atlas_compression"))
                    && DebugScreenEntries.getEntry(TesseraCompat.id("atlas_compression")) != null
                    && DebugScreenEntries.getEntry(TesseraCompat.id("atlas_compression_breakdown")) != null;
        } catch (NoClassDefFoundError before) {
            //? if >=1.21.11
            throw before;
        }
        *///?}
        //? if <1.21.11
        return inTheRightColumn();
    }

    //? if <1.21.11 {
    private static boolean inTheRightColumn() throws ReflectiveOperationException {
        Minecraft mc = Minecraft.getInstance();
        var reduced = mc.options.reducedDebugInfo();
        boolean before = reduced.get();
        reduced.set(true); // the rest is about what the player looks at, and there is no world
        try {
            //? >=1.20.2 {
            DebugScreenOverlay overlay = mc.gui.getDebugOverlay();
            //?} else
            /*DebugScreenOverlay overlay = new DebugScreenOverlay(mc);*/ // the one there is cannot be reached
            List<?> lines = (List<?>) rightColumn().invoke(overlay);
            return lines.contains(DebugOverlay.TITLE);
        } finally {
            reduced.set(before);
        }
    }

    private static Method rightColumn() throws NoSuchMethodException {
        List<String> names = List.of("getSystemInformation", "method_1839", "m_94078_"); // the last two on Fabric and Forge
        for (Method method : DebugScreenOverlay.class.getDeclaredMethods()) {
            if (names.contains(method.getName())) {
                method.setAccessible(true);
                return method;
            }
        }
        throw new NoSuchMethodException("DebugScreenOverlay.getSystemInformation");
    }
    //?}
}

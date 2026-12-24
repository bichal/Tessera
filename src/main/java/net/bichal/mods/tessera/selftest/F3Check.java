package net.bichal.mods.tessera.selftest;

//? if >=1.21.10 {
/*import net.bichal.mods.tessera.compat.TesseraCompat;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.components.debug.DebugScreenProfile;
*///?}
//? if <1.21.11 {
import net.bichal.mods.tessera.gui.DebugOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.DebugScreenOverlay;

import java.lang.reflect.Method;
//?}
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
            out.add("F3 could not be asked: " + e);
            return false;
        }
        out.add("F3 " + (there ? "shows" : "does NOT show") + " Tessera's lines");
        return there;
    }

    private static boolean shown() throws ReflectiveOperationException {
        //? if >=1.21.10 {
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
            List<?> lines = (List<?>) rightColumn().invoke(mc.gui.getDebugOverlay());
            return lines.contains(DebugOverlay.TITLE);
        } finally {
            reduced.set(before);
        }
    }

    private static Method rightColumn() throws NoSuchMethodException {
        Method method;
        try {
            method = DebugScreenOverlay.class.getDeclaredMethod("getSystemInformation");
        } catch (NoSuchMethodException onFabric) {
            method = DebugScreenOverlay.class.getDeclaredMethod("method_1839");
        }
        method.setAccessible(true);
        return method;
    }
    //?}
}

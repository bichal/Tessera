package net.bichal.mods.tessera.selftest;

import net.bichal.mods.tessera.compat.OptionalMixins;

import java.util.List;
import java.util.TreeSet;

/**
 * Loads every class of the game that Tessera changes, so that all of its mixins are applied: most of them are of the world, which the
 * self-test does not open, and a file is for versions it was not compiled with. One that does not fit would crash the game there.
 */
final class MixinCheck {

    private MixinCheck() {
    }

    static boolean run(List<String> out) {
        int loaded = 0, wrong = 0;
        for (String target : new TreeSet<>(OptionalMixins.targets())) {
            try {
                Class.forName(target.replace('/', '.'), false, MixinCheck.class.getClassLoader());
                loaded++;
            } catch (ClassNotFoundException e) {
                // of another version, or of a mod that is not there
            } catch (Throwable e) {
                Throwable cause = e;
                while (cause.getCause() != null) {
                    cause = cause.getCause();
                }
                wrong++;
                out.add("  " + target + ": " + cause.getMessage());
            }
        }
        out.add(loaded + " classes with mixins loaded, " + wrong + " wrong" + (wrong == 0 && loaded > 0 ? "" : " (NOT all of them fit)"));
        return wrong == 0 && loaded > 0;
    }
}

package net.bichal.mods.tessera.health;

import net.bichal.mods.celeris.client.ClientGame;
import net.bichal.mods.celeris.health.Failsafe;
import net.bichal.mods.celeris.settings.Setting;
import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.minecraft.client.Minecraft;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Keeps what does not work from taking the game with it ({@link Failsafe}): each {@link Module} is tried before it is used
 * ({@link HealthChecks}), and turned off the first time it fails, or when it crashed the game the last time. Then the game loads its
 * textures again without it. The settings screen says so, and can turn it on again.
 */
public final class Health {

    private static final Failsafe<Module> SAFE = new Failsafe<>("tessera", "Tessera", "net.bichal.mods.tessera.",
            "net.bichal.mods.tessera.health.", Module.class);

    private Health() {
    }

    /** What a setting counts as because its module has failed, or null. Any thread, often. */
    public static <T> T override(Setting<T> setting) {
        return SAFE.override(setting);
    }

    /** Why a setting has nothing to do, or null. */
    public static Failsafe.Failure<Module> failure(Setting<?> setting) {
        for (Failsafe.Failure<Module> failure : SAFE.failures()) {
            if (failure.part().has(setting)) {
                return failure;
            }
        }
        return null;
    }

    public static List<Failsafe.Failure<Module>> failures() {
        return SAFE.failures();
    }

    /** What is off, for a log: such as "gpu, streaming". */
    public static String off() {
        return failures().stream().map(failure -> failure.part().key()).collect(Collectors.joining(", "));
    }

    /** The module a class belongs to, by its name without packages, or null. */
    static Module owner(String simpleClassName) {
        return SAFE.owner(simpleClassName);
    }

    /** The module that the stack of a crash report is in, or null. */
    static Module blame(String report) {
        return SAFE.blame(report);
    }

    /** Whether a module can be used: its first use tries it. Any thread. */
    public static boolean ok(Module module) {
        return SAFE.ok(module);
    }

    /** Whether it has failed, without trying it. */
    public static boolean failed(Module module) {
        return SAFE.failed(module);
    }

    /** Something threw while a module worked: turns off the one whose code it was, and has the textures loaded again without it. Any thread. */
    public static void fail(Module module, String why, Throwable cause) {
        SAFE.fail(module, why, cause);
    }

    /** A module has given up, and has already left its work to something else. Any thread. */
    public static void report(Module module, String why, Throwable cause) {
        SAFE.report(module, why, cause);
    }

    /** -Dtessera.health.break=...: {@code GLSL} spoils the shaders, for one. */
    public static boolean breaks(String what) {
        return SAFE.breaks(what);
    }

    /** -Dtessera.health.trust=WORLD: not tried first, to measure it with a driver that draws nothing. */
    public static boolean trusts(Module module) {
        return SAFE.trusts(module);
    }

    /** What has to be done whether a module is on or not, as forgetting what it had. */
    public static void always(Module module, Failsafe.Task task) {
        SAFE.always(module, task);
    }

    /** Runs what belongs to a module, if it is on; false when it is not, or is not any more. */
    public static boolean guard(Module module, Failsafe.Task task) {
        return SAFE.guard(module, task);
    }

    /** What a module says, or {@code otherwise} when it is off or fails. */
    public static <T> T guard(Module module, Supplier<T> task, T otherwise) {
        return SAFE.guard(module, task, otherwise);
    }

    /** Tries every module, in the background, before most are needed; the cache once its folder is known. */
    public static void tryAll() {
        SAFE.tryAll(Module.CACHE);
    }

    /** As the game starts. */
    public static void start() {
        SAFE.start();
    }

    /** Once per client tick: loads the textures again, without what has failed since. */
    public static void tick() {
        if (SAFE.changed() && !ClientGame.isLoading()) {
            SAFE.taken();
            LoggerFactory.getLogger("Tessera/Health").info("Loading the textures again; turned off: {}", off());
            GpuCompression.refresh();
            Minecraft.getInstance().reloadResourcePacks();
        }
    }

    /** The player wants it back: tries it again, and says whether it is on. Render thread. */
    public static boolean retry(Module module) {
        return SAFE.retry(module, () -> {
            if (module == Module.GPU) {
                GpuCompression.forget();
            } else if (module == Module.CACHE) {
                AtlasChains.invalidateCache();
            }
        });
    }
}

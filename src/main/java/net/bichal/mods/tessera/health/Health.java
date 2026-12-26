package net.bichal.mods.tessera.health;

import net.bichal.mods.tessera.atlas.AtlasChains;
import net.bichal.mods.tessera.compat.Platform;
import net.bichal.mods.tessera.compat.TesseraCompat;
import net.bichal.mods.tessera.compress.gpu.GpuCompression;
import net.bichal.mods.tessera.config.Setting;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.Supplier;

/**
 * Keeps what does not work from taking the game with it. Each {@link Module} is tried before it is used
 * ({@link HealthChecks}), and runs guarded: the first time it fails it is turned off, its settings count as off whatever they
 * say, and the game loads its textures again without it. One that crashed the game the last time, by its report, starts turned
 * off ({@link CrashReports}). The settings screen says so, and can turn it on again.
 */
public final class Health {

    private static final Logger LOGGER = LoggerFactory.getLogger("Tessera/Health");

    /**
     * @param why     for the player, in English: what an exception says, or what a test found
     * @param crashed whether it was the last run that failed
     */
    public record Failure(Module module, String why, boolean crashed) {
    }

    public interface Task {
        void run() throws Exception;
    }

    private static final Map<Module, Failure> FAILED = new ConcurrentHashMap<>();
    private static final Set<Module> TRIED = ConcurrentHashMap.newKeySet();
    /** Lock-free fast-path state per Module ordinal: 0 = untested, 1 = ok, 2 = failed. */
    private static final AtomicIntegerArray FAST_STATE = new AtomicIntegerArray(Module.values().length);
    /** -Dtessera.health.fail=SHADERS,STREAMING: these fail their test, to see what happens then. */
    private static final List<String> TO_FAIL = Arrays.asList(System.getProperty("tessera.health.fail", "").split(","));
    private static final String BREAK_PROP = System.getProperty("tessera.health.break", "");
    private static final boolean HAS_BREAKS = !BREAK_PROP.isEmpty();
    /** -Dtessera.health.break=ANIMATIONS: these throw after a while, as something that stops working does; GLSL spoils the shaders. */
    private static final List<String> TO_BREAK = HAS_BREAKS ? Arrays.asList(BREAK_PROP.split(",")) : List.of();
    /** -Dtessera.health.trust=WORLD: these are not tried first, to measure them with a driver that draws nothing. */
    private static final List<String> TO_TRUST = Arrays.asList(System.getProperty("tessera.health.trust", "").split(","));
    private static final AtomicInteger USES = new AtomicInteger();
    private static volatile boolean reload;

    private Health() {
    }

    // ---- what is off ----

    /** What a setting counts as because its module has failed, or null. Any thread, often. */
    @SuppressWarnings("unchecked")
    public static <T> T override(Setting<T> setting) {
        if (FAILED.isEmpty()) {
            return null;
        }
        for (Module module : FAILED.keySet()) {
            Object value = module.off().get(setting);
            if (value != null) {
                return (T) value;
            }
        }
        return null;
    }

    /** Why a setting has nothing to do, or null. */
    public static Failure failure(Setting<?> setting) {
        for (Failure failure : FAILED.values()) {
            if (failure.module().has(setting)) {
                return failure;
            }
        }
        return null;
    }

    public static List<Failure> failures() {
        return FAILED.values().stream().sorted(Comparator.comparing(Failure::module)).toList();
    }

    /** Whether a module can be used: its first use tries it. Any thread. */
    public static boolean ok(Module module) {
        int fast = FAST_STATE.get(module.ordinal());
        if (fast == 1) {
            return true;
        }
        if (fast == 2) {
            return false;
        }
        if (!FAILED.isEmpty() && FAILED.containsKey(module)) {
            FAST_STATE.set(module.ordinal(), 2);
            return false;
        }
        synchronized (module) {
            if (!TRIED.contains(module) && !FAILED.containsKey(module)) {
                try {
                    String wrong = TO_FAIL.contains(module.name()) ? "it was told to fail" : HealthChecks.run(module);
                    if (wrong != null) {
                        report(module, wrong, null);
                    }
                } catch (Throwable e) {
                    turnOff(module, "its test failed", e);
                }
                TRIED.add(module);
            }
        }
        boolean healthy = !FAILED.containsKey(module);
        FAST_STATE.set(module.ordinal(), healthy ? 1 : 2);
        return healthy;
    }

    /** Whether it has failed, without trying it. */
    public static boolean failed(Module module) {
        return FAST_STATE.get(module.ordinal()) == 2 || (!FAILED.isEmpty() && FAILED.containsKey(module));
    }

    // ---- failing ----

    /** Something threw while a module worked: turns off the one whose code it was, and has the textures loaded again without it. Any thread. */
    public static void fail(Module module, String why, Throwable cause) {
        Module culprit = blame(cause);
        turnOff(culprit == null || failed(culprit) ? module : culprit, why, cause);
        reload = true;
    }

    /** A module has given up, and has already left its work to something else. Any thread. */
    public static void report(Module module, String why, Throwable cause) {
        turnOff(module, why, cause);
    }

    private static void turnOff(Module module, String why, Throwable cause) {
        String said = cause == null ? why : why + ": " + describe(cause);
        FAST_STATE.set(module.ordinal(), 2);
        if (FAILED.putIfAbsent(module, new Failure(module, said, false)) == null) {
            LOGGER.error("{} has been turned off: {}. The game goes on without it; Tessera's settings can turn it on again.", module, said, cause);
        }
    }

    private static Module blame(Throwable cause) {
        for (Throwable one = cause; one != null; one = one.getCause()) {
            for (StackTraceElement frame : one.getStackTrace()) {
                String name = frame.getClassName();
                Module module = name.startsWith("net.bichal.mods.tessera.") ? Module.owner(name.substring(name.lastIndexOf('.') + 1)) : null;
                if (module != null) {
                    return module;
                }
            }
        }
        return null;
    }

    /** Turned off from the start: its fault, the last time. */
    static void crashed(Module module, String how) {
        FAST_STATE.set(module.ordinal(), 2);
        FAILED.put(module, new Failure(module, how, true));
        LOGGER.warn("{} stays off: the game crashed in it the last time ({}). Tessera's settings can turn it on again.", module, how);
    }

    /** What went wrong and where in Tessera, without the message: it may have the player's folders in it. */
    private static String describe(Throwable cause) {
        for (Throwable one = cause; one != null; one = one.getCause()) {
            for (StackTraceElement frame : one.getStackTrace()) {
                if (frame.getClassName().startsWith("net.bichal.mods.tessera.") && !frame.getClassName().startsWith("net.bichal.mods.tessera.health.")) {
                    return one.getClass().getSimpleName() + " at " + frame.getClassName().substring("net.bichal.mods.tessera.".length()) + "." + frame.getMethodName()
                            + ":" + frame.getLineNumber();
                }
            }
        }
        return cause.getClass().getSimpleName();
    }

    private static void breakIfTold(Module module) {
        if (HAS_BREAKS && breaks(module.name()) && USES.incrementAndGet() > 20) {
            throw new IllegalStateException("told to break");
        }
    }

    public static boolean breaks(String what) {
        return HAS_BREAKS && TO_BREAK.contains(what);
    }

    public static boolean trusts(Module module) {
        return TO_TRUST.contains(module.name());
    }

    /** What has to be done whether a module is on or not, as forgetting what it had. */
    public static void always(Module module, Task task) {
        try {
            task.run();
        } catch (Throwable e) {
            if (!failed(module)) {
                fail(module, "it stopped working", e);
            }
        }
    }

    /** Runs what belongs to a module, if it is on; false when it is not, or is not any more. */
    public static boolean guard(Module module, Task task) {
        if (!ok(module)) {
            return false;
        }
        try {
            breakIfTold(module);
            task.run();
            return true;
        } catch (Throwable e) {
            fail(module, "it stopped working", e);
            return false;
        }
    }

    /** What a module says, or {@code otherwise} when it is off or fails. */
    public static <T> T guard(Module module, Supplier<T> task, T otherwise) {
        if (!ok(module)) {
            return otherwise;
        }
        try {
            breakIfTold(module);
            return task.get();
        } catch (Throwable e) {
            fail(module, "it stopped working", e);
            return otherwise;
        }
    }

    /** Tries every module, in the background, before most are needed; the cache once its folder is known. */
    public static void tryAll() {
        for (Module module : Module.values()) {
            if (module != Module.CACHE) {
                ok(module);
            }
        }
    }

    // ---- while the game runs ----

    /** As the game starts. */
    public static void start() {
        try {
            CrashReports.read(Platform.gameDir());
        } catch (Exception | LinkageError e) {
            LOGGER.debug("The last crash could not be looked at", e);
        }
    }

    /** Once per client tick: loads the textures again, without what has failed since. */
    public static void tick() {
        if (reload && !TesseraCompat.isLoading()) {
            reload = false;
            LOGGER.info("Loading the textures again; turned off: {}", FAILED.keySet());
            GpuCompression.refresh();
            Minecraft.getInstance().reloadResourcePacks();
        }
    }

    /** The player wants it back: tries it again, and says whether it is on. Render thread. */
    public static boolean retry(Module module) {
        CrashReports.forgive(module);
        TRIED.remove(module); // first: one that is on without having been tried is taken to work
        FAILED.remove(module);
        FAST_STATE.set(module.ordinal(), 0);
        if (module == Module.GPU) {
            GpuCompression.forget();
        } else if (module == Module.CACHE) {
            AtlasChains.invalidateCache();
        }
        boolean on = ok(module);
        reload |= on;
        return on;
    }
}

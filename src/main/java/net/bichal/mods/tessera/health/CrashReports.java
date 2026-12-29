package net.bichal.mods.tessera.health;

import net.bichal.mods.celeris.util.AtomicFiles;
import net.bichal.mods.tessera.compat.Platform;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whose fault the last crash was: the game's reports, and those of Java itself when a driver or a native library took it down,
 * say where it was. Tessera is to blame only if it is among the first few places.
 */
final class CrashReports {

    private static final Pattern FRAME = Pattern.compile("net\\.bichal\\.mods\\.tessera\\.(?:[a-z]+\\.)*(\\w+)");
    /** Lines of a stack that count, and what is read of a report. */
    private static final int FRAMES = 8, BYTES = 256 << 10;

    private static Path file;
    private static final Properties KNOWN = new Properties();

    private CrashReports() {
    }

    /** Turns off what was turned off for a crash before, and what the reports since then say. */
    static void read(Path game) throws IOException {
        file = game.resolve("config").resolve("tessera-crashes.properties");
        if (Files.exists(file)) {
            try (var in = Files.newInputStream(file)) {
                KNOWN.load(in);
            }
        }
        String version = Platform.version();
        if (!version.equals(KNOWN.getProperty("version", version))) {
            // Another Tessera: what was wrong may not be any more.
            for (Module module : Module.values()) {
                KNOWN.remove(module.name());
            }
        }
        KNOWN.setProperty("version", version);
        long seen = Long.parseLong(KNOWN.getProperty("seen", "0")), newest = seen;
        List<Path> reports = new ArrayList<>(list(game.resolve("crash-reports"), "crash-*.txt"));
        reports.addAll(list(game, "hs_err_pid*.log"));
        for (Path report : reports) {
            long time = Files.getLastModifiedTime(report).toMillis();
            // The first time there is nothing to compare with: an old report may be of another version.
            if (time > seen && seen > 0) {
                Module module = blame(read(report, BYTES));
                if (module != null) {
                    KNOWN.setProperty(module.name(), report.getFileName().toString());
                }
            }
            newest = Math.max(newest, time);
        }
        KNOWN.setProperty("seen", Long.toString(Math.max(newest, 1)));
        for (Module module : Module.values()) {
            if (KNOWN.containsKey(module.name())) {
                Health.crashed(module, KNOWN.getProperty(module.name()));
            }
        }
        save();
    }

    static void forgive(Module module) {
        if (KNOWN.remove(module.name()) != null) {
            try {
                save();
            } catch (IOException e) {
                LoggerFactory.getLogger("Tessera/Health").debug("{} not written", file, e);
            }
        }
    }

    private static void save() throws IOException {
        var out = new ByteArrayOutputStream();
        KNOWN.store(out, "What crashed the game and stays off until it is turned on in Tessera's settings");
        Files.createDirectories(file.getParent());
        AtomicFiles.write(file, out.toByteArray()); // whole or not at all, as the game may be about to crash again
    }

    private static List<Path> list(Path directory, String glob) throws IOException {
        List<Path> found = new ArrayList<>();
        if (Files.isDirectory(directory)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, glob)) {
                files.forEach(found::add);
            }
        }
        return found;
    }

    private static String read(Path report, int most) throws IOException {
        try (var in = Files.newInputStream(report)) {
            return new String(in.readNBytes(most), StandardCharsets.UTF_8);
        }
    }

    /** The module that a report's stack is in, or null when it is not Tessera's. */
    static Module blame(String report) {
        // Java's own reports list first where the native code was, then what of Java had called it.
        int from = Math.max(report.indexOf("\nJava frames:"), report.indexOf("\nDescription:"));
        int frames = 0;
        for (String line : report.substring(Math.max(from, 0)).split("\n")) {
            String place = line.strip();
            if (place.startsWith("Caused by:")) {
                frames = 0;
            } else if (place.startsWith("A detailed walkthrough")) {
                return null;
            }
            if (!place.startsWith("at ") && !place.matches("[jJvV] .*")) {
                continue;
            }
            if (++frames > FRAMES) {
                continue;
            }
            Matcher tessera = FRAME.matcher(place);
            if (tessera.find()) {
                Module module = Module.owner(tessera.group(1));
                if (module != null) {
                    return module;
                }
            }
        }
        return null;
    }
}

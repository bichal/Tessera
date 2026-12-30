package net.bichal.mods.tessera.selftest;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReleasedJarTest {

    private static final Pattern LEFT_OUT = Pattern.compile("net/bichal/mods/tessera/selftest/(?!TesseraSelfTest)\\w+");

    /**
     * A released jar has nothing of this package but {@link TesseraSelfTest}. A mixin that refers to another of its
     * classes stops the game as it starts, even if the code never runs.
     */
    @Test
    void onlyTheSelfTestRefersToWhatTheJarLeavesOut() throws IOException, URISyntaxException {
        Path classes = Path.of(TesseraSelfTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path selfTest = classes.resolve("net/bichal/mods/tessera/selftest");
        try (var files = Files.walk(classes)) {
            List<String> referring = files.filter(file -> file.toString().endsWith(".class"))
                    .filter(file -> !file.startsWith(selfTest))
                    .filter(file -> {
                        try {
                            return LEFT_OUT.matcher(Files.readString(file, StandardCharsets.ISO_8859_1)).find();
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    })
                    .map(file -> classes.relativize(file).toString()).sorted().toList();
            assertEquals(List.of(), referring);
        }
    }
}

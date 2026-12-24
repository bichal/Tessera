package net.bichal.mods.tessera.compat;

import net.bichal.mods.tessera.compat.GameVersions.Feature;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameVersionsTest {

    @Test
    void theyAreThoseTheBuildsClaim() throws IOException {
        Path directory = Path.of("").toAbsolutePath();
        while (!Files.exists(directory.resolve("mod.stonecutter.properties.toml"))) {
            directory = directory.getParent();
        }
        List<String> claimed = new ArrayList<>();
        Matcher lists = Pattern.compile("(?m)^game_versions = \\[(.*)]").matcher(Files.readString(directory.resolve("mod.stonecutter.properties.toml")));
        while (lists.find()) {
            for (String version : lists.group(1).split(",")) {
                claimed.add(version.trim().replace("\"", ""));
            }
        }
        claimed.sort(GameVersions::compare);
        assertEquals(claimed, GameVersions.ALL);
    }

    @Test
    void versionsNextToEachOtherAreOneRange() {
        assertEquals("1.20–1.21.11, 26.1–26.4.1 (OpenGL)", GameVersions.OPENGL.worksOn());
        assertEquals("26.2–26.4.1 (Vulkan)", GameVersions.OPENGL.doesNotWorkOn());
        Feature holes = new Feature(Set.of("1.21.5", "1.21.8", "1.21.9", "1.21.11", "26.1", "26.4.1"), true);
        assertEquals("1.20–1.21.4, 1.21.6–1.21.7, 1.21.10, 26.1.1–26.4", holes.worksOn());
        assertEquals("1.21.5, 1.21.8–1.21.9, 1.21.11, 26.1, 26.4.1", holes.doesNotWorkOn());
    }

    @Test
    void anUnknownVersionIsLikeTheOneBeforeIt() {
        Feature notOnTheLast = new Feature(Set.of("26.4.1"), true);
        assertTrue(notOnTheLast.worksOn("1.21.1"));
        assertTrue(notOnTheLast.worksOn("26.3.1"));
        assertFalse(notOnTheLast.worksOn("26.4.1"));
        assertFalse(notOnTheLast.worksOn("26.4.2"));
        assertTrue(GameVersions.compare("1.21.9", "1.21.10") < 0);
    }
}

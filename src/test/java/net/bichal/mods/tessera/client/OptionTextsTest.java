package net.bichal.mods.tessera.client;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OptionTextsTest {

    /** Read from the source: the options themselves need the game. */
    @Test
    void everySectionAndGroupHasANameInTheLanguageFiles() throws IOException {
        Path root = Path.of(System.getProperty("user.dir"));
        while (!Files.isDirectory(root.resolve("src/generated"))) {
            root = root.getParent();
        }
        String options = Files.readString(root.resolve("src/main/java/net/bichal/mods/tessera/client/Options.java"));
        Set<String> groups = keys(options, "Group"), sections = keys(options, "Section");
        assertFalse(groups.isEmpty() || sections.isEmpty());
        for (String language : new String[]{"en_us", "es_es"}) {
            String json = Files.readString(root.resolve("src/generated/resources/assets/tessera/lang/" + language + ".json"));
            groups.forEach(key -> assertTrue(json.contains("\"tessera.configuration.group." + key + "\""), language + " has no name for the group " + key));
            sections.forEach(key -> assertTrue(json.contains("\"tessera.configuration." + key + "\""), language + " has no name for the section " + key));
            for (String extra : new String[]{"ownScreen", "ownScreen.tooltip", "section", "open"}) {
                assertTrue(json.contains("\"tessera.configuration." + extra + "\""), language + " has no text for " + extra);
            }
            assertEquals(groups.size(), Pattern.compile("\"tessera\\.configuration\\.group\\.").matcher(json).results().count(), language);
        }
        String legacy = Files.readString(root.resolve("src/main/java/net/bichal/mods/tessera/client/LegacySodiumPages.java"));
        var matcher = Pattern.compile("enum SectionChoice\\s*\\{\\s*([^}]+)\\}").matcher(legacy);
        assertTrue(matcher.find(), "LegacySodiumPages.SectionChoice not found");
        long legacySections = Pattern.compile("[A-Z_]+").matcher(matcher.group(1)).results().count();
        assertEquals(sections.size(), legacySections, "LegacySodiumPages.SectionChoice must match Options.sections");
    }

    private static Set<String> keys(String source, String type) {
        return Pattern.compile("new " + type + "\\(\"(\\w+)\"").matcher(source).results().map(match -> match.group(1)).collect(Collectors.toSet());
    }
}

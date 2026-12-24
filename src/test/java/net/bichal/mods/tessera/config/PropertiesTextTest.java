package net.bichal.mods.tessera.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PropertiesTextTest {

    @Test
    void whatIsWrittenIsReadBack() throws IOException {
        for (String value : new String[]{"tessera-cache", "C:\\Users\\new\\tessera", "a # b = c: d!", "caché ñ 日本", "one\r\ntwo", ""}) {
            assertEquals(Map.of("cache.cacheDirectory", value),
                    PropertiesText.parse("# a comment\n\ncache.cacheDirectory=" + PropertiesText.escape(value) + "\n"));
        }
    }

    @Test
    void spacesAroundAValueAreNotPartOfIt() throws IOException {
        assertEquals(Map.of("a.b", "true", "c", "x y"), PropertiesText.parse("a.b = true  \nc:x y\t\n"));
    }

    @Test
    void aMalformedFileIsAnErrorTheCallerExpects() {
        assertThrows(IOException.class, () -> PropertiesText.parse("cache.cacheDirectory=C:\\users\\me\n"));
    }
}

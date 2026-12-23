package net.bichal.mods.tessera.client;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LinkedTextTest {

    /** Letters 6 wide, {@code letters} of them to a row. */
    private static List<LinkedText.Row> lay(String text, int letters) {
        return LinkedText.lay(text, letters * 6 + 5, line -> line.length() * 6, Map.of());
    }

    private static String shown(LinkedText.Row row, int link) {
        return row.text().substring(row.links().get(link).start(), row.links().get(link).end());
    }

    @Test
    void aRuleGoesFromSideToSide() {
        assertEquals("=".repeat(67), lay("=".repeat(78), 67).get(0).text());
        assertEquals("-".repeat(100), lay("-".repeat(70), 100).get(0).text());
        assertEquals("a - b", lay("a - b", 67).get(0).text());
    }

    @Test
    void addressesEndWhereTheyDo() {
        LinkedText.Row row = lay("See https://example.com/a_b-1.0/, or (http://example.org).", 80).get(0);
        assertEquals("https://example.com/a_b-1.0/", shown(row, 0));
        assertEquals("http://example.org", shown(row, 1));
    }

    @Test
    void anAddressInTwoRowsLeadsToAllOfIt() {
        List<LinkedText.Row> rows = lay("https://example.com/abcdefghijklmnopqrstuvwxyz", 30);
        assertEquals(2, rows.size());
        for (LinkedText.Row row : rows) {
            assertEquals(row.text(), shown(row, 0));
            assertEquals("https://example.com/abcdefghijklmnopqrstuvwxyz", row.links().get(0).target());
        }
    }

    @Test
    void anAddressTheFileItselfBreaksIsPutTogether() {
        List<LinkedText.Row> rows = lay("   native. https://github.com/ARM-software/astc-\n   encoder and more", 80);
        assertEquals("https://github.com/ARM-software/astc-encoder", rows.get(0).links().get(0).target());
        assertEquals("https://github.com/ARM-software/astc-encoder", rows.get(1).links().get(0).target());
        assertEquals("encoder", shown(rows.get(1), 0));
    }

    @Test
    void aLongLineKeepsItsIndent() {
        List<LinkedText.Row> rows = lay("   one two three four", 12);
        assertEquals(List.of("   one two", "   three", "   four"), rows.stream().map(LinkedText.Row::text).toList());
    }

    /** Nothing in Tessera's own license leads nowhere from inside the game. */
    @Test
    void theLicensesFilesCanBeOpened() throws IOException {
        Path root = Path.of(System.getProperty("user.dir"));
        while (!Files.exists(root.resolve("LICENSE-AGPL"))) {
            root = root.getParent();
        }
        List<String> targets = LinkedText.lay(Files.readString(root.resolve("LICENSE")), 402, line -> line.length() * 6, Notices.OWN_NAMES).stream()
                .flatMap(row -> row.links().stream()).map(LinkedText.Link::target).toList();
        for (String file : List.of("LICENSE-AGPL", "LICENSE-CC", "NOTICE")) {
            assertTrue(targets.contains(LinkedText.FILE + file), file);
            assertTrue(Files.exists(root.resolve(file)), file);
        }
        assertTrue(targets.contains(Links.SOURCE.toString()));
        assertTrue(targets.contains("https://github.com/ARM-software/astc-encoder"), targets.toString());
    }
}

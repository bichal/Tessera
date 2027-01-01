package net.bichal.mods.tessera.client;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NoticesTest {

    /** The file the build writes, as it is in the repository. */
    @Test
    void everyWorkInTheNoticeIsCredited() throws IOException {
        Path root = Path.of(System.getProperty("user.dir"));
        while (!Files.exists(root.resolve("NOTICE"))) {
            root = root.getParent();
        }
        List<Notices.Work> works = Notices.parse(Files.readString(root.resolve("NOTICE")));
        assertEquals(4, works.size());
        assertEquals("bc7enc_rdo", works.get(0).name());
        for (Notices.Work work : works) {
            assertTrue(work.url().startsWith("https://github.com/"), work.name());
            assertTrue(work.copyright().startsWith("Copyright"), work.name());
            assertFalse(work.license().isEmpty(), work.name());
            assertTrue(work.text().length() > 200, work.name());
        }
    }

    /** Mod lists show those, and not the notice. */
    @Test
    void everyWorkIsInTheCreditsOfTheMod() throws IOException {
        Path root = Path.of(System.getProperty("user.dir"));
        while (!Files.exists(root.resolve("NOTICE"))) {
            root = root.getParent();
        }
        for (String file : List.of("fabric.mod.json", "META-INF/neoforge.mods.toml")) {
            String metadata = Files.readString(root.resolve("src/main/resources").resolve(file));
            for (Notices.Work work : Notices.parse(Files.readString(root.resolve("NOTICE")))) {
                assertTrue(metadata.contains(work.name().replaceAll(" \\(.*", "")), work.name() + " in " + file);
            }
        }
    }

    @Test
    void everyContributorIsInTheMetadataOfTheMod() throws IOException {
        Path root = Path.of(System.getProperty("user.dir"));
        while (!Files.exists(root.resolve("NOTICE"))) {
            root = root.getParent();
        }
        for (String file : List.of("fabric.mod.json", "META-INF/neoforge.mods.toml")) {
            String metadata = Files.readString(root.resolve("src/main/resources").resolve(file));
            for (String contributor : AboutScreen.CONTRIBUTORS) {
                assertTrue(metadata.contains(contributor), contributor + " in " + file);
            }
        }
    }

    @Test
    void withoutTheFileThereIsNobodyToCredit() {
        assertTrue(Notices.parse("").isEmpty());
    }
}

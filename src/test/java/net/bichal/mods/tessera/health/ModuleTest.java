package net.bichal.mods.tessera.health;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModuleTest {

    /** A class that is renamed would no longer be blamed for its crashes. */
    @Test
    void theClassesOfEveryModuleExist() throws IOException {
        Path sources = Path.of(System.getProperty("user.dir"));
        while (!Files.isDirectory(sources.resolve("src/main/java"))) {
            sources = sources.getParent();
        }
        try (var files = Files.walk(sources.resolve("src/main/java"))) {
            Set<String> names = files.map(file -> file.getFileName().toString().replace(".java", "")).collect(Collectors.toSet());
            for (Module module : Module.values()) {
                for (String name : module.classes()) {
                    assertTrue(names.contains(name), module + " names " + name + ", which is no class");
                }
            }
        }
    }

    /** A crash in one that no module has would come back at every start. */
    @Test
    void everythingThatUsesTheGpuOnItsOwnBelongsToThatModule() throws IOException {
        Path sources = Path.of(System.getProperty("user.dir"));
        while (!Files.isDirectory(sources.resolve("src/main/java"))) {
            sources = sources.getParent();
        }
        try (var files = Files.list(sources.resolve("src/main/java/net/bichal/mods/tessera/compress/gpu"))) {
            files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".java"))
                    .forEach(name -> assertEquals(Module.GPU, Module.owner(name.replace(".java", "")), name));
        }
    }

    @Test
    void everythingThatBuildsOrDrawsSectionsBelongsToThatModule() throws IOException {
        Path sources = Path.of(System.getProperty("user.dir"));
        while (!Files.isDirectory(sources.resolve("src/main/java"))) {
            sources = sources.getParent();
        }
        try (var files = Files.walk(sources.resolve("src/main/java/net/bichal/mods/tessera"))) {
            files.filter(file -> file.toString().endsWith(".java")).filter(file -> file.getParent().endsWith("mesh")
                    || file.getFileName().toString().matches("(Region|Terrain|Section(Mesh|Compiler|Upload|Re)).*"))
                    .map(file -> file.getFileName().toString().replace(".java", ""))
                    .forEach(name -> assertEquals(Module.WORLD, Module.owner(name), name));
        }
    }

    @Test
    void everyModuleHasANameInTheSettings() throws IOException {
        Path sources = Path.of(System.getProperty("user.dir"));
        while (!Files.isDirectory(sources.resolve("src/generated"))) {
            sources = sources.getParent();
        }
        for (String language : new String[]{"en_us", "es_es"}) {
            String json = Files.readString(sources.resolve("src/generated/resources/assets/tessera/lang/" + language + ".json"));
            for (Module module : Module.values()) {
                assertTrue(json.contains("\"tessera.configuration.module." + module.key() + "\""), language + " has no name for " + module);
            }
        }
    }
}

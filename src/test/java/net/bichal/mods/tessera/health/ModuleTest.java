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
                    .forEach(name -> assertEquals(Module.GPU, Health.owner(name.replace(".java", "")), name));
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
                    .forEach(name -> assertEquals(Module.WORLD, Health.owner(name), name));
        }
    }

    /**
     * What has no module cannot be turned off when it does not work. A new class goes into one, or here: these are what the modules
     * are made with, have no code to fail, or are only for tests. Those of the game's own classes ({@code mixin}) do not show in
     * a crash by their name.
     */
    @Test
    void aClassWithoutAModuleIsOneOnPurpose() throws IOException {
        Set<String> packages = Set.of("api", "client", "compat", "config", "datagen", "health", "keybinds", "mixin", "requiredmods", "selftest", "util");
        Set<String> classes = Set.of("Tessera", "TesseraEntry", "TesseraFabric", "AtlasPolicy", "Encoding", "ResizableSprite", "GpuTextureSupport",
                "CompressionBackend", "AnimationStats", "AtlasDump", "KnownEngineBugLogFilter", "ClientTicks",
                "QuadOrder"); // for the world and for entities
        Path sources = Path.of(System.getProperty("user.dir"));
        while (!Files.isDirectory(sources.resolve("src/main/java"))) {
            sources = sources.getParent();
        }
        Path root = sources.resolve("src/main/java/net/bichal/mods/tessera");
        try (var files = Files.walk(root)) {
            Set<String> without = files.filter(file -> file.toString().endsWith(".java"))
                    .filter(file -> !packages.contains(root.relativize(file).getName(0).toString()))
                    .map(file -> file.getFileName().toString().replace(".java", ""))
                    .filter(name -> Health.owner(name) == null).collect(Collectors.toSet());
            assertEquals(classes, without);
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

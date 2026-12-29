import net.bichal.gradle.BichalModExtension
import net.bichal.gradle.gameRuns
import net.neoforged.moddevgradle.dsl.ModDevExtension
import java.time.Duration

// bichal.mod: bichal.neoforge-mod on the NeoForge nodes ("1.21.1"), bichal.forge-mod
// on 1.20.1's, bichal.fabric-mod on the Fabric ones ("1.21.1-fabric").
plugins {
    id("bichal.mod")
}

// Celeris (dependency and Maven repositories), the native bridge and its JNI symbol check, Mod Menu's API,
// neoforge.mods.toml / fabric.mod.json expansion, legal files and buildAndCollect come from bichal.mod:
// [depends_on.celeris], [natives.tessera_bridge], [mod] mod_menu and [legal] in the TOML.

val modProps = extensions.getByType(BichalModExtension::class.java).props
val generatedResources: File = rootProject.file("src/generated/resources")

sourceSets.main {
    resources {
        // Root-relative: this script runs per Stonecutter version project
        // (versions/<mc>/), where a relative path would point at an empty dir.
        srcDir(generatedResources)
    }
}

// NeoForge makes some SpriteContents members public; Fabric widens them. 1.21.x is
// obfuscated (access widener namespace "named"), 26.x is not ("official"); the right file
// ships in the jar as tessera.accesswidener, the other is left out.
val accessWidener = when {
    modProps.mcVersion == "1.21.11" -> "tessera-named-1.21.11.accesswidener" // + the 1.21.11 animation state
    modProps.obfuscated -> "tessera-named.accesswidener"
    else -> "tessera-official.accesswidener"
}

// The same for NeoForge, where the game's own classes for the faces of a model are not public (CubeCompiler).
val accessTransformer: File = rootProject.file("src/main/access/accesstransformer-${modProps.mcVersion}.cfg")
if (!modProps.isFabric && accessTransformer.isFile) {
    extensions.getByType<ModDevExtension>().accessTransformers.from(accessTransformer)
    tasks.named<ProcessResources>("processResources") {
        from(accessTransformer) {
            into("META-INF")
            rename { "accesstransformer.cfg" }
        }
    }
}

tasks.named<ProcessResources>("processResources") {
    // Locals only: the action is stored in the configuration cache and must not capture this script.
    val shipped = if (modProps.isFabric) accessWidener else ""
    filesMatching("tessera-*.accesswidener") {
        if (name == shipped) name = "tessera.accesswidener" else exclude()
    }
}

// Tessera's pages in Sodium's video settings (SodiumPages), where there is a Sodium with an API for them: 0.8 and later.
// Neither bundled nor required.
val sodiumApi = mapOf("1.21.1" to "0.8.15+mc1.21.1", "1.21.11" to "0.8.15+mc1.21.11", "26.1" to "0.8.9+mc26.1.1", "26.4" to "0.9.4+mc26.4")[modProps.mcVersion]
if (sodiumApi != null) {
    repositories.maven("https://maven.caffeinemc.net/releases") {
        name = "CaffeineMC"
        content { includeGroup("net.caffeinemc") }
    }
    val loader = if (modProps.isFabric) "fabric" else "neoforge"
    dependencies.add(if (modProps.isFabric && modProps.obfuscated) "modCompileOnly" else "compileOnly", "net.caffeinemc:sodium-$loader-api:$sodiumApi") {
        isTransitive = false
    }
} else {
    tasks.named<ProcessResources>("processResources") {
        filesMatching("fabric.mod.json") { filter { line -> if ("sodium:config_api_user" in line) null else line } }
    }
}

// Tessera's pages in older Sodium (0.5 - 0.7) and Embeddium (0.3, 1.0), which have no 0.8 config API:
// 1.20.x uses me.jellysquid.mods.sodium (Sodium 0.5 on Fabric, Embeddium 0.3 on Forge/NeoForge),
// 1.21.1 and 1.21.10 use net.caffeinemc.mods.sodium (Sodium 0.6 / 0.7), and 1.21.1 NeoForge also Embeddium 1.0.
// Neither bundled nor required.
val legacySodium = if (modProps.isFabric) {
    mapOf(
        "1.20.1" to "maven.modrinth:sodium:mc1.20.1-0.5.13-fabric",
        "1.20.4" to "maven.modrinth:sodium:mc1.20.4-0.5.8",
        "1.20.6" to "maven.modrinth:sodium:mc1.20.6-0.5.11",
        "1.21.1" to "maven.modrinth:sodium:mc1.21.1-0.6.13-fabric",
        "1.21.10" to "maven.modrinth:sodium:mc1.21.10-0.7.3-fabric",
    )[modProps.mcVersion]
} else {
    mapOf(
        "1.20.1" to "maven.modrinth:embeddium:UTbfe5d1",   // 0.3.31+mc1.20.1 (Forge)
        "1.20.4" to "maven.modrinth:embeddium:YcDuSsmz",   // 0.3.25+mc1.20.4 (NeoForge)
        "1.20.6" to "maven.modrinth:embeddium:ktzp4Wfg",   // 0.3.20+mc1.20.6 (NeoForge)
        "1.21.1" to "maven.modrinth:sodium:mc1.21.1-0.6.13-neoforge",
        "1.21.10" to "maven.modrinth:sodium:mc1.21.5-0.6.13-neoforge", // 0.7 wraps its mod classes in META-INF/jarjar; 0.6.13 has the same GUI API at the root
    )[modProps.mcVersion]
}
val embeddium1 = if (!modProps.isFabric && modProps.mcVersion == "1.21.1") "maven.modrinth:embeddium:J7b96IEd" else null // 1.0.15+mc1.21.1
if (legacySodium != null || embeddium1 != null) {
    repositories.maven("https://api.modrinth.com/maven") {
        name = "Modrinth"
        content { includeGroup("maven.modrinth") }
    }
    val compileMod = if (configurations.findByName("modCompileOnly") != null) "modCompileOnly" else "compileOnly"
    if (legacySodium != null) {
        dependencies.add(compileMod, legacySodium) { isTransitive = false }
    }
    if (embeddium1 != null) {
        dependencies.add(compileMod, embeddium1) { isTransitive = false }
    }
}

// The banner of NeoForge's mod list ([mod] banner), under a name without a folder. Fabric's shows none.
if (!modProps.isFabric) {
    tasks.named<ProcessResources>("processResources") {
        from(rootProject.file("docs/media/banner.png")) { rename { "tessera_banner.png" } }
    }
}

// What writes the language files (the `data` run) has no use in the game, which reads the files.
// Nor has the self-test, but for the class that starts it: only selftestProd runs it from the jar.
val selftestProd = gradle.startParameter.taskNames.any { it.endsWith("selftestProd", ignoreCase = true) }
tasks.named<Jar>("jar") {
    exclude("net/bichal/mods/tessera/datagen/lang/**")
    if (!selftestProd) {
        exclude { it.path.startsWith("net/bichal/mods/tessera/selftest/") && !it.name.startsWith("TesseraSelfTest") && !it.isDirectory }
    }
}

// ---- Self-test: a headless game client that checks what Tessera did to its textures (TesseraSelfTest) ----
//
//   selftest       the client of the development environment, on either loader
//   selftestProd   the built jar in a production Fabric client: intermediary names on 1.21.x, as players run it
//                  (the other one uses Mojang names and cannot catch a lookup by name that only works there)

/** Options of a run, `-Pselftest<Name>=<value>`, and the system property each one is in the game. */
val selftestOptions = mapOf(
    "Formats" to "tessera.formats",               // astc or bc: only that family of block formats
    "Compat" to "tessera.compatMode",             // true: without the native bridge (the pure-Java encoders)
    "Dump" to "tessera.selftest.dump",            // <dir>: every compressed atlas there, original and decoded, raw RGBA
    "Streaming" to "tessera.selftest.streaming",  // true: with this pack the block atlas has to be streamed (mipStreaming)
    "Screen" to "tessera.selftest.screen",        // true: the settings screen and its sections, instead of the atlases
    "Modes" to "tessera.selftest.modes",          // true: how long frames take with each way of animating the blocks
    "World" to "tessera.selftest.world",          // <commands file>: a showcase world to photograph, instead of the atlases
)
val selftestProperties: Map<String, String> =
    mapOf("tessera.selftest" to "true", "tessera.selftest.version" to modProps.currentVersion) +
        selftestOptions.mapNotNull { (option, property) -> (findProperty("selftest$option") as String?)?.let { property to it } }
val selftestMemory = "-Xmx2G"

/** Registers `task`, which runs the client of `run` in an empty `directory` and fails unless its report says PASS. */
fun registerSelftest(task: String, run: String, directory: File, about: String) {
    val prepare = tasks.register<PrepareSelftest>("prepare${task.replaceFirstChar(Char::uppercase)}") {
        gameDirectory = directory
        fabric = modProps.isFabric
        renderDistance = if ("tessera.selftest.world" in selftestProperties) 8 else 2
        settings = findProperty("selftestSettings") as String? ?: ""
        (findProperty("selftestPack") as String?)?.let { resourcePack = rootProject.file(it) }
        (findProperty("selftestMods") as String?)?.let { mods.from(it.split(',').map(rootProject::file)) }
    }
    tasks.matching { it.name == run }.configureEach {
        dependsOn(prepare)
        // A game that could not start shows a window that nobody closes in CI.
        timeout = Duration.ofMinutes(20)
        // From 26.3 on the window is SDL's, which finds no visual of GLX on a virtual display.
        if (this is JavaExec && System.getProperty("os.name") == "Linux") environment.putIfAbsent("SDL_VIDEO_FORCE_EGL", "1")
        // One game client at a time: they are heavy under software OpenGL.
        mustRunAfter(rootProject.childProjects.values.filter { it.name < project.name }.map { it.tasks.matching { other -> other.name == run } })
    }
    tasks.register<CheckSelftest>(task) {
        description = about
        dependsOn(run)
        report = directory.resolve("tessera-selftest.txt")
    }
}

/**
 * A game directory for one run: nothing left from an earlier one, no accessibility screen, no sound, and the settings
 * (`-PselftestSettings=<section.key>=<value>[;...]`, in the loader's own file), resource pack (`-PselftestPack=<zip>`)
 * and other mods (`-PselftestMods=<jar>[,<jar>]`) asked for.
 */
@DisableCachingByDefault(because = "A copy of a few files")
abstract class PrepareSelftest : DefaultTask() {
    @get:Internal abstract val gameDirectory: DirectoryProperty
    @get:Input abstract val fabric: Property<Boolean>
    @get:Input abstract val renderDistance: Property<Int>
    @get:Input abstract val settings: Property<String>
    @get:Optional @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val resourcePack: RegularFileProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val mods: ConfigurableFileCollection

    init {
        // The game writes in there.
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun prepare() {
        val game = gameDirectory.get().asFile
        game.deleteRecursively()
        game.mkdirs()
        val pack = resourcePack.orNull?.asFile
        game.resolve("options.txt").writeText(listOfNotNull(
            "onboardAccessibility:false", "narrator:0", "soundCategory_master:0.0", "renderDistance:${renderDistance.get()}",
            pack?.let { "resourcePacks:[\"vanilla\",\"file/${it.name}\"]" },
        ).joinToString("\n", postfix = "\n"))
        pack?.copyTo(game.resolve("resourcepacks/${pack.name}"))
        mods.forEach { it.copyTo(game.resolve("mods/${it.name}")) }
        val entries = settings.get().split(';').map { it.trim() }.filter { it.isNotEmpty() }
        if (entries.isEmpty()) return
        val config = game.resolve("config").apply { mkdirs() }
        if (fabric.get()) config.resolve("tessera.properties").writeText(entries.joinToString("\n", postfix = "\n"))
        else config.resolve("tessera-client.toml").writeText(toml(entries))
    }

    private fun toml(entries: List<String>): String =
        entries.map { it.split('.', '=', limit = 3) }.groupBy { it[0] }.map { (section, values) ->
            "[$section]\n" + values.joinToString("") { (_, key, value) ->
                val bare = value == "true" || value == "false" || value.toIntOrNull() != null
                "$key = ${if (bare) value else "\"$value\""}\n"
            }
        }.joinToString("\n")
}

/** Prints the report of a self-test, and fails if there is none or it does not say PASS. */
@DisableCachingByDefault(because = "Checks a file")
abstract class CheckSelftest : DefaultTask() {
    @get:Internal abstract val report: RegularFileProperty

    init {
        group = "verification"
    }

    @TaskAction
    fun check() {
        val file = report.get().asFile
        if (!file.isFile) throw GradleException("Tessera self-test: no report in $file (the client stopped before the check)")
        val lines = file.readLines()
        lines.forEach(::println)
        if (lines.firstOrNull()?.endsWith("PASS") != true) throw GradleException("Tessera self-test failed: see $file")
    }
}

val versionDirectory: File = rootProject.file("versions/${modProps.currentVersion}")
registerSelftest("selftest", "runSelftest", versionDirectory.resolve("run-selftest"),
    "Starts a headless client and checks the compressed atlases against their sprites (TesseraSelfTest).")

extensions.findByType<ModDevExtension>()?.apply {
    gameRuns(project)
    runs {
        register("selftest") {
            client()
            gameDirectory = versionDirectory.resolve("run-selftest")
            systemProperties.putAll(selftestProperties)
            jvmArgument(selftestMemory)
        }

        // The language files (src/generated/resources), the names of the settings among them.
        register("data") {
            data()
            programArguments.addAll(
                "--mod", modProps.modId,
                "--all",
                "--output", generatedResources.absolutePath,
                "--existing", rootProject.file("src/main/resources").absolutePath
            )
        }
    }
}

if (modProps.isFabric) {
    val selftestArguments = selftestProperties.map { (name, value) -> "-D$name=$value" } + selftestMemory
    extensions.configure<net.fabricmc.loom.api.LoomGradleExtensionAPI>("loom") {
        accessWidenerPath.set(rootProject.file("src/main/resources/$accessWidener"))
        runs {
            create("selftest") {
                client()
                runDirectory.set(versionDirectory.resolve("run-selftest"))
                jvmArguments.addAll(selftestArguments)
            }
        }
    }
    if (modProps.obfuscated) {
        val directory = versionDirectory.resolve("run-selftest-prod")
        tasks.register<net.fabricmc.loom.task.prod.ClientProductionRunTask>("runSelftestProd") {
            mods.from(tasks.named("remapJar"))
            mods.from(configurations.detachedConfiguration(
                *configurations.getByName("modImplementation").dependencies.map { it.copy() }.toTypedArray()
            ).apply { isTransitive = false })
            runDir.set(directory)
            jvmArgs.addAll(selftestArguments)
        }
        registerSelftest("selftestProd", "runSelftestProd", directory,
            "Runs the self-test with the remapped jar in a production Fabric client.")
    }
}

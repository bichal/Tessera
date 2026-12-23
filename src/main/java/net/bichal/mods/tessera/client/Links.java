package net.bichal.mods.tessera.client;

import net.bichal.mods.tessera.compat.GameVersions;
import net.bichal.mods.tessera.compat.Platform;
import net.bichal.mods.tessera.compat.Vulkan;
import net.bichal.mods.tessera.compress.gpu.GpuCapabilities;
import net.bichal.mods.tessera.health.Health;

import java.net.URI;

/** Where to find things about Tessera on the web. */
final class Links {

    static final URI SOURCE = URI.create("https://github.com/bichal/Tessera");
    static final URI ISSUES = URI.create(SOURCE + "/issues");
    static final URI WIKI = URI.create(SOURCE + "/wiki");
    static final URI CHANGELOG = URI.create(SOURCE + "/tree/main/docs/changelogs");
    static final URI MODRINTH = URI.create("https://modrinth.com/mod/olpctCIW");
    static final URI CURSEFORGE = URI.create("https://www.curseforge.com/projects/1643537");

    private Links() {
    }

    /** One of the repository's own files. */
    static URI file(String name) {
        return URI.create(SOURCE + "/blob/main/" + name);
    }

    /** A new issue about a failure: its title alone, for the game shows the whole address before it opens it. */
    static URI report(Health.Failure failure) {
        return URI.create(ISSUES + "/new?title=" + failure.module() + "+failed");
    }

    /** What its author would be asked for. Nothing leaves the game: the player pastes it. */
    static String details(Health.Failure failure) {
        return "**What failed:** `" + failure.module() + "`, " + failure.why() + (failure.crashed() ? " (the game crashed)" : "") + "\n"
                + "**Tessera:** " + Platform.version() + "\n"
                + "**Minecraft:** " + GameVersions.running() + ", " + Platform.loader() + "\n"
                + "**Graphics:** " + (Vulkan.active() ? "Vulkan" : GpuCapabilities.detect().renderer()) + "\n"
                + "**System:** " + System.getProperty("os.name") + " " + System.getProperty("os.arch") + ", Java " + System.getProperty("java.version") + "\n\n"
                + "**What were you doing when it happened?**\n\n\n"
                + "**Logs:** attach `logs/latest.log`, and the newest file in `crash-reports` if the game crashed.\n";
    }
}

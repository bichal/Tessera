package net.bichal.mods.tessera.compat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * The versions of Minecraft Tessera runs on, and where a feature does not work, on some of them or with Vulkan: the settings
 * screen locks its options there and says where they do.
 */
public final class GameVersions {

    /** Every version a build claims, in order: game_versions in mod.stonecutter.properties.toml (a test compares them). */
    static final List<String> ALL = List.of("1.20", "1.20.1", "1.20.2", "1.20.3", "1.20.4", "1.20.5", "1.20.6", "1.21", "1.21.1", "1.21.2", "1.21.3", "1.21.4", "1.21.5", "1.21.6", "1.21.7", "1.21.8",
            "1.21.9", "1.21.10", "1.21.11", "26.1", "26.1.1", "26.1.2", "26.2", "26.3", "26.4", "26.4.1");

    /** The first one that can draw with Vulkan instead, if the player says so. */
    static final String FIRST_WITH_VULKAN = "26.2";

    /** What is made with OpenGL itself: everything but the compression of atlases. */
    public static final Feature OPENGL = new Feature(Set.of(), false);

    private static String current;

    private GameVersions() {
    }

    /** The version that is running, as the loader has it. */
    public static String current() {
        if (current == null) {
            //? if fabric {
            /*current = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("minecraft").orElseThrow().getMetadata()
                    .getVersion().getFriendlyString();
            *///?} else
            current = net.neoforged.fml.ModList.get().getModContainerById("minecraft").orElseThrow().getModInfo().getVersion().toString();
        }
        return current;
    }

    /**
     * @param excluded versions of {@link #ALL} it does not work on
     * @param vulkan   whether it works where the game draws with Vulkan
     */
    public record Feature(Set<String> excluded, boolean vulkan) {

        public Feature {
            if (!ALL.containsAll(excluded)) {
                throw new IllegalArgumentException("unknown version among " + excluded);
            }
        }

        public boolean worksHere() {
            return worksOn(current()) && (vulkan || !Vulkan.active());
        }

        /** One that is not known here is taken for the latest before it. */
        boolean worksOn(String version) {
            String known = ALL.get(0);
            for (String one : ALL) {
                known = compare(one, version) <= 0 ? one : known;
            }
            return !excluded.contains(known);
        }

        /** Such as "1.20–1.21.11, 26.1–26.4.1 (OpenGL)". */
        public String worksOn() {
            return ranges(ALL, false) + (vulkan ? "" : " (OpenGL)");
        }

        /** Such as "1.21.5, 26.2–26.4.1 (Vulkan)". */
        public String doesNotWorkOn() {
            List<String> all = new ArrayList<>();
            if (!excluded.isEmpty()) {
                all.add(ranges(ALL, true));
            }
            if (!vulkan) {
                all.add(ranges(ALL.subList(ALL.indexOf(FIRST_WITH_VULKAN), ALL.size()), false) + " (Vulkan)");
            }
            return String.join(", ", all);
        }

        /** Those next to each other as one, but not across 1.21.11 and 26.1, where the numbering changed. */
        private String ranges(List<String> versions, boolean ofExcluded) {
            List<String> ranges = new ArrayList<>();
            String first = null, last = null;
            for (String version : versions) {
                boolean in = excluded.contains(version) == ofExcluded;
                if (first != null && (!in || !major(version).equals(major(first)))) {
                    ranges.add(range(first, last));
                    first = null;
                }
                if (in) {
                    first = first == null ? version : first;
                    last = version;
                }
            }
            if (first != null) {
                ranges.add(range(first, last));
            }
            return String.join(", ", ranges);
        }

        private static String range(String first, String last) {
            return first.equals(last) ? first : first + "–" + last;
        }
    }

    /** What is running, for the player: such as "26.3 (Vulkan)". */
    public static String running() {
        return current() + (Vulkan.active() ? " (Vulkan)" : "");
    }

    private static String major(String version) {
        return version.split("\\.")[0];
    }

    /** By their numbers; a suffix, such as that of a snapshot, does not count. */
    static int compare(String a, String b) {
        int[] x = numbers(a), y = numbers(b);
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int c = Integer.compare(i < x.length ? x[i] : 0, i < y.length ? y[i] : 0);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private static int[] numbers(String version) {
        String plain = version.replaceFirst("[^0-9.].*", "");
        return Arrays.stream(plain.split("\\.")).filter(part -> !part.isEmpty()).mapToInt(Integer::parseInt).toArray();
    }
}

package net.bichal.mods.tessera.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;

/** The jar's legal files, as the build puts them together: whose software Tessera has in it, and its own license. */
final class Notices {

    /** Software of others, as {@code META-INF/NOTICE} has it. */
    record Work(String name, String url, String copyright, String license, String use, String text) {
    }

    /** What Tessera's own license calls by name: from inside the game there is no folder to look for it in. */
    static final Map<Pattern, String> OWN_NAMES = Map.of(
            Pattern.compile("\\bLICENSE-AGPL\\b"), LinkedText.FILE + "LICENSE-AGPL",
            Pattern.compile("\\bLICENSE-CC\\b"), LinkedText.FILE + "LICENSE-CC",
            Pattern.compile("\\bNOTICE\\b"), LinkedText.FILE + "NOTICE",
            Pattern.compile("\\bthis repository\\b"), Links.SOURCE.toString());

    private static final String RULE = "=".repeat(70), DASHES = "-".repeat(70);

    private Notices() {
    }

    static List<Work> works() {
        return parse(read("NOTICE"));
    }

    /** Tessera's own license; empty where the jar's files cannot be read. */
    static String license() {
        return read("LICENSE");
    }

    /** The files its notice speaks of are in the work's own repository. */
    static Map<Pattern, String> names(Work work) {
        return work.url().isEmpty() ? Map.of() : Map.of(Pattern.compile("\\b[\\w-]+\\.(?:cpp|ispc|h)\\b|\\bthis repo(?:sitory)?\\b"), work.url());
    }

    static List<Work> parse(String notice) {
        List<Work> works = new ArrayList<>();
        String[] sections = notice.replace("\r", "").split("\n" + RULE + "\n");
        for (int i = 1; i < sections.length; i++) {
            String[] parts = sections[i].split("\n" + DASHES + "\n", 2);
            List<String> head = parts[0].lines().toList();
            works.add(new Work(head.get(0), startingWith(head, "https://", ""), startingWith(head, "Copyright", ""),
                    startingWith(head, "License: ", "License: "), startingWith(head, "Included as: ", "Included as: "),
                    parts.length > 1 ? parts[1].strip() : ""));
        }
        return works;
    }

    private static String startingWith(List<String> lines, String start, String without) {
        return lines.stream().filter(line -> line.startsWith(start)).map(line -> line.substring(without.length())).findFirst().orElse("");
    }

    /** One of the files beside our NOTICE. On Fabric every mod's are found by the same name. */
    static String read(String file) {
        try {
            URL own = Notices.class.getResource("/META-INF/NOTICE");
            if (own != null && isOurs(own)) {
                return text(beside(own, file));
            }
            Enumeration<URL> all = Notices.class.getClassLoader().getResources("META-INF/NOTICE");
            while (all.hasMoreElements()) {
                URL one = all.nextElement();
                if (isOurs(one)) {
                    return text(beside(one, file));
                }
            }
        } catch (IOException e) {
            LoggerFactory.getLogger("Tessera").debug("{} cannot be read", file, e);
        }
        return "";
    }

    @SuppressWarnings("deprecation") // the replacement goes through URI, which not every loader's URLs can become
    private static URL beside(URL notice, String file) throws IOException {
        return file.equals("NOTICE") ? notice : new URL(notice, file);
    }

    private static boolean isOurs(URL notice) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(notice.openStream(), StandardCharsets.UTF_8))) {
            return "Tessera".equals(reader.readLine());
        }
    }

    private static String text(URL url) throws IOException {
        try (InputStream in = url.openStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}

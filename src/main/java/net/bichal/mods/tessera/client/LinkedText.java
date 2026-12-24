package net.bichal.mods.tessera.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A text file made for a terminal, laid out for the game: rules go from side to side whatever that is, lines break where they
 * have to, and addresses can be clicked, as well as the names of files, which nobody can look up from inside the game.
 */
final class LinkedText {

    /** Part of a row, and where it leads: an address, or {@link #FILE} and one of the jar's legal files. */
    record Link(int start, int end, String target) {
    }

    record Row(String text, List<Link> links) {
    }

    static final String FILE = "file:";

    private static final Pattern ADDRESS = Pattern.compile("https?://[^\\s<>\"')\\]]*[^\\s<>\"')\\].,;:]");
    private static final Pattern RULE = Pattern.compile("\\s*([=_*-])\\1{9,}\\s*");
    private static final int INDENT_LIMIT = 24;

    private LinkedText() {
    }

    /**
     * @param wide  room for a row, as {@code width} measures
     * @param names what else leads somewhere, and where
     */
    static List<Row> lay(String text, int wide, ToIntFunction<String> width, Map<Pattern, String> names) {
        List<Row> rows = new ArrayList<>();
        String[] lines = text.replace("\r", "").replace("\t", "  ").split("\n", -1);
        String broken = null; // the rest of an address that the line before had to break
        String whole = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Matcher rule = RULE.matcher(line);
            if (rule.matches()) {
                rows.add(new Row(rule.group(1).repeat(Math.max(1, wide / Math.max(1, width.applyAsInt(rule.group(1))))), List.of()));
                continue;
            }
            List<Link> links = new ArrayList<>();
            if (broken != null) {
                int start = line.indexOf(broken);
                links.add(new Link(start, start + broken.length(), whole));
                broken = null;
            }
            Matcher address = ADDRESS.matcher(line);
            while (address.find()) {
                String target = address.group();
                if (target.endsWith("-") && address.end() == line.length() && i + 1 < lines.length && !lines[i + 1].isBlank()
                        && !RULE.matcher(lines[i + 1]).matches()) {
                    broken = lines[i + 1].strip().split("\\s", 2)[0];
                    target = whole = target + broken;
                }
                links.add(new Link(address.start(), address.end(), target));
            }
            names.forEach((name, target) -> {
                Matcher found = name.matcher(line);
                while (found.find()) {
                    int start = found.start(), end = found.end();
                    if (links.stream().noneMatch(link -> start < link.end() && end > link.start())) {
                        links.add(new Link(start, end, target));
                    }
                }
            });
            links.sort(Comparator.comparingInt(Link::start));
            wrap(rows, line, links, wide, width);
        }
        return rows;
    }

    private static void wrap(List<Row> rows, String line, List<Link> links, int wide, ToIntFunction<String> width) {
        // What follows in the next row begins where the line did.
        String indent = line.substring(0, Math.min(INDENT_LIMIT, line.length() - line.stripLeading().length()));
        int from = 0;
        String before = "";
        while (true) {
            int to = line.length();
            if (width.applyAsInt(before + line.substring(from)) > wide) {
                to = from + 1;
                while (to < line.length() && width.applyAsInt(before + line.substring(from, to + 1)) <= wide) {
                    to++;
                }
                int space = line.lastIndexOf(' ', to);
                if (space > from && !line.substring(from, space).isBlank()) {
                    to = space;
                }
            }
            List<Link> here = new ArrayList<>();
            for (Link link : links) {
                int start = Math.max(link.start(), from), end = Math.min(link.end(), to);
                if (start < end) {
                    here.add(new Link(start - from + before.length(), end - from + before.length(), link.target()));
                }
            }
            rows.add(new Row(before + line.substring(from, to), here));
            while (to < line.length() && line.charAt(to) == ' ') {
                to++;
            }
            if (to >= line.length()) {
                return;
            }
            from = to;
            before = indent;
        }
    }
}

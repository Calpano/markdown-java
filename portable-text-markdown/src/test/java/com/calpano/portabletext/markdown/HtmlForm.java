package com.calpano.portabletext.markdown;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/**
 * HTML as a list of lines that are the same for two texts of HTML that show the same: the tags of blocks, and pieces of
 * text with the marks on each. Spaces count as HTML counts them. What else is taken as the same, {@link Rule} says.
 */
final class HtmlForm {

    /** A difference that can be left out of a comparison. */
    enum Rule {
        /** Bold in a link, or a link in bold; and where a mark ends and begins again. */
        MARK_ORDER,
        /** {@code %20} in an address, or the character it stands for. */
        URL_ESCAPES
    }

    private static final Set<String> INLINE = Set.of("a", "abbr", "b", "bdi", "bdo", "big", "cite", "code", "del", "dfn", "em", "font", "i",
            "ins", "kbd", "label", "mark", "q", "s", "samp", "small", "span", "strike", "strong", "sub", "sup", "tt", "u", "var");

    private record Run(String text, List<String> marks) {}

    private final Set<Rule> rules;
    private final List<String> lines = new ArrayList<>();
    private final List<Run> runs = new ArrayList<>();

    private HtmlForm(Set<Rule> rules) {
        this.rules = rules;
    }

    static List<String> of(String html, Set<Rule> rules) {
        HtmlForm form = new HtmlForm(rules.isEmpty() ? EnumSet.noneOf(Rule.class) : rules);
        form.children(Jsoup.parseBodyFragment(html).body(), List.of(), false);
        form.flush();
        return form.lines;
    }

    private void children(Element parent, List<String> marks, boolean pre) {
        for (Node n : parent.childNodes()) {
            if (n instanceof TextNode t) {
                if (pre) {
                    runs.add(new Run(t.getWholeText().replace("\n", "¶"), marks));
                } else {
                    runs.add(new Run(t.getWholeText().replaceAll("[ \\t\\r\\n\\f]+", " "), marks));
                }
            } else if (n instanceof Element e) {
                element(e, marks, pre);
            }
        }
    }

    private void element(Element e, List<String> marks, boolean pre) {
        String name = e.normalName();
        switch (name) {
            case "br" -> runs.add(new Run("⏎", List.of()));
            case "img", "input" -> runs.add(new Run("[" + tag(e) + "]", marks));
            default -> {
                if (INLINE.contains(name)) {
                    List<String> all = new ArrayList<>(marks);
                    all.add(tag(e));
                    if (rules.contains(Rule.MARK_ORDER)) {
                        all = new ArrayList<>(new java.util.TreeSet<>(all));
                    }
                    children(e, all, pre);
                    return;
                }
                flush();
                lines.add("<" + tag(e) + ">");
                children(e, marks, pre || name.equals("pre"));
                flush();
                if (!name.equals("hr")) {
                    lines.add("</" + name + ">");
                }
            }
        }
    }

    private String tag(Element e) {
        StringBuilder tag = new StringBuilder(e.normalName());
        List<String> attributes = new ArrayList<>();
        for (Attribute a : e.attributes()) {
            String value = a.getValue();
            if (a.getKey().equals("disabled") || e.normalName().equals("input") && a.getKey().equals("type")) {
                continue;
            }
            if (rules.contains(Rule.URL_ESCAPES) && (a.getKey().equals("href") || a.getKey().equals("src"))) {
                try {
                    value = URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
                } catch (IllegalArgumentException bad) {
                    // a % that is no escape: as it is
                }
            }
            attributes.add(" " + a.getKey() + "=" + value);
        }
        attributes.sort(null);
        attributes.forEach(tag::append);
        return tag.toString();
    }

    /** The text so far as lines: spaces joined, none at the ends, pieces marked alike in one. */
    private void flush() {
        List<Run> joined = new ArrayList<>();
        boolean space = true;
        for (Run r : runs) {
            String text = r.text();
            if (space && text.startsWith(" ")) {
                text = text.substring(1);
            }
            if (text.isEmpty()) {
                continue;
            }
            space = text.endsWith(" ") || text.equals("⏎");
            if (text.equals("⏎") && !joined.isEmpty()) {
                Run last = joined.removeLast();
                joined.add(new Run(last.text().stripTrailing(), last.marks()));
            }
            if (!joined.isEmpty() && joined.getLast().marks().equals(r.marks())) {
                joined.add(new Run(joined.removeLast().text() + text, r.marks()));
            } else {
                joined.add(new Run(text, r.marks()));
            }
        }
        if (!joined.isEmpty()) {
            Run last = joined.removeLast();
            joined.add(new Run(last.text().stripTrailing(), last.marks()));
        }
        for (Run r : joined) {
            if (!r.text().isEmpty()) {
                lines.add(r.text() + (r.marks().isEmpty() ? "" : "  {" + String.join(" | ", r.marks()) + "}"));
            }
        }
        runs.clear();
    }
}

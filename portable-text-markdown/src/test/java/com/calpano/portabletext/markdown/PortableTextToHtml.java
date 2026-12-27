package com.calpano.portabletext.markdown;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.MarksTree;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Span;

import java.util.List;
import java.util.Map;

/**
 * HTML of what {@link MarkdownToPortableText} makes, to compare with the HTML that others make of the same Markdown.
 * It sees the Portable Text only: what is not in there, it cannot write.
 */
final class PortableTextToHtml {

    private final StringBuilder out = new StringBuilder();

    static String render(List<Node> nodes) {
        PortableTextToHtml html = new PortableTextToHtml();
        html.nodes(nodes);
        return html.out.toString();
    }

    private void nodes(List<Node> nodes) {
        for (int i = 0; i < nodes.size(); ) {
            i = next(nodes, i);
        }
    }

    /** Writes the node at {@code i}, or the list that begins there; returns the index after it. */
    private int next(List<Node> nodes, int i) {
        if (nodes.get(i) instanceof Block b && b.isListItem()) {
            return list(nodes, i, b.levelOrFirst());
        }
        node(nodes.get(i));
        return i + 1;
    }

    private static String tag(Block item) {
        return item.listItem().equals("number") ? "ol" : "ul";
    }

    private static String start(Block item) {
        return item.more().get("list") instanceof Map<?, ?> l && l.get("attributes") instanceof Map<?, ?> a
                && a.get("start") instanceof String s ? s : null;
    }

    /** Writes the list that begins at {@code i}; returns the index after it. */
    private int list(List<Node> nodes, int i, int level) {
        Block first = (Block) nodes.get(i);
        String tag = tag(first);
        String start = start(first);
        out.append('<').append(tag).append(start == null || start.equals("1") ? "" : " start=\"" + start + "\"").append(">\n");
        boolean open = false;
        while (i < nodes.size() && nodes.get(i) instanceof Block b && b.isListItem() && b.levelOrFirst() >= level) {
            if (b.levelOrFirst() > level) {
                i = list(nodes, i, b.levelOrFirst());
                continue;
            }
            if (!tag(b).equals(tag) || b != first && b.more().containsKey("list")) {
                break;
            }
            out.append(open ? "</li>\n" : "").append("<li>");
            open = true;
            if (b.more().get("checked") instanceof Boolean checked) {
                out.append("<input type=\"checkbox\" disabled=\"\"").append(checked ? " checked=\"\"" : "").append("> ");
            }
            boolean loose = Boolean.TRUE.equals(b.more().get("loose"));
            boolean paragraph = loose && !b.children().isEmpty();
            out.append(paragraph ? "<p>" : "");
            inline(b);
            out.append(paragraph ? "</p>" : "");
            if (b.more().get("content") instanceof List<?> content) {
                out.append('\n');
                List<Node> below = com.calpano.portabletext.PortableText.nodes(content);
                for (int c = 0; c < below.size(); ) {
                    if (!loose && below.get(c) instanceof Block t && !t.isListItem() && t.styleOrNormal().equals("normal")) {
                        inline(t);
                        out.append('\n');
                        c++;
                    } else {
                        c = next(below, c);
                    }
                }
            }
            i++;
        }
        out.append("</li>\n</").append(tag).append(">\n");
        return i;
    }

    private void node(Node node) {
        switch (node) {
            case Block b -> {
                String style = b.styleOrNormal();
                String tag = style.startsWith("h") ? style : "p";
                out.append(style.equals("blockquote") ? "<blockquote>\n" : "").append('<').append(tag).append('>');
                inline(b);
                out.append("</").append(tag).append(">\n").append(style.equals("blockquote") ? "</blockquote>\n" : "");
            }
            case Span s -> out.append(escape(s.text()));
            case ObjectNode o -> object(o, true);
        }
    }

    private void object(ObjectNode o, boolean block) {
        switch (o.type()) {
            case "code" -> out.append("<pre><code")
                    .append(o.string("language") == null ? "" : " class=\"language-" + escape(o.string("language")) + "\"").append('>')
                    .append(escape(o.string("code"))).append(o.string("code").isEmpty() ? "" : "\n").append("</code></pre>\n");
            case "quote" -> {
                out.append("<blockquote>\n");
                nodes(o.nodes("content"));
                out.append("</blockquote>\n");
            }
            case "horizontal-rule" -> out.append("<hr>\n");
            case "html" -> out.append(o.string("html")).append(block ? "\n" : "");
            case "image" -> {
                out.append("<p>");
                image(o);
                out.append("</p>\n");
            }
            case "table" -> table(o);
            default -> throw new IllegalArgumentException("no HTML for " + o.type());
        }
    }

    private void table(ObjectNode table) {
        List<?> alignment = (List<?>) table.get("alignment");
        int header = table.integer("headerRows", 0);
        out.append("<table>\n");
        List<ObjectNode> rows = table.objects("rows");
        for (int r = 0; r < rows.size(); r++) {
            out.append(r == 0 && header > 0 ? "<thead>\n" : r == header ? "<tbody>\n" : "").append("<tr>\n");
            List<ObjectNode> cells = rows.get(r).objects("cells");
            for (int c = 0; c < cells.size(); c++) {
                String tag = r < header ? "th" : "td";
                Object align = c < alignment.size() ? alignment.get(c) : null;
                out.append('<').append(tag).append(align == null ? "" : " align=\"" + align + "\"").append('>');
                for (Node n : cells.get(c).nodes("value")) {
                    inline((Block) n);
                }
                out.append("</").append(tag).append(">\n");
            }
            out.append("</tr>\n").append(r == header - 1 ? "</thead>\n" : r == rows.size() - 1 ? "</tbody>\n" : "");
        }
        out.append("</table>\n");
    }

    private void inline(Block block) {
        inline(MarksTree.of(block, true));
    }

    private void inline(List<MarksTree> trees) {
        for (MarksTree tree : trees) {
            switch (tree) {
                case MarksTree.Text t -> out.append(escape(t.text()).replace("\n", "<br>\n"));
                case MarksTree.Inline i -> {
                    if (i.object().type().equals("image")) {
                        image(i.object());
                    } else {
                        object(i.object(), false);
                    }
                }
                case MarksTree.Marked m -> {
                    String tag = switch (m.type()) {
                        case "strong", "em", "code" -> m.type();
                        case "strike-through" -> "del";
                        case "link" -> "a";
                        default -> throw new IllegalArgumentException("no HTML for the mark " + m.type());
                    };
                    out.append('<').append(tag);
                    if (m.definition() != null) {
                        attribute("href", m.definition().string("href"));
                        attribute("title", m.definition().string("title"));
                    }
                    out.append('>');
                    inline(m.children());
                    out.append("</").append(tag).append('>');
                }
            }
        }
    }

    private void image(ObjectNode image) {
        out.append("<img");
        attribute("src", image.string("src"));
        attribute("alt", image.string("alt") == null ? "" : image.string("alt"));
        attribute("title", image.string("title"));
        out.append('>');
    }

    private void attribute(String name, String value) {
        if (value != null) {
            out.append(' ').append(name).append("=\"").append(escape(value)).append('"');
        }
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}

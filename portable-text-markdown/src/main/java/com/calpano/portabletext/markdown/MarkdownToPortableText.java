package com.calpano.portabletext.markdown;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Span;
import com.calpano.portabletext.markdown.MdNode.Kind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Markdown to Portable Text: CommonMark with GitHub's tables, task lists, strike-through and bare URLs. The names of
 * styles, marks and objects are those that adoc-java gives the same things in AsciiDoc.
 *
 * <p>The parser is one of its own, so that J2CL can compile it. It gives what commonmark-java does, with which the tests
 * compare it.
 */
public final class MarkdownToPortableText {

    /** What becomes of HTML in the Markdown. */
    public enum Html {
        /** An object {@code html}, for each block and each tag in a line. */
        OBJECT,
        SKIP,
        /** Text, as it is written. */
        TEXT
    }

    private final Keys keys;
    private final Html html;

    private MarkdownToPortableText(Supplier<String> keys, Html html) {
        this.keys = new Keys(keys);
        this.html = html;
    }

    public static List<Node> convert(String markdown) {
        return convert(markdown, null, Html.OBJECT);
    }

    /** @param keys where keys come from, or {@code null} for random ones */
    public static List<Node> convert(String markdown, Supplier<String> keys, Html html) {
        return new MarkdownToPortableText(keys, html).blocks(parse(markdown).first);
    }

    static MdNode parse(String markdown) {
        // A byte order mark is no text; the parser would take it for some, and a heading after it for a paragraph.
        MdNode document = Blocks.parse(markdown.startsWith("\uFEFF") ? markdown.substring(1) : markdown);
        BareLinks.find(document);
        return document;
    }

    /** {@code first} and the blocks after it. */
    private List<Node> blocks(MdNode first) {
        List<Node> out = new ArrayList<>();
        for (MdNode n = first; n != null; n = n.next) {
            switch (n.kind) {
                case HEADING -> out.add(text(n, "h" + n.number));
                // An image alone is a block of its own, as `image::` is in AsciiDoc.
                case PARAGRAPH -> out.add(n.first != null && n.first.is(Kind.IMAGE) && n.first.next == null
                        ? image(n.first, null) : text(n, "normal"));
                case BULLETS, NUMBERS -> list(n, 1, out);
                case CODE_BLOCK -> out.add(code(n.text, n.title == null ? null : Chars.firstWord(n.title)));
                case QUOTE -> out.add(n.first != null && n.first.is(Kind.PARAGRAPH) && n.first.next == null
                        ? text(n.first, "blockquote") : object("quote").with("content", json(blocks(n.first))));
                case RULE -> out.add(object("horizontal-rule"));
                case TABLE -> out.add(table(n));
                case HTML_BLOCK -> {
                    switch (html) {
                        case OBJECT -> out.add(object("html").with("html", n.text));
                        case TEXT -> out.add(block("normal", List.of(span(n.text, List.of())), List.of()));
                        case SKIP -> { }
                    }
                }
                // The definition of a link, which its links have already.
                default -> { }
            }
        }
        return out;
    }

    private void list(MdNode list, int level, List<Node> out) {
        boolean ordered = list.is(Kind.NUMBERS);
        // Portable Text has items and no lists. So the first item says where a list starts that would go on with the
        // one before it: a numbered one by where it starts counting, one of bullets by an empty `list`, as in adoc-java.
        MdNode before = listBefore(list);
        boolean says = ordered ? list.number != 1 || before != null : before != null && before.is(Kind.BULLETS);
        for (MdNode item = list.first; item != null; item = item.next) {
            MdNode body = item.first;
            Block block = block("normal", List.of(), List.of());
            if (body != null && body.is(Kind.PARAGRAPH)) {
                block = text(body, "normal");
                body = body.next;
            }
            block = block.withList(ordered ? "number" : item.checked != null ? "task" : "bullet", level);
            if (item.checked != null) {
                block = block.with("checked", item.checked);
            }
            if (list.loose) {
                block = block.with("loose", true);
            }
            if (says) {
                block = block.with("list", ordered ? Map.of("attributes", Map.of("start", String.valueOf(list.number))) : Map.of());
                says = false;
            }
            boolean onlyLists = true;
            for (MdNode b = body; b != null; b = b.next) {
                onlyLists &= b.isList();
            }
            if (onlyLists) {
                out.add(block);
                for (MdNode b = body; b != null; b = b.next) {
                    list(b, level + 1, out);
                }
            } else {
                out.add(block.with("content", json(blocks(body))));
            }
        }
    }

    /** The list right before {@code list}, with nothing between them that becomes a block; or {@code null}. */
    private MdNode listBefore(MdNode list) {
        MdNode n = list.previous;
        while (n != null && (n.is(Kind.DEFINITION) || n.is(Kind.HTML_BLOCK) && html == Html.SKIP)) {
            n = n.previous;
        }
        return n != null && n.isList() ? n : null;
    }

    private Node code(String code, String language) {
        return object("code").with("language", language)
                .with("code", code.endsWith("\n") ? code.substring(0, code.length() - 1) : code);
    }

    private Node table(MdNode table) {
        List<Object> rows = new ArrayList<>();
        List<Object> alignment = new ArrayList<>();
        for (MdNode row = table.first; row != null; row = row.next) {
            List<Node> cells = new ArrayList<>();
            for (MdNode cell = row.first; cell != null; cell = cell.next) {
                cells.add(object("cell").with("value", json(List.of(text(cell, "normal")))));
                if (row == table.first) {
                    alignment.add(cell.text.isEmpty() ? null : cell.text);
                }
            }
            rows.add(object("row").with("cells", json(cells)).toJson());
        }
        return object("table").with("headerRows", 1).with("alignment", alignment).with("rows", rows);
    }

    /** What is in {@code parent}, as a block of text. */
    private Block text(MdNode parent, String style) {
        List<Node> children = new ArrayList<>();
        List<ObjectNode> markDefs = new ArrayList<>();
        inline(parent, List.of(), null, children, markDefs);
        return block(style, children, markDefs);
    }

    /** @param link where the link goes that this is in, or {@code null} */
    private void inline(MdNode parent, List<String> marks, String link, List<Node> out, List<ObjectNode> markDefs) {
        for (MdNode n = parent.first; n != null; n = n.next) {
            switch (n.kind) {
                // A line break here was written as `&#10;`, which is a space to HTML; in a span it would break the line.
                case TEXT -> add(n.text.replace('\n', ' ').replace('\r', ' '), marks, out);
                case SOFT_BREAK -> add(" ", marks, out);
                case HARD_BREAK -> add("\n", marks, out);
                case CODE -> add(n.text, and(marks, "code"), out);
                case EMPHASIS -> inline(n, and(marks, "em"), link, out, markDefs);
                case STRONG -> inline(n, and(marks, "strong"), link, out, markDefs);
                case STRIKE -> inline(n, and(marks, "strike-through"), link, out, markDefs);
                case LINK -> {
                    ObjectNode definition = object("link").with("href", n.text).with("title", n.title);
                    markDefs.add(definition);
                    inline(n, and(marks, definition.key()), n.text, out, markDefs);
                }
                case IMAGE -> out.add(image(n, link).with("marks", marks.isEmpty() ? null : marks));
                case HTML -> {
                    switch (html) {
                        case OBJECT -> out.add(object("html").with("html", n.text));
                        case TEXT -> add(n.text, marks, out);
                        case SKIP -> { }
                    }
                }
                default -> throw new IllegalStateException("not in a line: " + n.kind);
            }
        }
    }

    private ObjectNode image(MdNode image, String link) {
        List<Node> alt = new ArrayList<>();
        inline(image, List.of(), null, alt, new ArrayList<>());
        StringBuilder text = new StringBuilder();
        for (Node n : alt) {
            text.append(n instanceof Span s ? s.text() : n instanceof ObjectNode o && o.string("alt") != null ? o.string("alt") : "");
        }
        return object("image").with("src", image.text).with("alt", text.length() == 0 ? null : text.toString())
                .with("title", image.title).with("link", link);
    }

    /** Text, joined to the span before it where that is marked alike. */
    private void add(String text, List<String> marks, List<Node> out) {
        if (!out.isEmpty() && out.get(out.size() - 1) instanceof Span last && last.marksOrNone().equals(marks)) {
            out.set(out.size() - 1, last.withText(last.text() + text));
        } else {
            out.add(span(text, marks));
        }
    }

    private Span span(String text, List<String> marks) {
        return new Span(keys.get(), text, marks);
    }

    private Block block(String style, List<Node> children, List<ObjectNode> markDefs) {
        return new Block(Block.TYPE, keys.get(), style, children, markDefs, null, null, Map.of());
    }

    private ObjectNode object(String type) {
        return new ObjectNode(type, keys.get(), new LinkedHashMap<>());
    }

    private static List<String> and(List<String> marks, String mark) {
        if (marks.contains(mark)) {
            return marks;
        }
        List<String> all = new ArrayList<>(marks);
        all.add(mark);
        return all;
    }

    private static List<Object> json(List<? extends Node> nodes) {
        List<Object> json = new ArrayList<>();
        nodes.forEach(it -> json.add(it.toJson()));
        return json;
    }
}

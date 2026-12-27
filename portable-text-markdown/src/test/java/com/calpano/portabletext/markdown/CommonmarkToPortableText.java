package com.calpano.portabletext.markdown;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.Span;
import com.calpano.portabletext.markdown.MarkdownToPortableText.Html;
import org.commonmark.Extension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.ext.autolink.AutolinkType;
import org.commonmark.ext.gfm.strikethrough.Strikethrough;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.gfm.tables.TableBlock;
import org.commonmark.ext.gfm.tables.TableCell;
import org.commonmark.ext.gfm.tables.TableHead;
import org.commonmark.ext.gfm.tables.TableRow;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.task.list.items.TaskListItemMarker;
import org.commonmark.ext.task.list.items.TaskListItemsExtension;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.Code;
import org.commonmark.node.Emphasis;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.LinkReferenceDefinition;
import org.commonmark.node.ListBlock;
import org.commonmark.node.ListItem;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.StrongEmphasis;
import org.commonmark.node.Text;
import org.commonmark.node.ThematicBreak;
import org.commonmark.parser.Parser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * What {@link MarkdownToPortableText} does, with commonmark-java for a parser: what it is compared with. A change to what
 * becomes of Markdown has to be made in both.
 */
final class CommonmarkToPortableText {

    static final List<Extension> EXTENSIONS = List.of(TablesExtension.create(), StrikethroughExtension.create(),
            AutolinkExtension.builder().linkTypes(AutolinkType.URL, AutolinkType.WWW).build(), TaskListItemsExtension.create());

    private static final Parser PARSER = Parser.builder()
            .extensions(EXTENSIONS)
            .postProcessor(new MailLinks())
            // Each is a level of recursion here; nobody writes that many.
            .maxOpenBlockParsers(200)
            .build();

    private final Keys keys;
    private final Html html;

    private CommonmarkToPortableText(Supplier<String> keys, Html html) {
        this.keys = new Keys(keys);
        this.html = html;
    }

    static List<Node> convert(String markdown) {
        return convert(markdown, null, Html.OBJECT);
    }

    /** @param keys where keys come from, or {@code null} for random ones */
    static List<Node> convert(String markdown, Supplier<String> keys, Html html) {
        return new CommonmarkToPortableText(keys, html).blocks(parse(markdown).getFirstChild());
    }

    static org.commonmark.node.Node parse(String markdown) {
        // A byte order mark is no text; the parser would take it for some, and a heading after it for a paragraph.
        return PARSER.parse(markdown.startsWith("\uFEFF") ? markdown.substring(1) : markdown);
    }

    /** {@code first} and the blocks after it. */
    private List<Node> blocks(org.commonmark.node.Node first) {
        List<Node> out = new ArrayList<>();
        for (var n = first; n != null; n = n.getNext()) {
            if (n instanceof Heading h) {
                out.add(text(h, "h" + h.getLevel()));
            } else if (n instanceof Paragraph p) {
                // An image alone is a block of its own, as `image::` is in AsciiDoc.
                out.add(p.getFirstChild() instanceof Image i && i.getNext() == null ? image(i, null) : text(p, "normal"));
            } else if (n instanceof ListBlock l) {
                list(l, 1, out);
            } else if (n instanceof FencedCodeBlock c) {
                String info = c.getInfo() == null ? "" : c.getInfo().strip();
                out.add(code(c.getLiteral(), info.isEmpty() ? null : info.split("\\s+")[0]));
            } else if (n instanceof IndentedCodeBlock c) {
                out.add(code(c.getLiteral(), null));
            } else if (n instanceof BlockQuote q) {
                out.add(q.getFirstChild() instanceof Paragraph p && p.getNext() == null
                        ? text(p, "blockquote") : object("quote").with("content", json(blocks(q.getFirstChild()))));
            } else if (n instanceof ThematicBreak) {
                out.add(object("horizontal-rule"));
            } else if (n instanceof TableBlock t) {
                out.add(table(t));
            } else if (n instanceof HtmlBlock h) {
                switch (html) {
                    case OBJECT -> out.add(object("html").with("html", h.getLiteral()));
                    case TEXT -> out.add(block("normal", List.of(span(h.getLiteral(), List.of())), List.of()));
                    case SKIP -> { }
                }
            }
            // Else the definition of a link, which its links have already.
        }
        return out;
    }

    private void list(ListBlock list, int level, List<Node> out) {
        boolean ordered = list instanceof OrderedList;
        int start = list instanceof OrderedList o && o.getMarkerStartNumber() != null ? o.getMarkerStartNumber() : 1;
        // Portable Text has items and no lists. So the first item says where a list starts that would go on with the
        // one before it: a numbered one by where it starts counting, one of bullets by an empty `list`, as in adoc-java.
        ListBlock before = listBefore(list);
        boolean says = ordered ? start != 1 || before != null : before != null && !(before instanceof OrderedList);
        for (var n = list.getFirstChild(); n != null; n = n.getNext()) {
            if (!(n instanceof ListItem item)) {
                continue;
            }
            var body = item.getFirstChild();
            Boolean checked = null;
            if (body instanceof TaskListItemMarker marker) {
                checked = marker.isChecked();
                body = body.getNext();
            }
            Block block = block("normal", List.of(), List.of());
            if (body instanceof Paragraph p) {
                block = text(p, "normal");
                body = body.getNext();
            }
            block = block.withList(ordered ? "number" : checked != null ? "task" : "bullet", level);
            if (checked != null) {
                block = block.with("checked", checked);
            }
            if (!list.isTight()) {
                block = block.with("loose", true);
            }
            if (says) {
                block = block.with("list", ordered ? Map.of("attributes", Map.of("start", String.valueOf(start))) : Map.of());
                says = false;
            }
            boolean onlyLists = true;
            for (var b = body; b != null; b = b.getNext()) {
                onlyLists &= b instanceof ListBlock;
            }
            if (onlyLists) {
                out.add(block);
                for (var b = body; b != null; b = b.getNext()) {
                    list((ListBlock) b, level + 1, out);
                }
            } else {
                out.add(block.with("content", json(blocks(body))));
            }
        }
    }

    /** The list right before {@code list}, with nothing between them that becomes a block; or {@code null}. */
    private ListBlock listBefore(ListBlock list) {
        var n = list.getPrevious();
        while (n instanceof LinkReferenceDefinition || n instanceof HtmlBlock && html == Html.SKIP) {
            n = n.getPrevious();
        }
        return n instanceof ListBlock l ? l : null;
    }

    private Node code(String code, String language) {
        return object("code").with("language", language)
                .with("code", code.endsWith("\n") ? code.substring(0, code.length() - 1) : code);
    }

    private Node table(TableBlock table) {
        List<Object> rows = new ArrayList<>();
        List<Object> alignment = new ArrayList<>();
        long header = 0;
        for (var part = table.getFirstChild(); part != null; part = part.getNext()) {
            for (var r = part.getFirstChild(); r != null; r = r.getNext()) {
                if (!(r instanceof TableRow)) {
                    continue;
                }
                List<Node> cells = new ArrayList<>();
                for (var c = r.getFirstChild(); c != null; c = c.getNext()) {
                    if (c instanceof TableCell cell) {
                        cells.add(object("cell").with("value", json(List.of(text(cell, "normal")))));
                        if (part instanceof TableHead) {
                            alignment.add(cell.getAlignment() == null ? null : cell.getAlignment().name().toLowerCase(Locale.ROOT));
                        }
                    }
                }
                rows.add(object("row").with("cells", json(cells)).toJson());
                header += part instanceof TableHead ? 1 : 0;
            }
        }
        return object("table").with("headerRows", header).with("alignment", alignment).with("rows", rows);
    }

    /** What is in {@code parent}, as a block of text. */
    private Block text(org.commonmark.node.Node parent, String style) {
        List<Node> children = new ArrayList<>();
        List<ObjectNode> markDefs = new ArrayList<>();
        inline(parent, List.of(), null, children, markDefs);
        return block(style, children, markDefs);
    }

    /** @param link where the link goes that this is in, or {@code null} */
    private void inline(org.commonmark.node.Node parent, List<String> marks, String link, List<Node> out,
            List<ObjectNode> markDefs) {
        for (var n = parent.getFirstChild(); n != null; n = n.getNext()) {
            if (n instanceof Text t) {
                // A line break here was written as `&#10;`, which is a space to HTML; in a span it would break the line.
                add(t.getLiteral().replace('\n', ' ').replace('\r', ' '), marks, out);
            } else if (n instanceof SoftLineBreak) {
                add(" ", marks, out);
            } else if (n instanceof HardLineBreak) {
                add("\n", marks, out);
            } else if (n instanceof Code c) {
                add(c.getLiteral(), and(marks, "code"), out);
            } else if (n instanceof Emphasis) {
                inline(n, and(marks, "em"), link, out, markDefs);
            } else if (n instanceof StrongEmphasis) {
                inline(n, and(marks, "strong"), link, out, markDefs);
            } else if (n instanceof Strikethrough) {
                inline(n, and(marks, "strike-through"), link, out, markDefs);
            } else if (n instanceof Link l) {
                ObjectNode definition = object("link").with("href", l.getDestination()).with("title", l.getTitle());
                markDefs.add(definition);
                inline(l, and(marks, definition.key()), l.getDestination(), out, markDefs);
            } else if (n instanceof Image i) {
                out.add(image(i, link).with("marks", marks.isEmpty() ? null : marks));
            } else if (n instanceof HtmlInline h) {
                switch (html) {
                    case OBJECT -> out.add(object("html").with("html", h.getLiteral()));
                    case TEXT -> add(h.getLiteral(), marks, out);
                    case SKIP -> { }
                }
            } else {
                inline(n, marks, link, out, markDefs);
            }
        }
    }

    private ObjectNode image(Image image, String link) {
        List<Node> alt = new ArrayList<>();
        inline(image, List.of(), null, alt, new ArrayList<>());
        StringBuilder text = new StringBuilder();
        for (Node n : alt) {
            text.append(n instanceof Span s ? s.text() : n instanceof ObjectNode o && o.string("alt") != null ? o.string("alt") : "");
        }
        return object("image").with("src", image.getDestination()).with("alt", text.length() == 0 ? null : text.toString())
                .with("title", image.getTitle()).with("link", link);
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

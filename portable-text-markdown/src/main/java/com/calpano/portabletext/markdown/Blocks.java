package com.calpano.portabletext.markdown;

import com.calpano.portabletext.markdown.Definitions.Definition;
import com.calpano.portabletext.markdown.MdNode.Kind;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the blocks of Markdown, line by line, and has {@link Inlines} read the text in them. The blocks that a line can
 * go on with are a stack. This follows commonmark-java, so that it does the same where the specification leaves it open.
 */
final class Blocks {

    /** Blocks in each other, at most. Each is a level of recursion later; nobody writes that many. */
    private static final int DEEPEST = 200;

    /** A block that is not at its end yet, and what has to be known of it until then. */
    private static final class Open {
        final MdNode node;
        /** The lines in it, if it has text. */
        final List<String> lines = new ArrayList<>();
        /** The lines of a paragraph. */
        final Definitions definitions;
        /** Of an item: how far what is in it is indented. Of code in a fence: how far that is. */
        int indent;
        /** Of an item: whether this line is blank, and the one before. */
        boolean blank;
        boolean blankBefore;
        /** Of a list: whether there was a blank line, and how many after it. */
        boolean hadBlank;
        int sinceBlank;
        /** Of code: how long its fence is, or 0 without one, and what it is made of. */
        int fence;
        char fenceChar;
        /** Of HTML: what ends it, and whether that was there. */
        List<String> ends;
        boolean ended;
        /** Of a table: how each column is aligned. */
        List<String> alignment;
        /** Of a table: whether a line that is not one of a table can be in it. */
        boolean lazy = true;

        Open(Kind kind) {
            node = new MdNode(kind);
            definitions = kind == Kind.PARAGRAPH ? new Definitions() : null;
        }

        boolean is(Kind kind) {
            return node.kind == kind;
        }

        boolean isContainer() {
            return is(Kind.DOCUMENT) || is(Kind.QUOTE) || is(Kind.ITEM) || node.isList();
        }

        /** Whether a line goes on with this, though what this is in does not go on. */
        boolean isLazy() {
            return is(Kind.PARAGRAPH) || is(Kind.TABLE) && lazy;
        }
    }

    private final List<Open> open = new ArrayList<>();
    /** Blocks at their end, whose text is still to be read: the links in it may be defined further down. */
    private final List<Open> closed = new ArrayList<>();
    private final Map<String, MdNode> links = new HashMap<>();

    private String line;
    private int index;
    /** Where {@link #index} is when tabs are spaces up to the next multiple of four. */
    private int column;
    /** Whether {@link #column} is within a tab, which is at {@link #index}. */
    private boolean inTab;

    /** The next character from {@link #index} on that is no space. */
    private int nextIndex;
    private int nextColumn;
    private int indent;
    private boolean blank;

    /** How many lines the blocks that {@link #start} gave take from the end of the paragraph before. */
    private int taken;

    private Blocks() {}

    static MdNode parse(String markdown) {
        Blocks blocks = new Blocks();
        Open document = new Open(Kind.DOCUMENT);
        blocks.open.add(document);
        int from = 0;
        for (int i = 0; i < markdown.length(); i++) {
            char c = markdown.charAt(i);
            if (c == '\n' || c == '\r') {
                blocks.line(markdown.substring(from, i));
                if (c == '\r' && i + 1 < markdown.length() && markdown.charAt(i + 1) == '\n') {
                    i++;
                }
                from = i + 1;
            }
        }
        if (from < markdown.length()) {
            blocks.line(markdown.substring(from));
        }
        blocks.close(blocks.open.size());
        blocks.readText();
        return document.node;
    }

    private Open last() {
        return open.get(open.size() - 1);
    }

    // ------------------------------------------------------------------ a line

    private void line(String text) {
        line = text.replace('\0', '\ufffd');
        index = 0;
        column = 0;
        inTab = false;
        int matches = 1;
        while (matches < open.size()) {
            Open block = open.get(matches);
            findNext();
            if (block.fence > 0 && indent < 4 && endsFence(block)) {
                close(open.size() - matches);
                return;
            }
            if (!goesOn(block)) {
                break;
            }
            matches++;
        }

        int unmatched = open.size() - matches;
        Open block = open.get(matches - 1);
        boolean started = false;
        boolean canStart = block.is(Kind.PARAGRAPH) || block.isContainer();
        while (canStart) {
            findNext();
            List<Open> blocks = blank ? null : start(block);
            if (blocks == null) {
                toIndex(nextIndex);
                break;
            }
            started = true;
            close(unmatched);
            unmatched = 0;
            if (taken > 0) {
                last().definitions.removeLastLines(taken);
                close(1);
            }
            for (Open next : blocks) {
                add(next);
                block = next;
            }
            canStart = block.isContainer();
        }

        if (!started && !blank && last().isLazy()) {
            addLine();
            return;
        }
        close(unmatched);
        if (!block.isContainer()) {
            addLine();
        } else if (!blank) {
            add(new Open(Kind.PARAGRAPH));
            addLine();
        }
    }

    private void findNext() {
        int i = index;
        int c = column;
        while (i < line.length() && Chars.isBlank(line.charAt(i))) {
            c += line.charAt(i) == '\t' ? 4 - c % 4 : 1;
            i++;
        }
        blank = i == line.length();
        nextIndex = i;
        nextColumn = c;
        indent = c - column;
    }

    private void toIndex(int target) {
        if (target == index) {
            return;
        }
        if (target >= nextIndex) {
            index = nextIndex;
            column = nextColumn;
        }
        while (index < target && index < line.length()) {
            advance();
        }
        inTab = false;
    }

    private void toColumn(int target) {
        if (target >= nextColumn) {
            index = nextIndex;
            column = nextColumn;
        }
        while (column < target && index < line.length()) {
            advance();
        }
        inTab = column > target;
        if (inTab) {
            index--;
            column = target;
        }
    }

    private void advance() {
        column += line.charAt(index) == '\t' ? 4 - column % 4 : 1;
        index++;
    }

    /** Adds what is left of the line to the last block. */
    private void addLine() {
        String rest = inTab ? "    ".substring(column % 4) + line.substring(index + 1) : line.substring(index);
        Open block = last();
        if (block.is(Kind.PARAGRAPH)) {
            block.definitions.add(rest);
        } else if (!block.is(Kind.HEADING) && !block.is(Kind.RULE)) {
            block.lines.add(rest);
            block.ended |= block.ends != null && HtmlBlocks.endsIn(rest, block.ends);
        }
    }

    // ------------------------------------------------------------------ whether a block goes on

    /** Whether a block goes on in this line; if so, goes over what says that. */
    private boolean goesOn(Open block) {
        switch (block.node.kind) {
            case PARAGRAPH:
                return !blank;
            case QUOTE:
                if (!isQuote()) {
                    return false;
                }
                skipQuote();
                return true;
            case BULLETS, NUMBERS:
                if (blank) {
                    block.hadBlank = true;
                    block.sinceBlank = 0;
                } else if (block.hadBlank) {
                    block.sinceBlank++;
                }
                return true;
            case ITEM:
                block.blankBefore = block.blank;
                block.blank = blank;
                if (blank) {
                    toIndex(nextIndex);
                    // An item may begin with a blank line, but not with two.
                    return block.node.first != null;
                }
                if (indent >= block.indent) {
                    toColumn(column + block.indent);
                    return true;
                }
                return false;
            case CODE_BLOCK:
                if (block.fence > 0) {
                    int i = index;
                    while (i < index + block.indent && i < line.length() && line.charAt(i) == ' ') {
                        i++;
                    }
                    toIndex(i);
                    return true;
                }
                if (indent >= 4) {
                    toColumn(column + 4);
                    return true;
                }
                if (blank) {
                    toIndex(nextIndex);
                }
                return blank;
            case HTML_BLOCK:
                return !block.ended && !(blank && block.ends.isEmpty());
            case TABLE:
                int pipe = line.indexOf('|', nextIndex);
                if (pipe == nextIndex && Chars.skipBlanks(line, pipe + 1) == line.length()) {
                    // A pipe alone ends the table, and is not in it.
                    block.lazy = false;
                    return false;
                }
                return pipe >= 0;
            default:
                return false;
        }
    }

    private boolean endsFence(Open code) {
        int end = Chars.skip(code.fenceChar, line, nextIndex);
        return end - nextIndex >= code.fence && Chars.skipBlanks(line, end) == line.length();
    }

    private boolean isQuote() {
        return indent < 4 && nextIndex < line.length() && line.charAt(nextIndex) == '>';
    }

    private void skipQuote() {
        boolean space = nextIndex + 1 < line.length() && Chars.isBlank(line.charAt(nextIndex + 1));
        toColumn(nextColumn + (space ? 2 : 1));
    }

    // ------------------------------------------------------------------ whether a block begins

    /**
     * The blocks that begin here, each in the one before, or {@code null}. Goes over what says so.
     *
     * @param in the block that the line goes on with
     */
    private List<Open> start(Open in) {
        taken = 0;
        if (open.size() > DEEPEST) {
            return null;
        }
        List<String> paragraph = in.is(Kind.PARAGRAPH) ? in.definitions.lines() : List.of();
        if (!paragraph.isEmpty()) {
            Open table = table(paragraph.get(paragraph.size() - 1));
            if (table != null) {
                return List.of(table);
            }
        }
        if (indent >= 4) {
            if (last().is(Kind.PARAGRAPH)) {
                return null;
            }
            toColumn(column + 4);
            return List.of(new Open(Kind.CODE_BLOCK));
        }
        char c = line.charAt(nextIndex);
        if (c == '>') {
            skipQuote();
            return List.of(new Open(Kind.QUOTE));
        }
        Open block = c == '#' ? heading() : null;
        if (block == null && (c == '=' || c == '-') && !paragraph.isEmpty()) {
            block = underlined(c, paragraph);
        }
        if (block == null && (c == '`' || c == '~')) {
            block = fence(c);
        }
        if (block == null && c == '<') {
            List<String> ends = HtmlBlocks.ends(line, nextIndex, !in.is(Kind.PARAGRAPH) && !last().isLazy());
            if (ends != null) {
                block = new Open(Kind.HTML_BLOCK);
                block.ends = ends;
            }
        }
        if (block == null && (c == '-' || c == '_' || c == '*') && isRule(c)) {
            block = new Open(Kind.RULE);
            toIndex(line.length());
        }
        return block != null ? List.of(block) : list(in);
    }

    private Open table(String header) {
        if (header.indexOf('|') < 0) {
            return null;
        }
        List<String> alignment = TableLines.alignment(line, index);
        if (alignment == null || alignment.size() < TableLines.cells(header).size()) {
            return null;
        }
        Open table = new Open(Kind.TABLE);
        table.alignment = alignment;
        table.lines.add(header);
        taken = 1;
        return table;
    }

    /** A heading after {@code #}. */
    private Open heading() {
        int from = Chars.skip('#', line, nextIndex);
        int level = from - nextIndex;
        if (level > 6 || from < line.length() && !Chars.isBlank(line.charAt(from))) {
            return null;
        }
        while (from < line.length() && Chars.isSpace(line.charAt(from))) {
            from++;
        }
        // More # at the end do not count, if there is a space before them.
        int end = from;
        boolean canEnd = true;
        for (int i = from; i < line.length(); ) {
            char c = line.charAt(i);
            if (c == '#' && canEnd) {
                int after = Chars.skip('#', line, i);
                i = after;
                while (i < line.length() && Chars.isSpace(line.charAt(i))) {
                    i++;
                }
                canEnd = i > after;
                end = i < line.length() ? i : end;
            } else {
                canEnd = Chars.isBlank(c);
                i++;
                end = canEnd ? end : i;
            }
        }
        Open heading = new Open(Kind.HEADING);
        heading.node.number = level;
        heading.lines.add(line.substring(from, end));
        toIndex(line.length());
        return heading;
    }

    /** A heading of the paragraph before, by {@code ===} or {@code ---} below it. */
    private Open underlined(char c, List<String> paragraph) {
        if (Chars.skipBlanks(line, Chars.skip(c, line, nextIndex)) < line.length()) {
            return null;
        }
        Open heading = new Open(Kind.HEADING);
        heading.node.number = c == '=' ? 1 : 2;
        heading.lines.addAll(paragraph);
        taken = paragraph.size();
        toIndex(line.length());
        return heading;
    }

    private Open fence(char c) {
        int end = Chars.skip(c, line, nextIndex);
        if (end - nextIndex < 3 || c == '`' && line.indexOf('`', end) >= 0) {
            return null;
        }
        Open code = new Open(Kind.CODE_BLOCK);
        code.fenceChar = c;
        code.fence = end - nextIndex;
        code.indent = indent;
        toIndex(end);
        return code;
    }

    private boolean isRule(char c) {
        int count = 0;
        for (int i = nextIndex; i < line.length(); i++) {
            if (line.charAt(i) == c) {
                count++;
            } else if (!Chars.isBlank(line.charAt(i))) {
                return false;
            }
        }
        return count >= 3;
    }

    /** An item, with the list it is in if that begins here too. */
    private List<Open> list(Open in) {
        int end = nextIndex;
        while (end < line.length() && Chars.isDigit(line.charAt(end))) {
            end++;
        }
        int digits = end - nextIndex;
        if (digits > 9 || end == line.length()) {
            return null;
        }
        char marker = line.charAt(end);
        if (digits > 0 ? marker != '.' && marker != ')' : marker != '-' && marker != '*' && marker != '+') {
            return null;
        }
        end++;
        if (end < line.length() && !Chars.isBlank(line.charAt(end))) {
            return null;
        }
        Kind kind = digits > 0 ? Kind.NUMBERS : Kind.BULLETS;
        int number = digits > 0 ? Integer.parseInt(line.substring(nextIndex, end - 1)) : 0;

        int afterMarker = nextColumn + end - nextIndex;
        int content = afterMarker;
        int i = end;
        while (i < line.length() && Chars.isBlank(line.charAt(i))) {
            content += line.charAt(i) == '\t' ? 4 - content % 4 : 1;
            i++;
        }
        boolean empty = i == line.length();
        if (in.is(Kind.PARAGRAPH) && (empty || kind == Kind.NUMBERS && number != 1)) {
            return null;
        }
        if (empty || content - afterMarker > 4) {
            // What is in the item is code, or begins in the next line.
            content = afterMarker + 1;
        }
        Open item = new Open(Kind.ITEM);
        item.indent = content - column;
        toColumn(content);
        if (in.is(kind) && in.node.marker == marker) {
            return List.of(item);
        }
        Open list = new Open(kind);
        list.node.marker = marker;
        list.node.number = number;
        return List.of(list, item);
    }

    // ------------------------------------------------------------------ the stack

    private void add(Open block) {
        while (!contains(last(), block)) {
            close(1);
        }
        last().node.append(block.node);
        open.add(block);
    }

    /** Whether {@code block} can be in {@code in}. If so, a blank line before it is one between items, or in one. */
    private static boolean contains(Open in, Open block) {
        if (in.node.isList()) {
            if (!block.is(Kind.ITEM)) {
                return false;
            }
            if (in.hadBlank && in.sinceBlank == 1) {
                in.node.loose = true;
                in.hadBlank = false;
            }
            return true;
        }
        if (in.is(Kind.ITEM) && in.blankBefore) {
            in.node.parent.loose = true;
        }
        return in.isContainer();
    }

    private void close(int count) {
        for (int i = 0; i < count; i++) {
            Open block = open.remove(open.size() - 1);
            close(block);
            closed.add(block);
        }
    }

    private void close(Open block) {
        if (block.is(Kind.PARAGRAPH)) {
            for (Definition definition : block.definitions.end()) {
                links.putIfAbsent(Chars.label(definition.label()), definition.node());
                block.node.insertBefore(definition.node());
            }
            if (block.definitions.lines().isEmpty()) {
                block.node.unlink();
            }
        } else if (block.is(Kind.HTML_BLOCK)) {
            block.node.text = String.join("\n", block.lines);
        } else if (block.is(Kind.CODE_BLOCK)) {
            int from = 0;
            int to = block.lines.size();
            if (block.fence > 0) {
                block.node.title = Chars.unescape(block.lines.get(0).trim());
                from = 1;
            } else {
                while (to > 0 && Chars.skipBlanks(block.lines.get(to - 1), 0) == block.lines.get(to - 1).length()) {
                    to--;
                }
            }
            StringBuilder code = new StringBuilder();
            for (int i = from; i < to; i++) {
                code.append(block.lines.get(i)).append('\n');
            }
            block.node.text = code.toString();
        }
    }

    // ------------------------------------------------------------------ the text in blocks

    private void readText() {
        for (Open block : closed) {
            if (block.is(Kind.PARAGRAPH)) {
                Inlines.parse(String.join("\n", block.definitions.lines()), block.node, links);
            } else if (block.is(Kind.HEADING)) {
                Inlines.parse(String.join("\n", block.lines), block.node, links);
            } else if (block.is(Kind.TABLE)) {
                readTable(block);
            }
        }
    }

    private void readTable(Open table) {
        int columns = 0;
        for (int r = 0; r < table.lines.size(); r++) {
            if (r == 1) {
                // The line that says how columns are aligned.
                continue;
            }
            List<String> cells = TableLines.cells(table.lines.get(r));
            columns = r == 0 ? cells.size() : columns;
            MdNode row = new MdNode(Kind.ROW);
            for (int c = 0; c < columns; c++) {
                String text = c < cells.size() ? cells.get(c) : "";
                int from = Chars.skipBlanks(text, 0);
                MdNode cell = new MdNode(Kind.CELL, table.alignment.get(c));
                Inlines.parse(text.substring(from, Chars.endWithoutBlanks(text, from)), cell, links);
                row.append(cell);
            }
            table.node.append(row);
        }
    }
}

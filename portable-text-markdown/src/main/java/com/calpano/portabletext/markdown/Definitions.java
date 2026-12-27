package com.calpano.portabletext.markdown;

import com.calpano.portabletext.markdown.MdNode.Kind;

import java.util.ArrayList;
import java.util.List;

/**
 * The lines of a paragraph, of which the first may be definitions such as {@code [label]: target "title"}. It is read
 * line by line, since what comes after a definition can begin another kind of block.
 */
final class Definitions {

    private enum State { START, LABEL, TARGET, TITLE_START, TITLE, PARAGRAPH }

    /** @param label as it is written */
    record Definition(String label, MdNode node) {}

    /** The lines that are no definition, as far as is known. */
    private final List<String> lines = new ArrayList<>();
    private final List<Definition> done = new ArrayList<>();
    private State state = State.START;
    private StringBuilder label;
    private String target;
    private StringBuilder title;
    private char titleEnd;
    /** Whether what was read is a definition, even if no title follows. */
    private boolean valid;

    void add(String line) {
        lines.add(line);
        if (state == State.PARAGRAPH) {
            return;
        }
        Scan scan = new Scan(line);
        while (scan.more()) {
            boolean good = switch (state) {
                case START -> start(scan);
                case LABEL -> label(scan);
                case TARGET -> target(scan);
                case TITLE_START -> titleStart(scan);
                case TITLE -> title(scan);
                case PARAGRAPH -> false;
            };
            if (!good) {
                state = State.PARAGRAPH;
                finish();
                return;
            }
        }
    }

    List<String> lines() {
        return lines;
    }

    void removeLastLines(int count) {
        for (int i = 0; i < count && !lines.isEmpty(); i++) {
            lines.remove(lines.size() - 1);
        }
    }

    /** All definitions. No line can be added after this. */
    List<Definition> end() {
        finish();
        return done;
    }

    private boolean start(Scan scan) {
        finish();
        scan.space();
        if (!scan.skip('[')) {
            return false;
        }
        state = State.LABEL;
        label = new StringBuilder();
        if (!scan.more()) {
            label.append('\n');
        }
        return true;
    }

    private boolean label(Scan scan) {
        int from = scan.at;
        if (!scan.label()) {
            return false;
        }
        label.append(scan.text, from, scan.at);
        if (!scan.more()) {
            label.append('\n');
            return true;
        }
        if (!scan.skip(']') || !scan.skip(':') || label.length() > 999 || Chars.label(label.toString()).isEmpty()) {
            return false;
        }
        state = State.TARGET;
        scan.space();
        return true;
    }

    private boolean target(Scan scan) {
        scan.space();
        target = scan.target();
        if (target == null) {
            return false;
        }
        int space = scan.space();
        if (!scan.more()) {
            valid = true;
            lines.clear();
        } else if (space == 0) {
            return false;
        }
        state = State.TITLE_START;
        return true;
    }

    private boolean titleStart(Scan scan) {
        scan.space();
        titleEnd = Scan.titleEnd(scan.peek());
        if (titleEnd == Scan.END) {
            state = State.START;
            return true;
        }
        state = State.TITLE;
        title = new StringBuilder();
        scan.at++;
        if (!scan.more()) {
            title.append('\n');
        }
        return true;
    }

    private boolean title(Scan scan) {
        int from = scan.at;
        if (!scan.title(titleEnd)) {
            title = null;
            return false;
        }
        title.append(scan.text, from, scan.at);
        if (!scan.more()) {
            title.append('\n');
            return true;
        }
        scan.at++;
        scan.space();
        if (scan.more()) {
            title = null;
            return false;
        }
        valid = true;
        lines.clear();
        state = State.START;
        return true;
    }

    private void finish() {
        if (!valid) {
            return;
        }
        String unescaped = state != State.TITLE && title != null ? Chars.unescape(title.toString()) : null;
        done.add(new Definition(label.toString(), MdNode.link(Kind.DEFINITION, Chars.unescape(target), unescaped)));
        label = null;
        valid = false;
        target = null;
        title = null;
    }
}

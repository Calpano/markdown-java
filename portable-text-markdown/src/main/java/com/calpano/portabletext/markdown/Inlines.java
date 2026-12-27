package com.calpano.portabletext.markdown;

import com.calpano.portabletext.markdown.MdNode.Kind;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads what is in lines of text: marks, links, images, code and HTML. First each run of {@code *}, {@code _} and
 * {@code ~} and each bracket is text; when what ends them is found, what is between moves into a node. That is the
 * algorithm that the specification of CommonMark describes, and this follows commonmark-java's form of it.
 */
final class Inlines {

    /** Marks, links and images in each other, at most. */
    private static final int DEEPEST = 100;

    /** A run of characters such as {@code **} that may begin or end marks. */
    private static final class Run {
        final char c;
        /** A node for each character that is not used yet. */
        final List<MdNode> nodes;
        final int length;
        final boolean opens;
        final boolean closes;
        Run previous;
        Run next;

        Run(char c, List<MdNode> nodes, boolean opens, boolean closes) {
            this.c = c;
            this.nodes = nodes;
            this.length = nodes.size();
            this.opens = opens;
            this.closes = closes;
        }

        MdNode innerOpener() {
            return nodes.get(nodes.size() - 1);
        }
    }

    /** A {@code [} or {@code ![} that may begin a link or image. */
    private static final class Bracket {
        /** The {@code !}, or {@code null}. */
        final MdNode bang;
        final MdNode node;
        /** Where the text in it begins. */
        final int from;
        final Bracket previous;
        final Run runBefore;
        /** No link can be in a link. */
        boolean allowed = true;
        boolean bracketAfter;
        int depth;

        Bracket(MdNode bang, MdNode node, int from, Bracket previous, Run runBefore) {
            this.bang = bang;
            this.node = node;
            this.from = from;
            this.previous = previous;
            this.runBefore = runBefore;
        }
    }

    private final Scan scan;
    private final Map<String, MdNode> links;
    private Run lastRun;
    private Bracket lastBracket;
    private int spacesBeforeBreak;

    /** Where runs of backticks are, by their length, the last of each; complete once one was looked for to the end. */
    private final Map<Integer, Integer> backticks = new HashMap<>();
    private boolean allBackticks;

    // What was looked for to the end of the text and is not there: so it is not looked for again and again.
    private boolean noInstructionEnd;
    private boolean noCommentEnd;
    private boolean noCdataEnd;
    private boolean noDeclarationEnd;

    private Inlines(String text, Map<String, MdNode> links) {
        this.scan = new Scan(text);
        this.links = links;
    }

    /** @param links where links go, by the {@link Chars#label} */
    static void parse(String text, MdNode parent, Map<String, MdNode> links) {
        Inlines inlines = new Inlines(text, links);
        while (inlines.scan.more()) {
            inlines.next(parent);
        }
        inlines.marks(null);
        joinText(parent);
    }

    private static MdNode text(String text) {
        return new MdNode(Kind.TEXT, text);
    }

    private static boolean isSpecial(char c) {
        return switch (c) {
            case '[', ']', '!', '\n', '\\', '`', '&', '<', '*', '_', '~' -> true;
            default -> false;
        };
    }

    private void next(MdNode parent) {
        int from = scan.at;
        char c = scan.peek();
        MdNode node = switch (c) {
            case '[' -> {
                scan.at++;
                MdNode bracket = text("[");
                addBracket(null, bracket);
                yield bracket;
            }
            case ']' -> closeBracket();
            case '\n' -> {
                scan.at++;
                MdNode end = new MdNode(spacesBeforeBreak >= 2 ? Kind.HARD_BREAK : Kind.SOFT_BREAK);
                spacesBeforeBreak = 0;
                yield end;
            }
            case '!' -> {
                if (!scan.skip("![")) {
                    yield null;
                }
                MdNode bang = text("!");
                parent.append(bang);
                MdNode bracket = text("[");
                addBracket(bang, bracket);
                yield bracket;
            }
            case '\\' -> backslash();
            case '`' -> code();
            case '&' -> {
                int end = Chars.entityEnd(scan.text, from);
                if (end < 0) {
                    yield null;
                }
                scan.at = end;
                yield text(Chars.entity(scan.text.substring(from, end)));
            }
            case '<' -> {
                MdNode link = address();
                if (link == null) {
                    scan.at = from;
                    link = html() ? new MdNode(Kind.HTML, scan.text.substring(from, scan.at)) : null;
                }
                yield link;
            }
            case '*', '_', '~' -> {
                run(c, parent);
                yield parent.last;
            }
            default -> null;
        };
        if (node == null) {
            scan.at = from;
            node = plain();
        }
        if (node.parent != parent) {
            parent.append(node);
        }
    }

    /** Text up to the next character that may be more than that. */
    private MdNode plain() {
        int from = scan.at++;
        while (scan.more() && !isSpecial(scan.peek())) {
            scan.at++;
        }
        int end = scan.at;
        if (!scan.more()) {
            while (end > from && Chars.isBlank(scan.text.charAt(end - 1))) {
                end--;
            }
        } else if (scan.peek() == '\n') {
            while (end > from && scan.text.charAt(end - 1) == ' ') {
                end--;
            }
            spacesBeforeBreak = scan.at - end;
        }
        return text(scan.text.substring(from, end));
    }

    private MdNode backslash() {
        scan.at++;
        if (scan.skip('\n')) {
            return new MdNode(Kind.HARD_BREAK);
        }
        if (Chars.isEscapable(scan.peek())) {
            return text(String.valueOf(scan.text.charAt(scan.at++)));
        }
        return text("\\");
    }

    private MdNode code() {
        int start = scan.at;
        int length = scan.skipAll('`');
        int from = scan.at;
        Integer known = allBackticks ? backticks.get(length) : null;
        if (!allBackticks || known != null && known > start) {
            while (scan.find('`')) {
                int end = scan.at;
                int found = scan.skipAll('`');
                if (!allBackticks) {
                    backticks.put(found, end);
                }
                if (found == length) {
                    return new MdNode(Kind.CODE, withoutPadding(scan.text.substring(from, end).replace('\n', ' ')));
                }
            }
            allBackticks = true;
        }
        scan.at = from;
        return text(scan.text.substring(start, from));
    }

    /** Without a space at both ends, which is there where the code itself begins or ends with a backtick. */
    private static String withoutPadding(String code) {
        boolean padded = code.length() >= 3 && code.charAt(0) == ' ' && code.charAt(code.length() - 1) == ' '
                && Chars.skip(' ', code, 0) < code.length();
        return padded ? code.substring(1, code.length() - 1) : code;
    }

    // ------------------------------------------------------------------ in <>

    /** A link such as {@code <https://example.com>}, or {@code null}. */
    private MdNode address() {
        int from = ++scan.at;
        while (scan.more() && scan.peek() != '<' && scan.peek() != '>') {
            scan.at++;
        }
        String content = scan.text.substring(from, scan.at);
        if (content.isEmpty() || !scan.skip('>')) {
            return null;
        }
        String target = isUri(content) ? content : isMail(content) ? "mailto:" + content : null;
        if (target == null) {
            return null;
        }
        MdNode link = MdNode.link(Kind.LINK, target, null);
        link.append(text(content));
        return link;
    }

    private static boolean isUri(String s) {
        int i = 0;
        while (i < s.length() && (Chars.isLetterOrDigit(s.charAt(i)) || ".+-".indexOf(s.charAt(i)) >= 0)) {
            i++;
        }
        if (i < 2 || i > 32 || !Chars.isLetter(s.charAt(0)) || i == s.length() || s.charAt(i) != ':') {
            return false;
        }
        for (; i < s.length(); i++) {
            if (s.charAt(i) <= ' ') {
                return false;
            }
        }
        return true;
    }

    private static boolean isMail(String s) {
        int at = s.indexOf('@');
        if (at < 1) {
            return false;
        }
        for (int i = 0; i < at; i++) {
            if (!Chars.isLetterOrDigit(s.charAt(i)) && ".!#$%&'*+/=?^_`{|}~-".indexOf(s.charAt(i)) < 0) {
                return false;
            }
        }
        for (int from = at + 1; from <= s.length(); ) {
            int dot = s.indexOf('.', from);
            int end = dot < 0 ? s.length() : dot;
            if (end == from || end - from > 63 || s.charAt(from) == '-' || s.charAt(end - 1) == '-') {
                return false;
            }
            for (int i = from; i < end; i++) {
                if (!Chars.isLetterOrDigit(s.charAt(i)) && s.charAt(i) != '-') {
                    return false;
                }
            }
            from = end + 1;
        }
        return true;
    }

    /** Goes over a tag, a comment or the like; where there is none, the place is anywhere. */
    private boolean html() {
        String s = scan.text;
        int at = scan.at;
        if (s.startsWith("</", at)) {
            return HtmlBlocks.closingTag(scan);
        }
        if (s.startsWith("<?", at)) {
            noInstructionEnd = noInstructionEnd || !to("?>", at + 2);
            return !noInstructionEnd;
        }
        if (s.startsWith("<!--", at)) {
            if (noCommentEnd) {
                return false;
            }
            scan.at = at + 4;
            if (scan.skip('>') || scan.skip("->")) {
                return true;
            }
            noCommentEnd = !to("-->", at + 4);
            return !noCommentEnd;
        }
        if (s.startsWith("<![CDATA[", at)) {
            noCdataEnd = noCdataEnd || !to("]]>", at + 9);
            return !noCdataEnd;
        }
        if (s.startsWith("<!", at)) {
            if (at + 2 == s.length() || !Chars.isLetter(s.charAt(at + 2))) {
                return false;
            }
            noDeclarationEnd = noDeclarationEnd || !to(">", at + 3);
            return !noDeclarationEnd;
        }
        return HtmlBlocks.openTag(scan);
    }

    /** Goes after the next {@code end}, if there is one. */
    private boolean to(String end, int from) {
        int found = scan.text.indexOf(end, from);
        scan.at = found < 0 ? scan.at : found + end.length();
        return found >= 0;
    }

    // ------------------------------------------------------------------ links and images

    private void addBracket(MdNode bang, MdNode node) {
        if (lastBracket != null) {
            lastBracket.bracketAfter = true;
        }
        lastBracket = new Bracket(bang, node, scan.at, lastBracket, lastRun);
    }

    private void removeBracket() {
        int depth = lastBracket.depth;
        lastBracket = lastBracket.previous;
        if (lastBracket != null) {
            lastBracket.depth = Math.max(lastBracket.depth, depth);
        }
    }

    /** The link or image that ends here, or text. */
    private MdNode closeBracket() {
        int end = scan.at++;
        Bracket opener = lastBracket;
        if (opener != null) {
            MdNode link = opener.allowed && opener.depth < DEEPEST ? link(opener, end) : null;
            if (link != null) {
                return link;
            }
            scan.at = end + 1;
            removeBracket();
        }
        return text("]");
    }

    private MdNode link(Bracket opener, int end) {
        Kind kind = opener.bang == null ? Kind.LINK : Kind.IMAGE;
        MdNode link = targetInParentheses(kind);
        if (link == null) {
            scan.at = end + 1;
            String label = label();
            if (label == null) {
                scan.at = end + 1;
            }
            if (label == null || label.isEmpty()) {
                if (opener.bracketAfter && opener.bang == null) {
                    return null;
                }
                label = scan.text.substring(opener.from, end);
            }
            MdNode definition = links.get(Chars.label(label));
            if (definition == null) {
                return null;
            }
            link = MdNode.link(kind, definition.text, definition.title);
        }
        for (MdNode n = opener.node.next; n != null; ) {
            MdNode next = n.next;
            link.append(n);
            n = next;
        }
        marks(opener.runBefore);
        joinText(link);
        if (opener.bang != null) {
            opener.bang.unlink();
        }
        opener.node.unlink();
        removeBracket();
        setDepth(link, opener.depth + 1);
        if (opener.bang == null) {
            for (Bracket b = lastBracket; b != null; b = b.previous) {
                b.allowed &= b.bang != null;
            }
        }
        return link;
    }

    /** A link to what is in {@code (target "title")}, or {@code null}. */
    private MdNode targetInParentheses(Kind kind) {
        if (!scan.skip('(')) {
            return null;
        }
        scan.space();
        String target = scan.target();
        if (target == null) {
            return null;
        }
        String title = null;
        if (scan.space() > 0) {
            char end = Scan.titleEnd(scan.peek());
            if (end != Scan.END) {
                int from = ++scan.at;
                if (!scan.title(end) || !scan.more()) {
                    return null;
                }
                title = Chars.unescape(scan.text.substring(from, scan.at++));
            }
            scan.space();
        }
        return scan.skip(')') ? MdNode.link(kind, Chars.unescape(target), title) : null;
    }

    /** What is in {@code [label]}, or {@code null}. */
    private String label() {
        if (!scan.skip('[')) {
            return null;
        }
        int from = scan.at;
        if (!scan.label() || !scan.more() || scan.at - from > 999) {
            return null;
        }
        return scan.text.substring(from, scan.at++);
    }

    // ------------------------------------------------------------------ marks

    private void run(char c, MdNode parent) {
        int from = scan.at;
        int length = scan.skipAll(c);
        List<MdNode> nodes = new ArrayList<>();
        for (int i = 0; i < length; i++) {
            MdNode node = text(String.valueOf(c));
            nodes.add(node);
            parent.append(node);
        }
        int before = before(from);
        int after = after(scan.at);
        // The ends of the text are like space, and like punctuation.
        boolean spaceBefore = before == 0 || Chars.isUnicodeSpace(before);
        boolean spaceAfter = after == 0 || Chars.isUnicodeSpace(after);
        boolean punctuationBefore = before == 0 || Chars.isPunctuation(before);
        boolean punctuationAfter = after == 0 || Chars.isPunctuation(after);
        boolean left = !spaceAfter && (!punctuationAfter || spaceBefore || punctuationBefore);
        boolean right = !spaceBefore && (!punctuationBefore || spaceAfter || punctuationAfter);
        boolean opens = c == '_' ? left && (!right || punctuationBefore) : left;
        boolean closes = c == '_' ? right && (!left || punctuationAfter) : right;
        Run run = new Run(c, nodes, opens, closes);
        run.previous = lastRun;
        if (lastRun != null) {
            lastRun.next = run;
        }
        lastRun = run;
    }

    /** The code point before {@code at}, or 0 at the beginning. */
    private int before(int at) {
        if (at == 0) {
            return 0;
        }
        char c = scan.text.charAt(at - 1);
        return Character.isLowSurrogate(c) && at > 1 && Character.isHighSurrogate(scan.text.charAt(at - 2))
                ? Character.toCodePoint(scan.text.charAt(at - 2), c) : c;
    }

    /** The code point at {@code at}, or 0 at the end. */
    private int after(int at) {
        if (at == scan.text.length()) {
            return 0;
        }
        char c = scan.text.charAt(at);
        return Character.isHighSurrogate(c) && at + 1 < scan.text.length() && Character.isLowSurrogate(scan.text.charAt(at + 1))
                ? Character.toCodePoint(c, scan.text.charAt(at + 1)) : c;
    }

    /** Makes marks of the runs after {@code bottom}. No more can end them. */
    private void marks(Run bottom) {
        // For each kind of run that ends marks: before which nothing begins them, as was found already.
        Map<Integer, Run> bottoms = new HashMap<>();
        Run closer = lastRun;
        while (closer != null && closer.previous != bottom) {
            closer = closer.previous;
        }
        while (closer != null) {
            if (!closer.closes) {
                closer = closer.next;
                continue;
            }
            int kind = closer.c * 6 + closer.length % 3 + (closer.opens ? 3 : 0);
            Run searched = bottoms.get(kind);
            int depth = 0;
            MdNode end = closer.nodes.get(0);
            Run opener = closer.previous;
            MdNode mark = null;
            while (opener != null && opener != bottom && opener != searched) {
                depth = Math.max(depth, depth(opener.innerOpener().next, end));
                end = opener.innerOpener();
                if (depth >= DEEPEST) {
                    break;
                }
                mark = opener.opens && opener.c == closer.c ? mark(opener, closer) : null;
                if (mark != null) {
                    break;
                }
                opener = opener.previous;
            }
            if (mark == null) {
                bottoms.put(kind, closer.previous);
                if (!closer.opens) {
                    remove(closer);
                }
                closer = closer.next;
                continue;
            }
            for (Run r = closer.previous; r != opener; r = r.previous) {
                remove(r);
            }
            setDepth(mark, depth + 1);
            if (opener.nodes.isEmpty()) {
                remove(opener);
            }
            if (closer.nodes.isEmpty()) {
                remove(closer);
                closer = closer.next;
            }
        }
        while (lastRun != null && lastRun != bottom) {
            remove(lastRun);
        }
    }

    /** Moves what is between two runs into a mark, and takes the characters for that from the runs; or {@code null}. */
    private static MdNode mark(Run opener, Run closer) {
        int left = opener.nodes.size();
        int right = closer.nodes.size();
        int used;
        Kind kind;
        if (opener.c == '~') {
            if (left != right || left > 2) {
                return null;
            }
            used = left;
            kind = Kind.STRIKE;
        } else {
            if ((opener.closes || closer.opens) && closer.length % 3 != 0 && (opener.length + closer.length) % 3 == 0) {
                return null;
            }
            used = left >= 2 && right >= 2 ? 2 : 1;
            kind = used == 2 ? Kind.STRONG : Kind.EMPHASIS;
        }
        MdNode mark = new MdNode(kind);
        MdNode before = opener.innerOpener();
        MdNode after = closer.nodes.get(0);
        while (before.next != after) {
            mark.append(before.next);
        }
        before.insertAfter(mark);
        for (int i = 0; i < used; i++) {
            opener.nodes.remove(opener.nodes.size() - 1).unlink();
            closer.nodes.remove(0).unlink();
        }
        return mark;
    }

    private void remove(Run run) {
        if (run.previous != null) {
            run.previous.next = run.next;
        }
        if (run.next == null) {
            lastRun = run.previous;
        } else {
            run.next.previous = run.previous;
        }
    }

    private void setDepth(MdNode node, int depth) {
        node.depth = depth;
        if (lastBracket != null) {
            lastBracket.depth = Math.max(lastBracket.depth, depth);
        }
    }

    /** How deep the nodes from {@code first} on are, before {@code end}. */
    private static int depth(MdNode first, MdNode end) {
        int depth = 0;
        for (MdNode n = first; n != null && n != end; n = n.next) {
            depth = Math.max(depth, n.depth);
        }
        return depth;
    }

    /** Joins text next to text, here and in the nodes in it. */
    private static void joinText(MdNode parent) {
        for (MdNode n = parent.first; n != null; n = n.next) {
            if (!n.is(Kind.TEXT)) {
                joinText(n);
            } else if (n.next != null && n.next.is(Kind.TEXT)) {
                StringBuilder all = new StringBuilder(n.text);
                while (n.next != null && n.next.is(Kind.TEXT)) {
                    all.append(n.next.text);
                    n.next.unlink();
                }
                n.text = all.toString();
            }
        }
    }
}

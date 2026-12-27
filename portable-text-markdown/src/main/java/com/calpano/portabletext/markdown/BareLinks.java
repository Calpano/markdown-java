package com.calpano.portabletext.markdown;

import com.calpano.portabletext.markdown.MdNode.Kind;

/**
 * Makes links of addresses in text that are not marked as such, and tasks of items of lists that begin with
 * {@code [ ]} or {@code [x]}. Addresses of the web are found as the library autolink finds them, which commonmark-java
 * uses; those of e-mail by the rules of GitHub, where only ASCII is part of one.
 */
final class BareLinks {

    /** From where to where a link is, and what is before the text to make it an address. */
    private record Found(int from, int to, String prefix) {}

    private BareLinks() {}

    static void find(MdNode document) {
        find(document, false);
        // Between the two, so that what is left of the text of a task is what commonmark-java leaves.
        tasks(document);
        find(document, true);
    }

    private static void find(MdNode parent, boolean mail) {
        for (MdNode n = parent.first; n != null; ) {
            MdNode next = n.next;
            if (n.is(Kind.TEXT)) {
                split(n, mail);
            } else if (!n.is(Kind.LINK)) {
                find(n, mail);
            }
            n = next;
        }
    }

    private static void tasks(MdNode parent) {
        if (parent.is(Kind.ITEM) && parent.first != null && parent.first.is(Kind.PARAGRAPH)) {
            task(parent, parent.first.first);
        }
        for (MdNode n = parent.first; n != null; n = n.next) {
            if (n.isList() || n.is(Kind.ITEM) || n.is(Kind.QUOTE)) {
                tasks(n);
            }
        }
    }

    private static void task(MdNode item, MdNode text) {
        if (text == null || !text.is(Kind.TEXT)) {
            return;
        }
        String s = text.text;
        if (s.length() < 4 || s.charAt(0) != '[' || s.charAt(2) != ']' || !Chars.isSpace(s.charAt(3))) {
            return;
        }
        char mark = s.charAt(1);
        boolean done = mark == 'x' || mark == 'X';
        if (!done && !Chars.isSpace(mark)) {
            return;
        }
        int from = 3;
        while (from < s.length() && Chars.isSpace(s.charAt(from))) {
            from++;
        }
        for (int i = from; i < s.length(); i++) {
            // Only `&#10;` and the like put them there; then it is no task to commonmark-java.
            if ("\n\r\u0085\u2028\u2029".indexOf(s.charAt(i)) >= 0) {
                return;
            }
        }
        item.checked = done;
        text.text = s.substring(from);
    }

    private static void split(MdNode text, boolean mail) {
        String s = text.text;
        MdNode last = text;
        int from = 0;
        for (Found f = mail ? mail(s, 0) : web(s, 0); f != null; f = mail ? mail(s, from) : web(s, from)) {
            if (f.from > from) {
                last = after(last, new MdNode(Kind.TEXT, s.substring(from, f.from)));
            }
            String shown = s.substring(f.from, f.to);
            MdNode link = MdNode.link(Kind.LINK, f.prefix + shown, null);
            link.append(new MdNode(Kind.TEXT, shown));
            last = after(last, link);
            from = f.to;
        }
        // Nothing is left of spaces at the end of a line.
        if (from > 0 || s.isEmpty() && !mail) {
            if (from < s.length()) {
                after(last, new MdNode(Kind.TEXT, s.substring(from)));
            }
            text.unlink();
        }
    }

    private static MdNode after(MdNode before, MdNode node) {
        before.insertAfter(node);
        return node;
    }

    // ------------------------------------------------------------------ e-mail

    private static boolean isInName(char c) {
        return Chars.isLetterOrDigit(c) || c == '.' || c == '+' || isInDomain(c);
    }

    private static boolean isInDomain(char c) {
        return Chars.isLetterOrDigit(c) || c == '_' || c == '-';
    }

    private static Found mail(String s, int from) {
        if (s.indexOf('@', from) < 0) {
            return null;
        }
        for (int i = from; i < s.length(); i++) {
            if (!isInName(s.charAt(i))) {
                continue;
            }
            int start = i;
            while (i < s.length() && isInName(s.charAt(i))) {
                i++;
            }
            boolean whole = start == 0 || !isInName(s.charAt(start - 1));
            int end = whole && i < s.length() && s.charAt(i) == '@' ? domainEnd(s, i + 1) : -1;
            if (end > 0) {
                return new Found(start, end, "mailto:");
            }
        }
        return null;
    }

    /** The end of the domain that begins at {@code from}, or -1 if that is none. It has a dot, and ends with a letter. */
    private static int domainEnd(String s, int from) {
        int i = from;
        while (i < s.length() && isInDomain(s.charAt(i))) {
            i++;
        }
        if (i == from) {
            return -1;
        }
        int first = i;
        while (i + 1 < s.length() && s.charAt(i) == '.' && Chars.isLetterOrDigit(s.charAt(i + 1))) {
            i++;
            while (i < s.length() && isInDomain(s.charAt(i))) {
                i++;
            }
        }
        return i > first && Chars.isLetter(s.charAt(i - 1)) && (i == s.length() || s.charAt(i) != '@') ? i : -1;
    }

    // ------------------------------------------------------------------ the web

    private static Found web(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ':' && s.startsWith("://", i)) {
                int start = schemeStart(s, i, from);
                int end = start < 0 ? -1 : urlEnd(s, i + 3);
                if (end > 0) {
                    return new Found(start, end, "");
                }
            } else if (c == 'w' && s.startsWith("www.", i)
                    && (i == from || s.charAt(i - 1) != '.' && !Chars.isLetterOrDigit(s.charAt(i - 1)))) {
                int end = urlEnd(s, i + 4);
                // There has to be a dot in it, neither at the beginning nor at the end.
                int dot = s.indexOf('.', i + 5);
                if (end > 0 && dot >= 0 && dot < end - 1) {
                    return new Found(i, end, "http://");
                }
            }
        }
        return null;
    }

    /** Where the scheme begins that ends at {@code end}, or -1 if there is none. */
    private static int schemeStart(String s, int end, int from) {
        int first = -1;
        int digit = -1;
        for (int i = end - 1; i >= from; i--) {
            char c = s.charAt(i);
            if (Chars.isLetter(c)) {
                first = i;
            } else if (Chars.isDigit(c)) {
                digit = i;
            } else if (c != '+' && c != '-' && c != '.') {
                break;
            }
        }
        return first > 0 && first - 1 == digit ? -1 : first;
    }

    /** Where the address ends of which the scheme is before {@code from}, or -1 if there is nothing in it. */
    private static int urlEnd(String s, int from) {
        int round = 0;
        int square = 0;
        int curly = 0;
        boolean quoted = false;
        int end = -1;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean counts = true;
            switch (c) {
                case '"', '<', '>', '`' -> {
                    return end;
                }
                case '!', ',', '.', ':', ';', '?' -> counts = false;
                // Only after what counts: so `./` at the end is not part of it.
                case '/' -> counts = end == i;
                case '(' -> {
                    round++;
                    counts = false;
                }
                case '[' -> {
                    square++;
                    counts = false;
                }
                case '{' -> {
                    curly++;
                    counts = false;
                }
                case ')' -> {
                    if (--round < 0) {
                        return end;
                    }
                }
                case ']' -> {
                    if (--square < 0) {
                        return end;
                    }
                }
                case '}' -> {
                    if (--curly < 0) {
                        return end;
                    }
                }
                case '\'' -> {
                    quoted = !quoted;
                    counts = !quoted;
                }
                default -> {
                    if (Chars.isControl(c) || Chars.isUnicodeSpace(c) && c != 0x1680 || c == 0x2028 || c == 0x2029) {
                        return end;
                    }
                }
            }
            end = counts ? i + 1 : end;
        }
        return end;
    }
}

package com.calpano.portabletext.markdown;

/** A place in a text, and what can be read there. */
final class Scan {

    /** What {@link #peek} says at the end; the text itself never has it. */
    static final char END = '\0';

    final String text;
    int at;

    Scan(String text) {
        this.text = text;
    }

    boolean more() {
        return at < text.length();
    }

    char peek() {
        return at < text.length() ? text.charAt(at) : END;
    }

    /** Goes over {@code c}, if it is here. */
    boolean skip(char c) {
        if (at < text.length() && text.charAt(at) == c) {
            at++;
            return true;
        }
        return false;
    }

    boolean skip(String s) {
        if (text.startsWith(s, at)) {
            at += s.length();
            return true;
        }
        return false;
    }

    /** Goes over all of {@code c} that are here, and says how many. */
    int skipAll(char c) {
        int from = at;
        at = Chars.skip(c, text, at);
        return at - from;
    }

    /** Goes over white space, and says how much. */
    int space() {
        int from = at;
        while (more() && Chars.isSpace(text.charAt(at))) {
            at++;
        }
        return at - from;
    }

    /** Goes to the next {@code c}, or to the end if there is none. */
    boolean find(char c) {
        int found = text.indexOf(c, at);
        at = found < 0 ? text.length() : found;
        return found >= 0;
    }

    /** Goes over a character, or two if the first is a backslash that makes the second plain. */
    private void character() {
        if (text.charAt(at++) == '\\' && Chars.isEscapable(peek())) {
            at++;
        }
    }

    /** Goes to the end of a label, before its {@code ]} or at the end of the text; no if there is a {@code [} in it. */
    boolean label() {
        while (more()) {
            char c = peek();
            if (c == ']') {
                return true;
            }
            if (c == '[') {
                return false;
            }
            character();
        }
        return true;
    }

    /** Goes over where a link goes, and gives that as it is written, without {@code <>}; or {@code null}. */
    String target() {
        int from = at;
        if (!more()) {
            return null;
        }
        if (skip('<')) {
            while (more()) {
                char c = peek();
                if (c == '\n' || c == '<') {
                    return null;
                }
                if (c == '>') {
                    return text.substring(from + 1, at++);
                }
                character();
            }
            return null;
        }
        int open = 0;
        while (more()) {
            char c = peek();
            if (c == ' ' || Chars.isControl(c)) {
                return at > from && open == 0 ? text.substring(from, at) : null;
            }
            if (c == '(' && ++open > 32) {
                return null;
            }
            if (c == ')' && --open < 0) {
                return text.substring(from, at);
            }
            character();
        }
        return open == 0 ? text.substring(from) : null;
    }

    /** What ends a title that begins with {@code c}, or {@link #END} if none does. */
    static char titleEnd(char c) {
        return c == '"' || c == '\'' ? c : c == '(' ? ')' : END;
    }

    /** Goes to the end of a title, before {@code end} or at the end of the text; no if it cannot be one. */
    boolean title(char end) {
        while (more()) {
            char c = peek();
            if (c == end) {
                return true;
            }
            if (end == ')' && c == '(') {
                return false;
            }
            character();
        }
        return true;
    }
}

package com.calpano.portabletext.markdown;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Kinds of characters, and what stands for a character: J2CL has neither regular expressions nor Unicode's categories. */
final class Chars {

    private static Map<String, String> entities;
    private static int[] punctuation;

    private Chars() {}

    static boolean isLetter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    static boolean isLetterOrDigit(char c) {
        return isLetter(c) || isDigit(c);
    }

    static boolean isHex(char c) {
        return isDigit(c) || c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F';
    }

    /** White space of ASCII. */
    static boolean isSpace(char c) {
        return c == ' ' || c >= '\t' && c <= '\r';
    }

    static boolean isControl(char c) {
        return c < 0x20 || c >= 0x7f && c < 0xa0;
    }

    /** Punctuation of ASCII, which a backslash before it makes plain. */
    static boolean isEscapable(char c) {
        return c > ' ' && c < 0x7f && !isLetterOrDigit(c);
    }

    /** White space as the specification of CommonMark has it, for a code point. */
    static boolean isUnicodeSpace(int c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\f' || c == '\r' || isSeparator(c);
    }

    private static boolean isSeparator(int c) {
        return c == ' ' || c == 0xa0 || c == 0x1680 || c >= 0x2000 && c <= 0x200a || c == 0x202f || c == 0x205f || c == 0x3000;
    }

    /** What {@code Character.isWhitespace} is on the JVM. */
    private static boolean isJavaSpace(char c) {
        return isSpace(c) || c >= 0x1c && c <= 0x1f || c == 0x2028 || c == 0x2029
                || isSeparator(c) && c != 0xa0 && c != 0x2007 && c != 0x202f;
    }

    /** Punctuation or a symbol, for a code point. */
    static boolean isPunctuation(int c) {
        if (c < 0x80) {
            return isEscapable((char) c);
        }
        if (punctuation == null) {
            punctuation = bounds();
        }
        // How many bounds are at c or before it: in a range where that is odd.
        int low = 0;
        int high = punctuation.length;
        while (low < high) {
            int middle = (low + high) / 2;
            if (punctuation[middle] <= c) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low % 2 == 1;
    }

    private static int[] bounds() {
        String table = Tables.PUNCTUATION;
        int count = 0;
        for (int i = 0; i < table.length(); i++) {
            count += table.charAt(i) == ' ' ? 1 : 0;
        }
        int[] bounds = new int[count];
        int last = 0;
        int from = 0;
        for (int i = 0; i < count; i++) {
            int to = table.indexOf(' ', from);
            last += Integer.parseInt(table.substring(from, to), 36);
            bounds[i] = last;
            from = to + 1;
        }
        return bounds;
    }

    /** The first index from {@code from} on where there is no space and no tab. */
    static int skipBlanks(String s, int from) {
        int i = from;
        while (i < s.length() && isBlank(s.charAt(i))) {
            i++;
        }
        return i;
    }

    /** The index after the last character that is no space and no tab, at least {@code from}. */
    static int endWithoutBlanks(String s, int from) {
        int end = s.length();
        while (end > from && isBlank(s.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    /** A space or a tab. */
    static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    /** The index after all of {@code c} that are at {@code from}. */
    static int skip(char c, String s, int from) {
        int i = from;
        while (i < s.length() && s.charAt(i) == c) {
            i++;
        }
        return i;
    }

    /** The first word, or {@code null} if there is none. */
    static String firstWord(String s) {
        int from = 0;
        while (from < s.length() && isJavaSpace(s.charAt(from))) {
            from++;
        }
        int end = s.length();
        while (end > from && isJavaSpace(s.charAt(end - 1))) {
            end--;
        }
        int to = from;
        while (to < end && !isSpace(s.charAt(to))) {
            to++;
        }
        return to == from ? null : s.substring(from, to);
    }

    /** The form in which labels of links are compared: without regard to case, and to how much space there is. */
    static String label(String s) {
        String folded = s.trim().toLowerCase(Locale.ROOT).toUpperCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        boolean space = false;
        for (int i = 0; i < folded.length(); i++) {
            char c = folded.charAt(i);
            boolean now = isBlank(c) || c == '\n' || c == '\r';
            if (!now) {
                out.append(c);
            } else if (!space) {
                out.append(' ');
            }
            space = now;
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ what stands for a character

    /** The index after the {@code &amp;...;} at {@code from}, or -1 if there is none. Whether the name is known is not looked at. */
    static int entityEnd(String s, int from) {
        int i = from + 1;
        int most = 0;
        int start = i;
        if (i < s.length() && s.charAt(i) == '#') {
            i++;
            boolean hex = i < s.length() && (s.charAt(i) == 'x' || s.charAt(i) == 'X');
            i += hex ? 1 : 0;
            most = hex ? 6 : 7;
            start = i;
            while (i < s.length() && (hex ? isHex(s.charAt(i)) : isDigit(s.charAt(i)))) {
                i++;
            }
        } else if (i < s.length() && isLetter(s.charAt(i))) {
            most = Integer.MAX_VALUE;
            while (i < s.length() && isLetterOrDigit(s.charAt(i))) {
                i++;
            }
        }
        return i > start && i - start <= most && i < s.length() && s.charAt(i) == ';' ? i + 1 : -1;
    }

    /** What an {@code &amp;...;} stands for; itself, if the name is not known. */
    static String entity(String s) {
        String name = s.substring(1, s.length() - 1);
        if (name.charAt(0) != '#') {
            String value = entities().get(name);
            return value == null ? s : value;
        }
        boolean hex = name.charAt(1) == 'x' || name.charAt(1) == 'X';
        int code = hex ? Integer.parseInt(name.substring(2), 16) : Integer.parseInt(name.substring(1));
        if (code == 0 || code >= 0xd800 && code <= 0xdfff || code > 0x10ffff) {
            return "\ufffd";
        }
        return new String(Character.toChars(code));
    }

    private static Map<String, String> entities() {
        if (entities == null) {
            Map<String, String> map = new HashMap<>();
            String table = Tables.ENTITIES;
            for (int at = 0; at < table.length(); ) {
                int name = table.indexOf(' ', at);
                int value = table.indexOf(' ', name + 1);
                map.put(table.substring(at, name), table.substring(name + 1, value));
                at = value + 1;
            }
            entities = map;
        }
        return entities;
    }

    /** Text with what stands for characters replaced: {@code &amp;...;} and backslashes. */
    static String unescape(String s) {
        if (s.indexOf('\\') < 0 && s.indexOf('&') < 0) {
            return s;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length() && isEscapable(s.charAt(i + 1))) {
                out.append(s.charAt(i + 1));
                i += 2;
                continue;
            }
            int end = c == '&' ? entityEnd(s, i) : -1;
            if (end > 0) {
                out.append(entity(s.substring(i, end)));
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}

package com.calpano.portabletext.markdown;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Where a block of HTML begins and ends: the seven kinds of the specification of CommonMark. */
final class HtmlBlocks {

    private static final Set<String> RAW = Set.of("script", "pre", "style", "textarea");
    private static final List<String> RAW_ENDS = List.of("</script>", "</pre>", "</style>", "</textarea>");
    private static final Set<String> BLOCKS = Set.of("address", "article", "aside", "base", "basefont", "blockquote", "body",
            "caption", "center", "col", "colgroup", "dd", "details", "dialog", "dir", "div", "dl", "dt", "fieldset", "figcaption",
            "figure", "footer", "form", "frame", "frameset", "h1", "h2", "h3", "h4", "h5", "h6", "head", "header", "hr", "html",
            "iframe", "legend", "li", "link", "main", "menu", "menuitem", "nav", "noframes", "ol", "optgroup", "option", "p",
            "param", "search", "section", "summary", "table", "tbody", "td", "tfoot", "th", "thead", "title", "tr", "track", "ul");

    private HtmlBlocks() {}

    /**
     * What ends the block of HTML that begins at {@code at}: one of the texts, or a blank line if there are none.
     * {@code null} if none begins there.
     *
     * @param anyTag whether a tag of any name can begin one, if it is alone in the line
     */
    static List<String> ends(String line, int at, boolean anyTag) {
        if (line.startsWith("<!--", at)) {
            return List.of("-->");
        }
        if (line.startsWith("<?", at)) {
            return List.of("?>");
        }
        if (line.startsWith("<![CDATA[", at)) {
            return List.of("]]>");
        }
        if (line.startsWith("<!", at) && at + 2 < line.length() && Chars.isLetter(line.charAt(at + 2))) {
            return List.of(">");
        }
        boolean closing = line.startsWith("</", at);
        int from = at + (closing ? 2 : 1);
        int to = from;
        while (to < line.length() && Chars.isLetterOrDigit(line.charAt(to))) {
            to++;
        }
        String name = line.substring(from, to).toLowerCase(Locale.ROOT);
        boolean ends = isEnd(line, to) || Chars.isSpace(line.charAt(to)) || line.charAt(to) == '>';
        if (!closing && ends && RAW.contains(name)) {
            return RAW_ENDS;
        }
        if ((ends || line.startsWith("/>", to)) && BLOCKS.contains(name)) {
            return List.of();
        }
        if (anyTag) {
            Scan scan = new Scan(line);
            scan.at = at;
            if (closing ? closingTag(scan) : openTag(scan)) {
                scan.space();
                return isEnd(line, scan.at) ? List.of() : null;
            }
        }
        return null;
    }

    static boolean endsIn(String line, List<String> ends) {
        if (ends.isEmpty()) {
            return false;
        }
        String lower = line.toLowerCase(Locale.ROOT);
        for (String end : ends) {
            if (lower.contains(end)) {
                return true;
            }
        }
        return false;
    }

    /** The end of the line, where a character that can separate lines does not count. */
    private static boolean isEnd(String line, int at) {
        return at == line.length()
                || at == line.length() - 1 && (line.charAt(at) == 0x85 || line.charAt(at) == 0x2028 || line.charAt(at) == 0x2029);
    }

    /** Goes over a tag such as {@code <a b="c">}; where it fails, the place is anywhere. */
    static boolean openTag(Scan scan) {
        scan.at++;
        if (!name(scan)) {
            return false;
        }
        boolean space = scan.space() > 0;
        while (space && (Chars.isLetter(scan.peek()) || scan.peek() == '_' || scan.peek() == ':')) {
            while (Chars.isLetterOrDigit(scan.peek()) || scan.more() && "_:.-".indexOf(scan.peek()) >= 0) {
                scan.at++;
            }
            space = scan.space() > 0;
            if (scan.skip('=')) {
                scan.space();
                if (!value(scan)) {
                    return false;
                }
                space = scan.space() > 0;
            }
        }
        scan.skip('/');
        return scan.skip('>');
    }

    /** Goes over a tag such as {@code </a>}; where it fails, the place is anywhere. */
    static boolean closingTag(Scan scan) {
        scan.at += 2;
        if (!name(scan)) {
            return false;
        }
        scan.space();
        return scan.skip('>');
    }

    private static boolean name(Scan scan) {
        if (!Chars.isLetter(scan.peek())) {
            return false;
        }
        while (Chars.isLetterOrDigit(scan.peek()) || scan.peek() == '-') {
            scan.at++;
        }
        return true;
    }

    private static boolean value(Scan scan) {
        char quote = scan.peek();
        if (quote == '"' || quote == '\'') {
            scan.at++;
            return scan.find(quote) && scan.skip(quote);
        }
        int from = scan.at;
        while (scan.more() && !Chars.isSpace(scan.peek()) && "\"'=<>`".indexOf(scan.peek()) < 0) {
            scan.at++;
        }
        return scan.at > from;
    }
}

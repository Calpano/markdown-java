package com.calpano.portabletext.markdown;

import java.util.ArrayList;
import java.util.List;

/** The lines of a table: {@code | a | b |}, and {@code |---|:-:|} below the first. */
final class TableLines {

    private TableLines() {}

    /** The cells of a row, with the space around them. */
    static List<String> cells(String row) {
        int from = Chars.skipBlanks(row, 0);
        int to = row.length();
        if (from < to && row.charAt(from) == '|') {
            from++;
            to = Chars.endWithoutBlanks(row, from);
        }
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        for (int i = from; i < to; i++) {
            char c = row.charAt(i);
            if (c == '\\' && i + 1 < to && row.charAt(i + 1) == '|') {
                // Even where the backslash has one before it.
                cell.append('|');
                i++;
            } else if (c == '|') {
                cells.add(cell.toString());
                cell = new StringBuilder();
            } else {
                cell.append(c);
            }
        }
        if (cell.length() > 0) {
            cells.add(cell.toString());
        }
        return cells;
    }

    /** How each column is aligned, {@code ""} where that is not said; {@code null} if this is not the line that says so. */
    static List<String> alignment(String line, int from) {
        List<String> columns = new ArrayList<>();
        int pipes = 0;
        boolean any = false;
        for (int i = from; i < line.length(); ) {
            char c = line.charAt(i);
            if (c == '|') {
                if (++pipes > 1) {
                    return null;
                }
                any = true;
                i++;
            } else if (Chars.isBlank(c)) {
                i++;
            } else {
                boolean left = c == ':';
                int dashes = left ? i + 1 : i;
                i = Chars.skip('-', line, dashes);
                if (i == dashes || pipes == 0 && !columns.isEmpty()) {
                    return null;
                }
                boolean right = i < line.length() && line.charAt(i) == ':';
                i += right ? 1 : 0;
                columns.add(left && right ? "center" : left ? "left" : right ? "right" : "");
                pipes = 0;
            }
        }
        return any && !columns.isEmpty() ? columns : null;
    }
}

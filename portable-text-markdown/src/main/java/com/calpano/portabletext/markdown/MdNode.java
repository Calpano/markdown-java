package com.calpano.portabletext.markdown;

/** A piece of Markdown: a block, or what is in a line. The nodes in it are a linked list. */
final class MdNode {

    enum Kind {
        DOCUMENT, PARAGRAPH, HEADING, QUOTE, BULLETS, NUMBERS, ITEM, CODE_BLOCK, HTML_BLOCK, RULE, TABLE, ROW, CELL,
        /** Where a link goes that is written elsewhere. It shows nothing, but it is between other blocks. */
        DEFINITION,
        TEXT, SOFT_BREAK, HARD_BREAK, CODE, EMPHASIS, STRONG, STRIKE, LINK, IMAGE, HTML
    }

    final Kind kind;
    /** Text, code or HTML; where a link goes, or an image is; the alignment of a cell. */
    String text;
    /** Of a link or image; the language and more of a block of code. May be {@code null}. */
    String title;
    /** The level of a heading, or where a numbered list starts. */
    int number;
    /** What the items of a list are marked with, or what is after their number. */
    char marker;
    /** Whether a list has space between its items. */
    boolean loose;
    /** Whether an item of a list is done, or {@code null} where it is no task. */
    Boolean checked;
    /** How many marks, links and images are nested here, this one too. */
    int depth;

    MdNode parent;
    MdNode previous;
    MdNode next;
    MdNode first;
    MdNode last;

    MdNode(Kind kind, String text) {
        this.kind = kind;
        this.text = text;
    }

    MdNode(Kind kind) {
        this(kind, null);
    }

    static MdNode link(Kind kind, String target, String title) {
        MdNode link = new MdNode(kind, target);
        link.title = title;
        return link;
    }

    boolean is(Kind other) {
        return kind == other;
    }

    boolean isList() {
        return kind == Kind.BULLETS || kind == Kind.NUMBERS;
    }

    /** Moves a node to the end of this one. */
    void append(MdNode child) {
        child.unlink();
        child.parent = this;
        child.previous = last;
        if (last == null) {
            first = child;
        } else {
            last.next = child;
        }
        last = child;
    }

    /** Puts a new node after this one. */
    void insertAfter(MdNode node) {
        node.parent = parent;
        node.previous = this;
        node.next = next;
        if (next != null) {
            next.previous = node;
        } else if (parent != null) {
            parent.last = node;
        }
        next = node;
    }

    /** Puts a new node before this one. */
    void insertBefore(MdNode node) {
        node.parent = parent;
        node.next = this;
        node.previous = previous;
        if (previous != null) {
            previous.next = node;
        } else if (parent != null) {
            parent.first = node;
        }
        previous = node;
    }

    void unlink() {
        if (previous != null) {
            previous.next = next;
        } else if (parent != null) {
            parent.first = next;
        }
        if (next != null) {
            next.previous = previous;
        } else if (parent != null) {
            parent.last = previous;
        }
        parent = null;
        previous = null;
        next = null;
    }
}

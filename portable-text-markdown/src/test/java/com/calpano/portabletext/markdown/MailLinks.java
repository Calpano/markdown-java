package com.calpano.portabletext.markdown;

import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Link;
import org.commonmark.node.Node;
import org.commonmark.node.Text;
import org.commonmark.parser.PostProcessor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes links of e-mail addresses in text, by the rules of GitHub: only ASCII is part of an address. The autolink
 * extension takes other letters too, and so the Chinese text before an address, where no space is between them.
 */
final class MailLinks extends AbstractVisitor implements PostProcessor {

    // The name is possessive and begins where no character of a name is before it: no text is read more than twice.
    private static final Pattern ADDRESS = Pattern.compile(
            "(?<![A-Za-z0-9.+_-])[A-Za-z0-9.+_-]++@[A-Za-z0-9_-]++(?:\\.[A-Za-z0-9][A-Za-z0-9_-]*+)++(?<=[A-Za-z])(?!@)");

    @Override
    public Node process(Node node) {
        node.accept(this);
        return node;
    }

    @Override
    public void visit(Link link) {
        // No link in a link.
    }

    @Override
    public void visit(Text text) {
        String all = text.getLiteral();
        if (all.indexOf('@') < 0) {
            return;
        }
        Matcher m = ADDRESS.matcher(all);
        Node last = text;
        int from = 0;
        while (m.find()) {
            if (m.start() > from) {
                last = after(last, new Text(all.substring(from, m.start())));
            }
            Link link = new Link("mailto:" + m.group(), null);
            link.appendChild(new Text(m.group()));
            last = after(last, link);
            from = m.end();
        }
        if (from > 0) {
            if (from < all.length()) {
                after(last, new Text(all.substring(from)));
            }
            text.unlink();
        }
    }

    private static Node after(Node before, Node node) {
        before.insertAfter(node);
        return node;
    }
}

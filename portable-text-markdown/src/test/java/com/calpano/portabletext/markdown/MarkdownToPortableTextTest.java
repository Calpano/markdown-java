package com.calpano.portabletext.markdown;

import static com.google.common.truth.Truth.assertThat;

import com.calpano.portabletext.Block;
import com.calpano.portabletext.Json;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.ObjectNode;
import com.calpano.portabletext.PortableText;
import com.calpano.portabletext.markdown.MarkdownToPortableText.Html;
import java.util.List;
import org.junit.jupiter.api.Test;

class MarkdownToPortableTextTest {

    private static void check(String markdown, String json) {
        List<Node> nodes = MarkdownToPortableText.convert(markdown);
        assertThat(Json.write(PortableText.withoutKeys(PortableText.parse(PortableText.write(nodes)).stream().map(Node::toJson).toList())))
                .isEqualTo(Json.write(PortableText.withoutKeys(PortableText.parse(json).stream().map(Node::toJson).toList())));
    }

    private static String items(String markdown) {
        StringBuilder out = new StringBuilder();
        for (Node n : MarkdownToPortableText.convert(markdown)) {
            Block b = (Block) n;
            out.append(b.level()).append(b.listItem()).append(' ').append(PortableText.toPlainText(b))
                    .append(b.more().isEmpty() ? "" : " " + b.more().keySet()).append('\n');
        }
        return out.toString();
    }

    @Test
    void marksAreJoinedAndLinksDefined() {
        check("## A *b*\n\none **two *three***\nfour  \n~~five~~ `six`", """
                [{"_type":"block","style":"h2","children":[{"_type":"span","text":"A ","marks":[]},{"_type":"span","text":"b","marks":["em"]}],"markDefs":[]},
                 {"_type":"block","style":"normal","children":[{"_type":"span","text":"one ","marks":[]},{"_type":"span","text":"two ","marks":["strong"]},
                  {"_type":"span","text":"three","marks":["strong","em"]},{"_type":"span","text":" four\\n","marks":[]},
                  {"_type":"span","text":"five","marks":["strike-through"]},{"_type":"span","text":" ","marks":[]},{"_type":"span","text":"six","marks":["code"]}],"markDefs":[]}]""");
        Block b = (Block) MarkdownToPortableText.convert("[**a** b](https://x.org \"T\") https://y.org").get(0);
        assertThat(b.markDefs()).hasSize(2);
        assertThat(b.markDefs().get(0).string("href")).isEqualTo("https://x.org");
        assertThat(b.markDefs().get(0).string("title")).isEqualTo("T");
        assertThat(b.markDefs().get(1).string("href")).isEqualTo("https://y.org");
    }

    @Test
    void listsAreItemsWithLevels() {
        assertThat(items("- a\n  1. b\n  2. c\n- [x] d\n- [ ] e\n")).isEqualTo(
                "1bullet a\n2number b\n2number c\n1task d [checked]\n1task e [checked]\n");
        assertThat(items("3. a\n4. b\n")).isEqualTo("1number a [list]\n1number b\n");
        assertThat(items("- a\n\n1. b\n")).isEqualTo("1bullet a\n1number b [list]\n");
        assertThat(items("- a\n\n  more\n  - deep\n- b\n")).isEqualTo("1bullet a [loose, content]\n1bullet b [loose]\n");
        assertThat(items("- a\n\n- b\n")).isEqualTo("1bullet a [loose]\n1bullet b [loose]\n");
        assertThat(items("1. [x] a\n2. b\n")).isEqualTo("1number a [checked]\n1number b\n");
    }

    @Test
    void listsNextToEachOtherStayTwo() {
        assertThat(items("- a\n* b\n* c\n")).isEqualTo("1bullet a\n1bullet b [list]\n1bullet c\n");
        assertThat(items("- a\n\n[x]: https://x.org\n\n* b\n")).isEqualTo("1bullet a\n1bullet b [list]\n");
        assertThat(items("- a\n  - b\n  * c\n")).isEqualTo("1bullet a\n2bullet b\n2bullet c [list]\n");
        assertThat(items("1. a\n\n- b\n")).isEqualTo("1number a\n1bullet b\n");
        assertThat(MarkdownToPortableText.convert("- a\n\n<!-- -->\n\n- b\n", Keys.counting(), Html.SKIP).stream()
                .map(it -> ((Block) it).more().keySet().toString()).toList()).containsExactly("[]", "[list]").inOrder();
    }

    private static List<String> links(String markdown) {
        return ((Block) MarkdownToPortableText.convert(markdown).get(0)).markDefs().stream().map(it -> it.string("href")).toList();
    }

    @Test
    void addressesOfMailAreAscii() {
        String chinese = "\u90ae\u7bb1a.b+c@x.org\uff0c\u6216 d@y.org.";
        assertThat(links(chinese)).containsExactly("mailto:a.b+c@x.org", "mailto:d@y.org").inOrder();
        assertThat(PortableText.toPlainText(MarkdownToPortableText.convert(chinese))).isEqualTo(chinese);
        assertThat(links("a@b a@b.c- a@b.c_ a@b.c@d `a@b.org` @b.org")).isEmpty();
        assertThat(links("[a@b.org](https://x.org) <c@d.org>")).containsExactly("https://x.org", "mailto:c@d.org").inOrder();
        // Long text without an address in it takes no long time.
        assertThat(links("a.".repeat(100_000) + "@" + "a.1.".repeat(100_000))).isEmpty();
    }

    @Test
    void whatIsNoTextIsNotInTheText() {
        check("\uFEFF# A", """
                [{"_type":"block","style":"h1","children":[{"_type":"span","text":"A","marks":[]}],"markDefs":[]}]""");
        check("a&#10;b", """
                [{"_type":"block","style":"normal","children":[{"_type":"span","text":"a b","marks":[]}],"markDefs":[]}]""");
    }

    @Test
    void objectsHaveTheNamesOfAdocJava() {
        check("```java x\nint a;\n\nint b;\n```\n\n---\n\n    raw\n", """
                [{"_type":"code","language":"java","code":"int a;\\n\\nint b;"},{"_type":"horizontal-rule"},{"_type":"code","code":"raw"}]""");
        check("| N | P |\n|---|--:|\n| T | 2 |\n", """
                [{"_type":"table","headerRows":1,"alignment":[null,"right"],"rows":[
                 {"_type":"row","cells":[{"_type":"cell","value":[{"_type":"block","style":"normal","children":[{"_type":"span","text":"N","marks":[]}],"markDefs":[]}]},
                  {"_type":"cell","value":[{"_type":"block","style":"normal","children":[{"_type":"span","text":"P","marks":[]}],"markDefs":[]}]}]},
                 {"_type":"row","cells":[{"_type":"cell","value":[{"_type":"block","style":"normal","children":[{"_type":"span","text":"T","marks":[]}],"markDefs":[]}]},
                  {"_type":"cell","value":[{"_type":"block","style":"normal","children":[{"_type":"span","text":"2","marks":[]}],"markDefs":[]}]}]}]}]""");
        check("> a\n", """
                [{"_type":"block","style":"blockquote","children":[{"_type":"span","text":"a","marks":[]}],"markDefs":[]}]""");
        assertThat(((ObjectNode) MarkdownToPortableText.convert("> a\n>\n> - b\n").get(0)).nodes("content")).hasSize(2);
    }

    @Test
    void imagesAreObjectsAloneAndInALine() {
        check("![An *a*](a.png)", "[{\"_type\":\"image\",\"src\":\"a.png\",\"alt\":\"An a\"}]");
        Block b = (Block) MarkdownToPortableText.convert("see [![A](a.png)](https://x.org)").get(0);
        ObjectNode image = (ObjectNode) b.children().get(1);
        assertThat(image.string("link")).isEqualTo("https://x.org");
        assertThat(image.marks()).containsExactly(b.markDefs().get(0).key());
    }

    @Test
    void htmlIsWhatWasAskedFor() {
        String markdown = "a <b>c</b>\n\n<div>\nd\n</div>\n";
        assertThat(MarkdownToPortableText.convert(markdown).get(1).type()).isEqualTo("html");
        assertThat(PortableText.toPlainText(MarkdownToPortableText.convert(markdown, Keys.counting(), Html.TEXT)))
                .isEqualTo("a <b>c</b>\n\n<div>\nd\n</div>");
        assertThat(PortableText.toPlainText(MarkdownToPortableText.convert(markdown, Keys.counting(), Html.SKIP))).isEqualTo("a c");
    }

    @Test
    void deepNestingIsNoProblem() {
        assertThat(MarkdownToPortableText.convert("> ".repeat(20_000) + "a")).hasSize(1);
        assertThat(MarkdownToPortableText.convert("")).isEmpty();
    }
}

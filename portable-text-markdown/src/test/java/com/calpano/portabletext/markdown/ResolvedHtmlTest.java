package com.calpano.portabletext.markdown;

import com.calpano.portabletext.Json;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.Node;
import com.calpano.portabletext.html.HtmlObjects;
import com.calpano.portabletext.html.PortableTextToHtml;
import org.commonmark.renderer.html.HtmlRenderer;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.google.common.truth.Truth.assertThat;

/** The HTML in the Markdown files from GitHub, as marks and blocks: no text and no image is lost by that. */
class ResolvedHtmlTest {

    @Test
    void filesFromGitHub() throws Exception {
        Path corpus = Path.of("src/test/resources/corpus");
        HtmlRenderer renderer = HtmlRenderer.builder().extensions(CommonmarkToPortableText.EXTENSIONS).build();
        PortableTextToHtml.Options raw = PortableTextToHtml.Options.defaults().withHtml(PortableTextToHtml.Html.RAW).withAnyAddress(true);
        List<String> wrong = new ArrayList<>();
        int before = 0;
        int after = 0;
        for (Object entry : (List<?>) Json.parse(Files.readString(corpus.resolve("manifest.json")))) {
            String file = (String) ((Map<?, ?>) entry).get("file");
            String markdown = Files.readString(corpus.resolve(file));
            List<Node> nodes = MarkdownToPortableText.convert(markdown, Keys.counting(), MarkdownToPortableText.Html.OBJECT);
            List<Node> resolved = HtmlObjects.resolve(nodes);
            before += objects(nodes);
            after += objects(resolved);
            Document ours = Jsoup.parse("<!DOCTYPE html>" + PortableTextToHtml.convert(resolved, raw));
            Document theirs = Jsoup.parse("<!DOCTYPE html>" + renderer.render(CommonmarkToPortableText.parse(markdown)));
            if (!text(ours).equals(text(theirs))) wrong.add(file + ": text\n  " + difference(text(ours), text(theirs)));
            if (!images(ours).equals(images(theirs))) wrong.add(file + ": images\n  " + images(ours) + "\n  " + images(theirs));
        }
        assertThat(String.join("\n", wrong)).isEmpty();
        // What is left are placeholders such as <name>, and elements that there is nothing for.
        assertThat(before).isEqualTo(635);
        assertThat(after).isEqualTo(76);
    }

    private static int objects(List<Node> nodes) {
        return Json.write(nodes).split("\"_type\":\"html\"", -1).length - 1;
    }

    private static String text(Document html) {
        return html.wholeText().replaceAll("[\\s\\u00a0]+", "");
    }

    private static List<String> images(Document html) {
        return html.select("img").eachAttr("src");
    }

    private static String difference(String ours, String theirs) {
        int i = 0;
        while (i < Math.min(ours.length(), theirs.length()) && ours.charAt(i) == theirs.charAt(i)) i++;
        int from = Math.max(0, i - 40);
        return ours.substring(from, Math.min(ours.length(), i + 80)) + "\n  " + theirs.substring(from, Math.min(theirs.length(), i + 80));
    }
}

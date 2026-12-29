package com.calpano.portabletext.markdown;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import com.calpano.portabletext.Json;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.html.PortableTextToHtml;
import com.calpano.portabletext.markdown.HtmlForm.Rule;
import com.calpano.portabletext.markdown.MarkdownToPortableText.Html;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.commonmark.renderer.html.HtmlRenderer;
import org.commonmark.testutil.TestResources;
import org.commonmark.testutil.example.ExampleReader;
import org.junit.jupiter.api.Test;

/**
 * Markdown to Portable Text to HTML, compared with the HTML that it should be. For files from GitHub that is what
 * commonmark-java writes, which parses the same: a difference is something Portable Text did not keep. For the
 * examples of the specifications it is what they say, so there the parser is tested too.
 *
 * <p>Each measurement writes what differs to {@code target/roundtrip/}, and pins how many cases there are of each kind.
 * When one gets better, change the number.
 */
class RoundtripTest {

    /** All as it is in the Markdown, and nothing left out unnoticed. */
    private static final PortableTextToHtml.Options HTML = PortableTextToHtml.Options.defaults()
            .withHtml(PortableTextToHtml.Html.RAW).withAnyAddress(true).withOnLoss(loss -> {
                throw new AssertionError(loss);
            });

    private record Case(String name, String markdown, String html) {}

    /**
     * @param exact cases that are the same but for spaces
     * @param tolerated cases that are the same with all {@link Rule}s
     * @param needs of the cases that are not exact, how many would differ more without a rule
     */
    private record Result(int exact, int tolerated, int different, Map<Rule, Integer> needs) {}

    @Test
    void filesFromGitHub() throws Exception {
        Path corpus = Path.of("src/test/resources/corpus");
        HtmlRenderer renderer = HtmlRenderer.builder().extensions(CommonmarkToPortableText.EXTENSIONS).build();
        List<Case> cases = new ArrayList<>();
        for (Object entry : (List<?>) Json.parse(Files.readString(corpus.resolve("manifest.json")))) {
            Map<?, ?> e = (Map<?, ?>) entry;
            byte[] bytes = Files.readAllBytes(corpus.resolve((String) e.get("file")));
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            assertWithMessage("%s", e.get("file")).that(sha).isEqualTo(e.get("sha256"));
            assertThat(e.get("redistributable")).isEqualTo(true);
            assertThat(Files.size(corpus.resolve((String) e.get("licenceFile")))).isGreaterThan(0);
            String markdown = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            cases.add(new Case((String) e.get("file"), markdown, renderer.render(CommonmarkToPortableText.parse(markdown))));
        }
        assertThat(measure("github", cases)).isEqualTo(new Result(195, 2, 1,
                Map.of(Rule.MARK_ORDER, 2, Rule.URL_ESCAPES, 1)));
    }

    @Test
    void examplesOfCommonMark() throws Exception {
        assertThat(measure("commonmark", examples(TestResources.getSpec()))).isEqualTo(new Result(612, 34, 6,
                Map.of(Rule.MARK_ORDER, 19, Rule.URL_ESCAPES, 15)));
    }

    @Test
    void examplesOfGfm() throws Exception {
        assertThat(measure("gfm", examples(TestResources.getGfmSpec()))).isEqualTo(new Result(638, 25, 9,
                Map.of(Rule.MARK_ORDER, 11, Rule.URL_ESCAPES, 15)));
    }

    private static List<Case> examples(URL specification) {
        // The specifications write a tab as an arrow.
        return ExampleReader.readExamples(specification).stream()
                .map(e -> new Case(e.toString(), e.getSource(), e.getHtml().replace('→', '\t'))).toList();
    }

    private static Result measure(String name, List<Case> cases) throws Exception {
        StringBuilder report = new StringBuilder();
        Set<Rule> all = EnumSet.allOf(Rule.class);
        Map<Rule, Integer> needs = new EnumMap<>(Rule.class);
        int exact = 0;
        int tolerated = 0;
        for (Case c : cases) {
            String ours = PortableTextToHtml.convert(MarkdownToPortableText.convert(c.markdown(), Keys.counting(), Html.OBJECT), HTML);
            if (HtmlForm.of(ours, Set.of()).equals(HtmlForm.of(c.html(), Set.of()))) {
                exact++;
                continue;
            }
            List<String> left = diff(HtmlForm.of(ours, all), HtmlForm.of(c.html(), all));
            List<Rule> used = new ArrayList<>();
            for (Rule rule : all) {
                Set<Rule> others = EnumSet.copyOf(all);
                others.remove(rule);
                if (!diff(HtmlForm.of(ours, others), HtmlForm.of(c.html(), others)).equals(left)) {
                    used.add(rule);
                    needs.merge(rule, 1, Integer::sum);
                }
            }
            tolerated += left.isEmpty() ? 1 : 0;
            report.append(left.isEmpty() ? "tolerated " : "DIFFERENT ").append(c.name()).append(' ').append(used).append('\n');
            left.forEach(line -> report.append("    ").append(line).append('\n'));
        }
        Result result = new Result(exact, tolerated, cases.size() - exact - tolerated, needs);
        Path out = Files.createDirectories(Path.of("target/roundtrip")).resolve(name + ".txt");
        Files.writeString(out, result + "\n- should be there, + should not\n\n" + report);
        return result;
    }

    /** {@code -} is what we lack, {@code +} what we have too much. */
    private static List<String> diff(List<String> ours, List<String> theirs) {
        int n = ours.size();
        int m = theirs.size();
        int[][] common = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                common[i][j] = ours.get(i).equals(theirs.get(j)) ? common[i + 1][j + 1] + 1 : Math.max(common[i + 1][j], common[i][j + 1]);
            }
        }
        List<String> diff = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && ours.get(i).equals(theirs.get(j))) {
                i++;
                j++;
            } else if (j < m && (i == n || common[i][j + 1] >= common[i + 1][j])) {
                diff.add("- " + theirs.get(j++));
            } else {
                diff.add("+ " + ours.get(i++));
            }
        }
        return diff;
    }
}

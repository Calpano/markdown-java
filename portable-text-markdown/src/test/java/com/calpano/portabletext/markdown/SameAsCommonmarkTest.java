package com.calpano.portabletext.markdown;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import com.calpano.portabletext.Json;
import com.calpano.portabletext.Keys;
import com.calpano.portabletext.PortableText;
import com.calpano.portabletext.markdown.MarkdownToPortableText.Html;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.commonmark.testutil.TestResources;
import org.commonmark.testutil.example.ExampleReader;
import org.junit.jupiter.api.Test;

/**
 * The same Portable Text as {@link CommonmarkToPortableText}, which has commonmark-java for a parser: to the last key, so
 * that even the pieces are the same. How good that Portable Text is, {@link RoundtripTest} says.
 */
class SameAsCommonmarkTest {

    /** How many texts are made up; {@code -Dfuzz=1000000} for more. */
    private static final int FUZZ = Integer.getInteger("fuzz", 50_000);

    private static final Path CORPUS = Path.of("src/test/resources/corpus");

    /** What means something in Markdown, to be put anywhere. */
    private static final List<String> PIECES = List.of("*", "**", "***", "_", "__", "~", "~~", "~~~", "`", "``", "```", "[", "]", "![", "](",
            "(", ")", "<", ">", "\"", "'", "\\", "&", ";", "&amp;", "&#10;", "&#x1F600;", "&bogus;", "&NotEqualTilde;", "#", "##", " #", "-", "---",
            "===", "+", "1.", "2)", "0.", "|", "|-|", "|:-:|--|", "\\|", ":", "- ", "* ", "> ", "[x] ", "[ ] ", " ", "  ", "    ", "\t", "\n",
            "\n\n", "  \n", "\\\n", "\r\n", "\r", "a", "b c", "[a]", "[a]: /u", "[a]: <u v> 't'", "[a][b]", "[b]: x\n\"t\n", "<b>", "</b>", "<div>", "</div>", "<!--",
            "-->", "<?", "?>", "<!X", "<![CDATA[", "]]>", "<script>", "</script>", "<a b='c' d>", "https://x.org/a.", "http://", "www.x.org",
            "www.", "a.b@x.org", "<m@x.org>", "<x:y>", "://", "@", ".", "/", "!", "\u00a0", "\u2003", "\u3000", "\u2028", "\u0085", "\u00e9", "\u4e2d", "\u00ab", "\u20ac", "\ud83d\ude00",
            "\0", "\f", "\u000b", "{", "}", "=", "\u1e9e", "[\u1e9e]", "[SS]: /s", "www.a.b", "(/u \"t\")", "(<u>)", "(u)");

    private static String theirs(String markdown, Html html) {
        return PortableText.write(CommonmarkToPortableText.convert(markdown, Keys.counting(), html));
    }

    private static String ours(String markdown, Html html) {
        return PortableText.write(MarkdownToPortableText.convert(markdown, Keys.counting(), html));
    }

    private static void check(String markdown) {
        for (Html html : Html.values()) {
            String theirs = theirs(markdown, html);
            String ours;
            try {
                ours = ours(markdown, html);
            } catch (RuntimeException | StackOverflowError e) {
                throw new AssertionError(Json.write(markdown), e);
            }
            if (!ours.equals(theirs)) {
                String small = smallest(markdown, html);
                assertWithMessage("%s, HTML as %s", Json.write(small), html).that(ours(small, html)).isEqualTo(theirs(small, html));
            }
        }
    }

    /** Less of a text that is not converted the same, by leaving out what does not matter. */
    private static String smallest(String markdown, Html html) {
        String small = markdown;
        for (int length = small.length() / 2; length > 0; length /= 2) {
            for (int i = 0; i + length <= small.length(); ) {
                String less = small.substring(0, i) + small.substring(i + length);
                if (ours(less, html).equals(theirs(less, html))) {
                    i += length;
                } else {
                    small = less;
                }
            }
        }
        return small;
    }

    private static List<String> examples() {
        List<String> all = new ArrayList<>();
        for (var specification : List.of(TestResources.getSpec(), TestResources.getGfmSpec())) {
            ExampleReader.readExamples(specification).forEach(e -> all.add(e.getSource()));
        }
        return all;
    }

    private static List<String> files() throws Exception {
        List<String> all = new ArrayList<>();
        for (Object entry : (List<?>) Json.parse(Files.readString(CORPUS.resolve("manifest.json")))) {
            all.add(new String(Files.readAllBytes(CORPUS.resolve((String) ((Map<?, ?>) entry).get("file"))), "UTF-8"));
        }
        return all;
    }

    @Test
    void filesFromGitHub() throws Exception {
        List<String> files = files();
        assertThat(files).hasSize(198);
        files.forEach(SameAsCommonmarkTest::check);
    }

    @Test
    void examplesOfTheSpecifications() {
        List<String> examples = examples();
        assertThat(examples.size()).isGreaterThan(1300);
        examples.forEach(SameAsCommonmarkTest::check);
        // As if in a list and in a quote.
        examples.forEach(it -> check("- " + it.replace("\n", "\n  ")));
        examples.forEach(it -> check("> " + it.replace("\n", "\n> ")));
    }

    @Test
    void piecesPutTogether() {
        Random random = new Random(1);
        for (int i = 0; i < FUZZ; i++) {
            StringBuilder text = new StringBuilder();
            for (int n = 1 + random.nextInt(24); n > 0; n--) {
                text.append(PIECES.get(random.nextInt(PIECES.size())));
            }
            check(text.toString());
        }
    }

    @Test
    void examplesWithChanges() throws Exception {
        Random random = new Random(2);
        List<String> texts = examples();
        for (String file : files()) {
            // Some lines of each file.
            String[] lines = file.split("\n", -1);
            for (int i = 0; i < lines.length; i += 40) {
                texts.add(String.join("\n", List.of(lines).subList(i, Math.min(lines.length, i + 12))));
            }
        }
        for (int i = 0; i < FUZZ; i++) {
            StringBuilder text = new StringBuilder(texts.get(random.nextInt(texts.size())));
            for (int n = 1 + random.nextInt(5); n > 0; n--) {
                int at = random.nextInt(text.length() + 1);
                if (random.nextInt(3) == 0) {
                    text.delete(at, Math.min(text.length(), at + 1 + random.nextInt(4)));
                } else {
                    text.insert(at, PIECES.get(random.nextInt(PIECES.size())));
                }
            }
            check(text.toString());
        }
    }

    @Test
    void namedCharacters() {
        for (String line : Tables.ENTITIES.split(" ")) {
            if (line.length() > 1 && line.charAt(0) < 0x80) {
                check("&" + line + "; [a](b&" + line + ";c)");
            }
        }
    }

    @Test
    void charactersNextToMarks() {
        for (int c = 1; c <= 0x10ffff; c++) {
            // Not what is newer than the Unicode of this JVM.
            if (Character.getType(c) == Character.UNASSIGNED || c >= 0xd800 && c <= 0xf8ff) {
                continue;
            }
            int type = Character.getType(c);
            boolean punctuation = type >= Character.DASH_PUNCTUATION && type <= Character.OTHER_PUNCTUATION
                    || type >= Character.MATH_SYMBOL && type <= Character.FINAL_QUOTE_PUNCTUATION;
            assertWithMessage("%s", Integer.toHexString(c)).that(Chars.isPunctuation(c)).isEqualTo(punctuation);
            if (c < 0x3100) {
                String s = Character.toString(c);
                check("a*" + s + "b*" + s + " _" + s + "b_a " + s + "*c* https://x.org/" + s + "d [" + s + "] m@x.org" + s + "\n\n[" + s + "]: x" + s);
            }
        }
    }

    @Test
    void deepAndLong() {
        for (int n : new int[] {30, 99, 100, 101, 150, 199, 200, 201, 300}) {
            check("> ".repeat(n) + "a");
            check("- ".repeat(n) + "a");
            check("*a ".repeat(n) + "b* ".repeat(n));
            check("**a ".repeat(n) + "b** ".repeat(n));
            check("*".repeat(n) + "a" + "*".repeat(n));
            check("![".repeat(n) + "a" + "](b)".repeat(n));
            check("[".repeat(n) + "a" + "](b)".repeat(n));
            check("![*".repeat(n) + "a" + "*](b)".repeat(n));
            check("~~a _b ".repeat(n) + "c_ d~~ ".repeat(n));
            check("[" + "a".repeat(n + 850) + "]\n\n[" + "a".repeat(n + 850) + "]: x");
            check("[a](" + "(".repeat(n - 99 > 0 ? n - 99 : n) + ")".repeat(n - 99 > 0 ? n - 99 : n) + ")");
        }
    }

    /** Text made to take long, where a parser looks for an end again and again. */
    @Test
    void nothingTakesLong() {
        int n = 20_000;
        for (String s : List.of("*a ".repeat(n), "a* ".repeat(n), "*a_ ".repeat(n), "[".repeat(n), "![".repeat(n), "[a](".repeat(n), "`a".repeat(n), "<".repeat(n),
                "<!--".repeat(n), "<?".repeat(n), "<!X".repeat(n), "<![CDATA[".repeat(n), "<a b='".repeat(n), "&".repeat(n), "\\".repeat(n), "www.".repeat(n),
                "a://".repeat(n), "a@".repeat(n), "a.".repeat(n) + "@", "[a]: b\n".repeat(n), "| a ".repeat(n) + "\n" + "|-".repeat(n), "- a\n".repeat(n),
                "\n".repeat(n), " ".repeat(n), "# ".repeat(n), "~~~\n".repeat(n), "[a][b]".repeat(n), "a\n".repeat(n), "```".repeat(n), "**a~~".repeat(n),
                "`".repeat(n) + "a", "a**b" + "c* ".repeat(n))) {
            long start = System.nanoTime();
            MarkdownToPortableText.convert(s);
            assertWithMessage("milliseconds for " + s.substring(0, 6)).that((System.nanoTime() - start) / 1_000_000).isLessThan(3_000);
        }
    }
}

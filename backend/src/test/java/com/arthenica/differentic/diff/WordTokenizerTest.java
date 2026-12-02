package com.arthenica.differentic.diff;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class WordTokenizerTest {

    private static List<String> show(List<DiffToken> tokens) {
        return tokens.stream().map(t -> code(t.type()) + (t.afterNumbering() ? "*" : "") + ":" + t.text()).toList();
    }

    private static String join(List<DiffToken> tokens) {
        StringBuilder joined = new StringBuilder();
        tokens.forEach(t -> joined.append(t.text()));
        return joined.toString();
    }

    private static String code(DiffToken.Type type) {
        return switch (type) {
            case WORD -> "w";
            case WHITESPACE -> "_";
            case PUNCTUATION -> "p";
            case SYMBOL -> "y";
            case NUMBERING -> "n";
            case BREAK -> "|";
        };
    }

    @Test
    void wordsKeepDigitSeparatorsApostrophesAndPercent() {
        assertThat(show(WordTokenizer.paragraph("Version 4.2 costs $1,000 (5%), don't wait.")))
                .containsExactly("w:Version", "_: ", "w:4.2", "_: ", "w:costs", "_: ", "y:$", "w:1,000", "_: ", "p:(",
                        "w:5%", "p:)", "p:,", "_: ", "w:don't", "_: ", "w:wait", "p:.");
    }

    @Test
    void tokenTypesAreDistinct() {
        List<DiffToken> tokens = WordTokenizer.paragraph("C++ is fun_ok - see e.g. *this*");
        assertThat(show(tokens)).containsExactly(
                "w:C", "y:+", "y:+", "_: ", "w:is", "_: ", "w:fun", "p:_", "w:ok", "_: ", "p:-", "_: ", "w:see", "_: ",
                "w:e", "p:.", "w:g", "p:.", "_: ", "p:*", "w:this", "p:*");
    }

    @Test
    void listNumberingIsRecognisedAtLineStartsOnly() {
        // (iv) is multi-letter parenthesized text, not an agreed marker; iv) is the Roman list form.
        List<DiffToken> tokens = WordTokenizer.paragraph("1. Apples and 2. pears\n  b) Plums\n> (iv) Figs\n> iv) Limes\n- Dates");
        assertThat(tokens).filteredOn(t -> t.type() == DiffToken.Type.NUMBERING)
                .extracting(DiffToken::text).containsExactly("1.", "b)", "iv)");
        assertThat(tokens).filteredOn(DiffToken::afterNumbering).extracting(DiffToken::text).containsExactly(" ", " ", " ");
        assertThat(tokens.getFirst().text()).isEqualTo("1.");
        assertThat(show(tokens)).containsSubsequence("y:>", "_: ", "p:(", "w:iv", "p:)", "_: ", "w:Figs");
    }

    /** Paragraph line starts: the recognised marker, or {@code -} when the line has no numbering token. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "(a) item|(a)",
        "(Z) item|(Z)",
        "(12) item|(12)",
        "(999) item|(999)",
        "3) item|3)",
        "12. item|12.",
        "a. item|a.",
        "B) item|B)",
        "iv. item|iv.",
        "iv) item|iv)",
        "XII. item|XII.",
        "\"   (a) indented\"|(a)",
        "\"\t3) tabbed\"|3)",
        "> > (12) quoted|(12)",
        ">iv. quoted|iv.",
        "1.\u00A0item|1.",
        "(API) reference|-",
        "(RFC) reference|-",
        "(iv) reference|-",
        "> (API) reference|-",
        "\"  (iv) reference\"|-",
        "(a1) term|-",
        "(1a) term|-",
        "(0) item|-",
        "(1000) item|-",
        "0. item|-",
        "2024. budget|-",
        "1000) item|-",
        "ab. item|-",
        "iiii. item|-",
        "(a)item|-",
        "3)item|-",
        "1.|-",
        "- item|-",
        "* item|-",
        "- [x] item|-",
        "- 1. item|-",
        "see (a) and iv. here|-"
    })
    void orderedListMarkersFollowTheAgreedGrammar(String text, String marker) {
        List<DiffToken> tokens = WordTokenizer.paragraph(text);
        List<String> numbering = tokens.stream().filter(t -> t.type() == DiffToken.Type.NUMBERING).map(DiffToken::text).toList();
        if (marker.equals("-")) {
            assertThat(numbering).as(text).isEmpty();
            assertThat(tokens).noneMatch(DiffToken::afterNumbering);
        } else {
            assertThat(numbering).as(text).containsExactly(marker);
            assertThat(tokens).filteredOn(DiffToken::afterNumbering).singleElement()
                    .satisfies(t -> assertThat(t.text()).matches("[ \\t\u00A0]+"));
        }
        assertThat(join(tokens)).isEqualTo(text);
    }

    @Test
    void parenthesizedProseStaysOrdinaryDiffText() {
        assertThat(show(WordTokenizer.paragraph("(API) reference documentation lists stable details.")))
                .startsWith("p:(", "w:API", "p:)", "_: ", "w:reference");
        assertThat(show(WordTokenizer.paragraph("> (RFC) reference")))
                .containsExactly("y:>", "_: ", "p:(", "w:RFC", "p:)", "_: ", "w:reference");
        assertThat(show(WordTokenizer.paragraph("(a1) term")))
                .containsExactly("p:(", "w:a1", "p:)", "_: ", "w:term");
    }

    @Test
    void markersAreRecognisedOnEveryLineButNotInsideOne() {
        List<DiffToken> tokens = WordTokenizer.paragraph("(a) first and (b) inner\n  (12) second iv. inner\n> iv) third 3) inner");
        assertThat(tokens).filteredOn(t -> t.type() == DiffToken.Type.NUMBERING)
                .extracting(DiffToken::text).containsExactly("(a)", "(12)", "iv)");
        assertThat(join(tokens)).isEqualTo("(a) first and (b) inner\n  (12) second iv. inner\n> iv) third 3) inner");
    }

    /** Heading starts: the recognised leading number, or {@code -} when the heading has none. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "1.2 Project Scope|1.2",
        "1.2.3 Scope|1.2.3",
        "1.2. Scope|1.2.",
        "12 Scope|12",
        "12. Scope|12.",
        "3) Scope|3)",
        "(a) Scope|(a)",
        "b. Scope|b.",
        "C) Scope|C)",
        "IV. Results|IV.",
        "iv) Results|iv)",
        "\"  2. Indented\"|2.",
        "2024 Budget|-",
        "2024. Budget|-",
        "0 Preface|-",
        "(12) Scope|-",
        "(iv) Scope|-",
        "(API) Scope|-",
        "(a1) Scope|-",
        "1.2Scope|-",
        "12|-",
        "\"1.2 \"|-",
        "Scope 1.2 inside|-"
    })
    void headingNumbersFollowTheAgreedGrammar(String text, String marker) {
        List<DiffToken> tokens = WordTokenizer.heading(text);
        List<String> numbering = tokens.stream().filter(t -> t.type() == DiffToken.Type.NUMBERING).map(DiffToken::text).toList();
        if (marker.equals("-")) {
            assertThat(numbering).as(text).isEmpty();
        } else {
            assertThat(numbering).as(text).containsExactly(marker);
        }
        assertThat(join(tokens)).isEqualTo(text);
    }

    @Test
    void headingNumberNeedsFollowingText() {
        assertThat(WordTokenizer.heading("1.2 Project Scope").getFirst())
                .isEqualTo(DiffToken.of(DiffToken.Type.NUMBERING, "1.2"));
        assertThat(WordTokenizer.heading("IV. Results").getFirst().type()).isEqualTo(DiffToken.Type.NUMBERING);
        assertThat(WordTokenizer.heading("2024 Budget").getFirst().type()).isEqualTo(DiffToken.Type.WORD);
        assertThat(WordTokenizer.heading("12").getFirst().type()).isEqualTo(DiffToken.Type.WORD);
    }

    @Test
    void tokensReproduceTheTextExactly() {
        for (String text : List.of("  indented code\n\tline two  ", "a b c", "emoji 😀 ok", "1)  x\n\n2)\ty")) {
            StringBuilder joined = new StringBuilder();
            WordTokenizer.paragraph(text).forEach(t -> joined.append(t.text()));
            assertThat(joined.toString()).isEqualTo(text);
        }
    }

    @Test
    void keysFollowTheIgnoreSettings() {
        DiffToken word = DiffToken.of(DiffToken.Type.WORD, "Hello");
        DiffToken marker = DiffToken.of(DiffToken.Type.NUMBERING, "A.");
        DiffToken space = new DiffToken(DiffToken.Type.WHITESPACE, " ", true);
        assertThat(word.key(IgnoreSettings.NONE)).isEqualTo("WHello");
        assertThat(word.key(IgnoreSettings.of(IgnoreCategory.CASE))).isEqualTo("Whello");
        assertThat(marker.key(IgnoreSettings.of(IgnoreCategory.PUNCTUATION, IgnoreCategory.CASE))).isEqualTo("Na");
        assertThat(marker.key(IgnoreSettings.of(IgnoreCategory.NUMBERING))).isNull();
        assertThat(space.key(IgnoreSettings.of(IgnoreCategory.NUMBERING))).isNull();
        assertThat(space.key(IgnoreSettings.of(IgnoreCategory.WHITESPACE))).isNull();
        assertThat(space.key(IgnoreSettings.NONE)).isEqualTo("S ");
        assertThat(DiffToken.of(DiffToken.Type.PUNCTUATION, ",").key(IgnoreSettings.of(IgnoreCategory.PUNCTUATION))).isNull();
        assertThat(DiffToken.of(DiffToken.Type.SYMBOL, "+").key(IgnoreSettings.of(IgnoreCategory.PUNCTUATION))).isEqualTo("Y+");
        assertThat(DiffToken.BREAK.key(IgnoreSettings.of(IgnoreCategory.values()))).isEqualTo("B");
    }
}

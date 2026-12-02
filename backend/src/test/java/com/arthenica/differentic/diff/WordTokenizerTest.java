package com.arthenica.differentic.diff;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class WordTokenizerTest {

    private static List<String> show(List<DiffToken> tokens) {
        return tokens.stream().map(t -> code(t.type()) + (t.afterNumbering() ? "*" : "") + ":" + t.text()).toList();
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
        List<DiffToken> tokens = WordTokenizer.paragraph("1. Apples and 2. pears\n  b) Plums\n> (iv) Figs\n- Dates");
        assertThat(tokens).filteredOn(t -> t.type() == DiffToken.Type.NUMBERING)
                .extracting(DiffToken::text).containsExactly("1.", "b)", "(iv)");
        assertThat(tokens).filteredOn(DiffToken::afterNumbering).extracting(DiffToken::text).containsExactly(" ", " ", " ");
        assertThat(tokens.getFirst().text()).isEqualTo("1.");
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

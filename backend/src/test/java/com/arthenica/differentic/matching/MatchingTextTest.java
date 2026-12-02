package com.arthenica.differentic.matching;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class MatchingTextTest {

    @Test
    void cosmeticHeadingEditsNormaliseToTheSameHeading() {
        assertThat(MatchingText.normalizeHeading("1.2  PROJECT   SCOPE:")).isEqualTo("project scope");
        assertThat(MatchingText.normalizeHeading("Project Scope")).isEqualTo("project scope");
        assertThat(MatchingText.normalizeHeading("  project — scope!  ")).isEqualTo("project scope");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "1 Scope|scope",
        "1. Scope|scope",
        "1.2.3 Scope|scope",
        "3) Scope|scope",
        "A. Scope|scope",
        "b) Scope|scope",
        "(a) Scope|scope",
        "IV. Scope|scope",
        "ix) Scope|scope",
        "12. Scope|scope",
        "1.2. Scope|scope",
        "2024 Budget|2024 budget",
        "2024. Budget|2024 budget",
        "0 Preface|0 preface",
        "(12) Scope|12 scope",
        "(iv) Scope|iv scope",
        "(API) Scope|api scope",
        "(a1) Scope|a1 scope",
        "1.2Scope|1.2scope",
        "Section 4.2|section 4.2",
        "1.2|1.2",
        "C++ Support|c++ support",
        "Growth of 5%|growth of 5%"
    })
    void stripsOnlyRecognisedLeadingSectionNumbers(String heading, String normalised) {
        assertThat(MatchingText.normalizeHeading(heading)).isEqualTo(normalised);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", ":", "—", "**"})
    void absentOrTokenlessHeadingsAreMissing(String heading) {
        assertThat(MatchingText.normalizeHeading(heading)).isNull();
    }

    @Test
    void meaningfulTermsSurviveWhileSeparatorsAndListMarkersSupplyNoTokens() {
        String body = """
                - We use C++ for 5% of the work, per section 4.2; see (notes).
                1. Second item: "quoted" text!
                """;

        assertThat(MatchingText.bodyTokens(body)).containsExactly(
                "we", "use", "c++", "for", "5%", "of", "the", "work", "per", "section", "4.2", "see", "notes",
                "second", "item", "quoted", "text");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "- item|item",
        "* item|item",
        "+ item|item",
        "• item|item",
        "12. item|item",
        "3) item|item",
        "a. item|item",
        "b) item|item",
        "(c) item|item",
        "(12) item|item",
        "iv. item|item",
        "iv) item|item",
        "XII. item|item",
        "(Z) item|item",
        "(999) item|item",
        "> > - [x] item|item",
        "- [ ] item|item",
        "1. [x] item|item",
        "(a) [ ] item|item",
        "- [y] item|y item",
        "'   - nested item'|nested item",
        "'  (a) indented item'|indented item",
        "'\t3) tabbed item'|tabbed item",
        "> (12) quoted item|quoted item",
        ">iv. quoted item|quoted item",
        "1.\u00A0item|item"
    })
    void skipsOneRecognisedListMarkerPerLine(String line, String tokens) {
        assertThat(String.join(" ", MatchingText.bodyTokens(line))).isEqualTo(tokens);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "(API) reference|api reference",
        "(RFC) reference|rfc reference",
        "(iv) reference|iv reference",
        "'  (API) reference'|api reference",
        "> (RFC) reference|rfc reference",
        "> > (iv) reference|iv reference",
        "(a1) term|a1 term",
        "(1a) term|1a term",
        "(0) item|0 item",
        "(1000) item|1000 item",
        "0. item|0 item",
        "2024. budget|2024 budget",
        "1000) item|1000 item",
        "ab. item|ab item",
        "iiii. item|iiii item",
        "(a)item|a item",
        "3)item|3 item",
        "-item|item"
    })
    void keepsParenthesizedProseAndUnrecognisedPrefixesAsContent(String line, String tokens) {
        assertThat(String.join(" ", MatchingText.bodyTokens(line))).isEqualTo(tokens);
    }

    @Test
    void listMarkersAreRecognisedOnlyAtTheStartOfALine() {
        assertThat(MatchingText.bodyTokens("Choose option a) or b) here")).containsExactly(
                "choose", "option", "a", "or", "b", "here");
        assertThat(MatchingText.bodyTokens("1. 2. two")).containsExactly("2", "two");
        assertThat(MatchingText.bodyTokens("(a) first and (b) inner\n  (12) second iv. inner")).containsExactly(
                "first", "and", "b", "inner", "second", "iv", "inner");
    }

    @Test
    void tokenJoinersPrefixesAndSuffixes() {
        assertThat(MatchingText.bodyTokens("Costs $5 and €12, then 40,000 units; ticket #42, C# and F#."))
                .containsExactly("costs", "$5", "and", "€12", "then", "40,000", "units", "ticket", "#42", "c#", "and", "f#");
        assertThat(MatchingText.bodyTokens("Don't use snake_case or e.g. state-of-the-art and/or a+b."))
                .containsExactly("don't", "use", "snake_case", "or", "e.g", "state", "of", "the", "art", "and", "or", "a", "b");
        assertThat(MatchingText.bodyTokens("Version 4.2. Next")).containsExactly("version", "4.2", "next");
    }

    @Test
    void foldsCaseWidthAndApostrophesIndependentlyOfIgnoreSettings() {
        assertThat(MatchingText.bodyTokens("DON’T Ｓｔｏｐ")).containsExactly("don't", "stop");
        assertThat(MatchingText.bodyTokens("Café naïve")).isEqualTo(MatchingText.bodyTokens("café naïve"));
    }

    @Test
    void emptyOrPunctuationOnlyBodiesHaveNoTokens() {
        assertThat(MatchingText.bodyTokens("")).isEmpty();
        assertThat(MatchingText.bodyTokens("---\n\n***\n> ")).isEmpty();
    }
}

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
        "2024 Budget|2024 budget",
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
        "> > - [x] item|item",
        "- [ ] item|item",
        "   - nested item|nested item"
    })
    void skipsOneRecognisedListMarkerPerLine(String line, String tokens) {
        assertThat(String.join(" ", MatchingText.bodyTokens(line))).isEqualTo(tokens);
    }

    @Test
    void listMarkersAreRecognisedOnlyAtTheStartOfALine() {
        assertThat(MatchingText.bodyTokens("Choose option a) or b) here")).containsExactly(
                "choose", "option", "a", "or", "b", "here");
        assertThat(MatchingText.bodyTokens("1. 2. two")).containsExactly("2", "two");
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

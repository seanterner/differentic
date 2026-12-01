package com.arthenica.differentic.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.arthenica.differentic.matching.HeadingEvidence.Method;
import org.junit.jupiter.api.Test;

class HeadingEvidenceTest {

    private static HeadingEvidence score(String source, String target) {
        return HeadingEvidence.of(MatchingText.normalizeHeading(source), MatchingText.normalizeHeading(target));
    }

    @Test
    void exactNormalisedHeadingsScoreOneWithoutLevenshtein() {
        assertThat(score("1.2  PROJECT   SCOPE:", "Project Scope"))
                .isEqualTo(new HeadingEvidence(1.0, Method.EXACT, null));
    }

    @Test
    void missingHeadingSuppliesZeroEvidence() {
        assertThat(score(null, "Scope")).isEqualTo(new HeadingEvidence(0.0, Method.MISSING, null));
        assertThat(score("Scope", ":")).isEqualTo(new HeadingEvidence(0.0, Method.MISSING, null));
        assertThat(score(null, null)).isEqualTo(new HeadingEvidence(0.0, Method.MISSING, null));
    }

    @Test
    void renamedHeadingUsesLevenshteinOverTheLongerHeading() {
        // "budget" (6) -> "costs and funding" (17): 15 edits.
        HeadingEvidence renamed = score("Budget", "Costs and Funding");
        assertThat(renamed.method()).isEqualTo(Method.LEVENSHTEIN);
        assertThat(renamed.distance()).isEqualTo(15);
        assertThat(renamed.score()).isCloseTo(1.0 - 15.0 / 17.0, within(1e-12));
        assertThat(renamed.score()).isCloseTo(0.118, within(5e-4));
    }

    @Test
    void cosmeticEditsAreFreeButMeaningfulPunctuationAndNumbersCost() {
        assertThat(score("Scope:", "SCOPE").method()).isEqualTo(Method.EXACT);

        HeadingEvidence plusPlus = score("C++ Support", "C Support");
        assertThat(plusPlus.distance()).isEqualTo(2);
        assertThat(plusPlus.score()).isCloseTo(1.0 - 2.0 / 11.0, within(1e-12));

        HeadingEvidence version = score("Section 4.2", "Section 4.3");
        assertThat(version.distance()).isEqualTo(1);
        assertThat(version.score()).isCloseTo(1.0 - 1.0 / 11.0, within(1e-12));

        HeadingEvidence percent = score("Growth of 5%", "Growth of 5");
        assertThat(percent.distance()).isEqualTo(1);
    }

    @Test
    void convertsANonzeroDistanceToSimilarity() {
        assertThat(HeadingEvidence.similarity(1, 4, 5)).isEqualTo(0.8);
        assertThat(HeadingEvidence.similarity(5, 5, 3)).isEqualTo(0.0);
        assertThat(HeadingEvidence.similarity(3, 12, 12)).isEqualTo(0.75);
    }
}

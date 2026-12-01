package com.arthenica.differentic.matching;

import java.util.List;
import java.util.Objects;

/**
 * Everything calculated for one candidate pair. Components that were not calculated are
 * {@code null} and listed in {@link #skipped()} with the reason.
 *
 * @param sourceTokenCount distinct body tokens in the source section
 * @param targetTokenCount distinct body tokens in the target section
 * @param bodyScore {@code null} only when both bodies have no tokens
 * @param overallScore {@code null} when the pair is ineligible
 * @param trigramJaccard {@code null} unless the pair contended in a close tie
 */
public record PairEvidence(
        String sourceSectionId,
        int sourceIndex,
        String targetSectionId,
        int targetIndex,
        HeadingEvidence heading,
        int sourceTokenCount,
        int targetTokenCount,
        Double tokenJaccard,
        Double weightedJaccard,
        Double tfidfCosine,
        Double weightedTfidf,
        Double bodyScore,
        BodyEvidence bodyEvidence,
        Eligibility eligibility,
        Double overallScore,
        Double trigramJaccard,
        List<SkippedComponent> skipped) {

    /** Which calculation supplied the body score. */
    public enum BodyEvidence {
        TOKEN_JACCARD,
        TFIDF_COSINE,
        EMPTY_BODIES
    }

    public enum Eligibility {
        BODY_FLOOR_MET,
        BELOW_BODY_FLOOR,
        EMPTY_BODIES_EXACT_HEADING,
        EMPTY_BODIES_HEADING_MISMATCH;

        public boolean eligible() {
            return this == BODY_FLOOR_MET || this == EMPTY_BODIES_EXACT_HEADING;
        }
    }

    public enum Component {
        HEADING_LEVENSHTEIN,
        TOKEN_JACCARD,
        TFIDF_COSINE,
        OVERALL_SCORE,
        TRIGRAM_JACCARD
    }

    public enum SkipReason {
        HEADING_MISSING,
        HEADINGS_EQUAL,
        EMPTY_BODIES,
        PRIMARY_AT_OR_ABOVE_THRESHOLD,
        INELIGIBLE,
        NOT_IN_TIE
    }

    /** A score component that was not calculated, and why. */
    public record SkippedComponent(Component component, SkipReason reason) {}

    public PairEvidence {
        Objects.requireNonNull(sourceSectionId, "sourceSectionId");
        Objects.requireNonNull(targetSectionId, "targetSectionId");
        Objects.requireNonNull(heading, "heading");
        Objects.requireNonNull(bodyEvidence, "bodyEvidence");
        Objects.requireNonNull(eligibility, "eligibility");
        skipped = List.copyOf(skipped);
    }

    public boolean eligible() {
        return eligibility.eligible();
    }
}

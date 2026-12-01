package com.arthenica.differentic.matching;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Section matching settings. The overall score is {@code body + headingBonus × heading} and is
 * calculated only for pairs whose body score reaches {@code bodyFloor}.
 *
 * @param jaccardWeight multiplier applied to distinct word-token Jaccard (the primary body score)
 * @param fallbackThreshold TF-IDF cosine is calculated only when weighted Jaccard is strictly below this
 * @param tfidfWeight multiplier applied to TF-IDF cosine
 * @param bodyFloor minimum body score for eligibility
 * @param headingBonus multiplier applied to heading evidence and added to the body score
 * @param tieMargin eligible candidates within this distance of the best score, inclusive, contend
 */
@ConfigurationProperties("differentic.matching")
public record MatchingProperties(
        @DefaultValue("1.0") double jaccardWeight,
        @DefaultValue("0.5") double fallbackThreshold,
        @DefaultValue("0.9") double tfidfWeight,
        @DefaultValue("0.35") double bodyFloor,
        @DefaultValue("0.1") double headingBonus,
        @DefaultValue("0.02") double tieMargin) {

    public MatchingProperties {
        requireNonNegative("jaccard-weight", jaccardWeight);
        requireNonNegative("fallback-threshold", fallbackThreshold);
        requireNonNegative("tfidf-weight", tfidfWeight);
        requireNonNegative("body-floor", bodyFloor);
        requireNonNegative("heading-bonus", headingBonus);
        requireNonNegative("tie-margin", tieMargin);
    }

    /** The agreed defaults. */
    public static MatchingProperties defaults() {
        return new MatchingProperties(1.0, 0.5, 0.9, 0.35, 0.1, 0.02);
    }

    private static void requireNonNegative(String name, double value) {
        if (!Double.isFinite(value) || value < 0) {
            throw new IllegalArgumentException("differentic.matching." + name + " must be a finite, non-negative number");
        }
    }
}

package com.arthenica.differentic.matching;

import org.apache.commons.text.similarity.LevenshteinDistance;

/**
 * Heading evidence for one candidate pair.
 *
 * @param score 1.0 for equal normalised headings, {@code 1 − d / max(len)} for differing ones, 0 when
 *     either heading is missing
 * @param distance the Levenshtein distance, or {@code null} when it was not calculated
 */
public record HeadingEvidence(double score, Method method, Integer distance) {

    public enum Method {
        EXACT,
        LEVENSHTEIN,
        MISSING
    }

    private static final LevenshteinDistance LEVENSHTEIN = LevenshteinDistance.getDefaultInstance();

    /** Scores two normalised headings; {@code null} means the heading is missing. */
    public static HeadingEvidence of(String source, String target) {
        if (source == null || target == null) {
            return new HeadingEvidence(0.0, Method.MISSING, null);
        }
        if (source.equals(target)) {
            return new HeadingEvidence(1.0, Method.EXACT, null);
        }
        int distance = LEVENSHTEIN.apply(source, target);
        return new HeadingEvidence(similarity(distance, source.length(), target.length()), Method.LEVENSHTEIN, distance);
    }

    /** Converts an edit distance to a 0–1 similarity using the longer string as the denominator. */
    static double similarity(int distance, int sourceLength, int targetLength) {
        int longer = Math.max(sourceLength, targetLength);
        return longer == 0 ? 1.0 : 1.0 - (double) distance / longer;
    }
}

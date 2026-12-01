package com.arthenica.differentic.matching;

import com.arthenica.differentic.trace.TracePayload;
import java.util.List;

/**
 * Payload of {@code section_pair_scored}: the evidence calculated for one candidate pair. Components
 * that were not calculated are omitted and listed in {@code skipped} with the reason. Carries no
 * headings or body text.
 */
public record SectionPairScoredPayload(
        String sourceSectionId,
        String targetSectionId,
        double headingScore,
        HeadingEvidence.Method headingMethod,
        Integer headingDistance,
        int sourceTokenCount,
        int targetTokenCount,
        Double tokenJaccard,
        Double weightedJaccard,
        Double tfidfCosine,
        Double weightedTfidf,
        Double bodyScore,
        PairEvidence.BodyEvidence bodyEvidence,
        PairEvidence.Eligibility eligibility,
        Double overallScore,
        Double trigramJaccard,
        List<PairEvidence.SkippedComponent> skipped)
        implements TracePayload {

    public static SectionPairScoredPayload from(PairEvidence evidence) {
        return new SectionPairScoredPayload(
                evidence.sourceSectionId(),
                evidence.targetSectionId(),
                evidence.heading().score(),
                evidence.heading().method(),
                evidence.heading().distance(),
                evidence.sourceTokenCount(),
                evidence.targetTokenCount(),
                evidence.tokenJaccard(),
                evidence.weightedJaccard(),
                evidence.tfidfCosine(),
                evidence.weightedTfidf(),
                evidence.bodyScore(),
                evidence.bodyEvidence(),
                evidence.eligibility(),
                evidence.overallScore(),
                evidence.trigramJaccard(),
                evidence.skipped());
    }
}

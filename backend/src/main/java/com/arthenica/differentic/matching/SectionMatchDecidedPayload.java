package com.arthenica.differentic.matching;

import com.arthenica.differentic.trace.TracePayload;
import java.util.List;

/**
 * Payload of {@code section_match_decided}: the selected pair with its ranking and tie-break
 * provenance, or the unmatched outcome and its reason. Carries no headings or body text.
 */
public record SectionMatchDecidedPayload(
        String sourceSectionId,
        MatchDecision.Outcome outcome,
        int assignmentOrder,
        int candidateCount,
        int eligibleCount,
        List<String> unavailableTargetIds,
        String targetSectionId,
        Integer rank,
        Double overallScore,
        Double bodyScore,
        Double headingScore,
        Double trigramJaccard,
        MatchDecision.TieBreak tieBreak,
        List<String> contenderIds,
        MatchDecision.UnmatchedReason unmatchedReason)
        implements TracePayload {

    public static SectionMatchDecidedPayload from(MatchDecision decision) {
        return new SectionMatchDecidedPayload(
                decision.sourceSectionId(),
                decision.outcome(),
                decision.assignmentOrder(),
                decision.candidateCount(),
                decision.eligibleCount(),
                decision.unavailableTargetIds(),
                decision.targetSectionId(),
                decision.rank(),
                decision.overallScore(),
                decision.bodyScore(),
                decision.headingScore(),
                decision.trigramJaccard(),
                decision.tieBreak(),
                decision.contenderIds(),
                decision.unmatchedReason());
    }
}

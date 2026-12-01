package com.arthenica.differentic.matching;

import java.util.List;
import java.util.Objects;

/**
 * The final outcome for one source section.
 *
 * @param assignmentOrder 1-based position in which the source was assigned
 * @param candidateCount candidates scored for this source
 * @param eligibleCount eligible candidates for this source
 * @param unavailableTargetIds eligible targets already taken by earlier sources, in target order
 * @param rank 1-based position of the winner among this source's eligible candidates ordered by
 *     overall score, then target order; {@code null} when unmatched
 * @param contenderIds the free targets within the tie margin, in target order, including the
 *     winner; {@code null} when unmatched
 * @param unmatchedReason {@code null} when matched
 */
public record MatchDecision(
        String sourceSectionId,
        int sourceIndex,
        Outcome outcome,
        int assignmentOrder,
        int candidateCount,
        int eligibleCount,
        List<String> unavailableTargetIds,
        String targetSectionId,
        Integer targetIndex,
        Integer rank,
        Double overallScore,
        Double bodyScore,
        Double headingScore,
        Double trigramJaccard,
        TieBreak tieBreak,
        List<String> contenderIds,
        UnmatchedReason unmatchedReason) {

    public enum Outcome {
        MATCHED,
        UNMATCHED
    }

    /** How the winner was chosen among free eligible candidates. */
    public enum TieBreak {
        /** One candidate was within the margin of the best free score. */
        NONE,
        /** Several contended and the highest word-trigram Jaccard won. */
        TRIGRAM,
        /** Several contended with equal best trigram scores and the first in target order won. */
        TARGET_ORDER
    }

    public enum UnmatchedReason {
        NO_CANDIDATES,
        NO_ELIGIBLE_CANDIDATE,
        ELIGIBLE_TARGETS_TAKEN
    }

    public MatchDecision {
        Objects.requireNonNull(sourceSectionId, "sourceSectionId");
        Objects.requireNonNull(outcome, "outcome");
        unavailableTargetIds = List.copyOf(unavailableTargetIds);
        contenderIds = contenderIds == null ? null : List.copyOf(contenderIds);
    }

    public boolean matched() {
        return outcome == Outcome.MATCHED;
    }
}

package com.arthenica.differentic.matching;

import java.util.List;

/**
 * The full matching result: evidence for every candidate, one decision per source section, and the
 * resulting pairing.
 *
 * @param candidates one entry per source and target pair, ordered by source then target
 * @param decisions one entry per source section, in source order
 */
public record MatchingOutcome(List<PairEvidence> candidates, List<MatchDecision> decisions, SectionMatching matching) {

    public MatchingOutcome {
        candidates = List.copyOf(candidates);
        decisions = List.copyOf(decisions);
    }
}

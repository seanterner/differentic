package com.arthenica.differentic.diff;

import java.util.List;
import java.util.Objects;

/** The unified comparison: every section of both documents, in review order. */
public record UnifiedDiff(WordAlgorithm algorithm, List<IgnoreCategory> ignore, List<UnifiedSection> sections) {

    public UnifiedDiff {
        Objects.requireNonNull(algorithm, "algorithm");
        ignore = List.copyOf(ignore);
        sections = List.copyOf(sections);
    }
}

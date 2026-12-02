package com.arthenica.differentic.compare;

import java.util.Objects;

/** A started comparison failed unexpectedly. {@code comparison_failed} has already been recorded. */
public final class ComparisonFailedException extends RuntimeException {

    private final String comparisonId;
    private final ComparisonStage stage;

    public ComparisonFailedException(String comparisonId, ComparisonStage stage, Throwable cause) {
        super("Comparison " + comparisonId + " failed during " + stage, cause);
        this.comparisonId = Objects.requireNonNull(comparisonId, "comparisonId");
        this.stage = Objects.requireNonNull(stage, "stage");
    }

    public String comparisonId() {
        return comparisonId;
    }

    public ComparisonStage stage() {
        return stage;
    }
}

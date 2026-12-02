package com.arthenica.differentic.compare;

import com.arthenica.differentic.diff.UnifiedDiff;
import java.util.Objects;

/** A completed comparison of two cached uploads. */
public record ComparisonResult(String comparisonId, String oldFileId, String newFileId, UnifiedDiff diff) {

    public ComparisonResult {
        Objects.requireNonNull(comparisonId, "comparisonId");
        Objects.requireNonNull(oldFileId, "oldFileId");
        Objects.requireNonNull(newFileId, "newFileId");
        Objects.requireNonNull(diff, "diff");
    }
}

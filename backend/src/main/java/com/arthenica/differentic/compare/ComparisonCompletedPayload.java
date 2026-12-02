package com.arthenica.differentic.compare;

import com.arthenica.differentic.diff.UnifiedDiff;
import com.arthenica.differentic.diff.UnifiedSection;
import com.arthenica.differentic.trace.TracePayload;

/** Payload of {@code comparison_completed}: final status, duration, and unified section counts. */
public record ComparisonCompletedPayload(
        String status,
        long durationMicros,
        int unifiedSectionCount,
        int unchangedCount,
        int modifiedCount,
        int addedCount,
        int removedCount,
        int movedCount)
        implements TracePayload {

    static final String COMPLETED = "COMPLETED";

    static ComparisonCompletedPayload of(long durationMicros, UnifiedDiff diff) {
        int unchanged = 0, modified = 0, added = 0, removed = 0, moved = 0;
        for (UnifiedSection section : diff.sections()) {
            switch (section.change()) {
                case UNCHANGED -> unchanged++;
                case MODIFIED -> modified++;
                case ADDED -> added++;
                case REMOVED -> removed++;
            }
            if (section.moved()) {
                moved++;
            }
        }
        return new ComparisonCompletedPayload(
                COMPLETED, durationMicros, diff.sections().size(), unchanged, modified, added, removed, moved);
    }
}

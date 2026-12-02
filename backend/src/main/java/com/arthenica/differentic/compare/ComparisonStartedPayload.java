package com.arthenica.differentic.compare;

import com.arthenica.differentic.diff.IgnoreCategory;
import com.arthenica.differentic.diff.WordAlgorithm;
import com.arthenica.differentic.trace.TracePayload;
import java.util.List;

/**
 * Payload of {@code comparison_started}. The file IDs join the comparison to the existing
 * {@code file_registered} events, including when several comparisons reuse one upload.
 */
public record ComparisonStartedPayload(
        String originalFileId, String revisedFileId, WordAlgorithm algorithm, List<IgnoreCategory> ignore)
        implements TracePayload {}

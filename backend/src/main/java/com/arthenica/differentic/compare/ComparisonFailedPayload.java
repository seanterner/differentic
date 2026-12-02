package com.arthenica.differentic.compare;

import com.arthenica.differentic.trace.TracePayload;

/**
 * Payload of {@code comparison_failed}. Records the exception's simple class name only: its message
 * could contain document text and is never written to the trace.
 */
public record ComparisonFailedPayload(
        String status, long durationMicros, ComparisonStage stage, String errorCode, String errorType)
        implements TracePayload {

    static final String FAILED = "FAILED";
    static final String ERROR_CODE = "COMPARISON_FAILED";

    static ComparisonFailedPayload of(long durationMicros, ComparisonStage stage, Throwable error) {
        return new ComparisonFailedPayload(FAILED, durationMicros, stage, ERROR_CODE, error.getClass().getSimpleName());
    }
}

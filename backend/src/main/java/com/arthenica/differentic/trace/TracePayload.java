package com.arthenica.differentic.trace;

/**
 * Marker for event payload records. Routine payloads carry only IDs, counts, scores, durations,
 * enum values, and configuration values: never document body text, headings, or paragraphs.
 * Record components are written as snake_case JSON fields; null components are omitted.
 */
public interface TracePayload {}

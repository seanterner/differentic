package com.arthenica.differentic.trace;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** The shared envelope written as one JSONL record. Field names are serialized in snake_case. */
@JsonPropertyOrder({
    "eventId",
    "eventType",
    "schemaVersion",
    "timestamp",
    "writerRunId",
    "seq",
    "engineVersion",
    "configVersion",
    "fileId",
    "comparisonId",
    "payload"
})
record TraceEnvelope(
        String eventId,
        String eventType,
        int schemaVersion,
        String timestamp,
        String writerRunId,
        long seq,
        String engineVersion,
        String configVersion,
        String fileId,
        String comparisonId,
        TracePayload payload) {}

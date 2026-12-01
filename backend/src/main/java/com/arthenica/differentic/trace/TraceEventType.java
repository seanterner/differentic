package com.arthenica.differentic.trace;

/**
 * Registered trace event types with their wire name, payload schema version, and correlation key.
 * {@code file_registered} is keyed by file ID; every comparison event is keyed by comparison ID.
 */
public enum TraceEventType {
    FILE_REGISTERED("file_registered", 1, TraceKey.Kind.FILE),
    COMPARISON_STARTED("comparison_started", 1, TraceKey.Kind.COMPARISON),
    SECTIONS_EXTRACTED("sections_extracted", 1, TraceKey.Kind.COMPARISON),
    SECTION_PAIR_SCORED("section_pair_scored", 1, TraceKey.Kind.COMPARISON),
    SECTION_MATCH_DECIDED("section_match_decided", 1, TraceKey.Kind.COMPARISON),
    WORD_DIFF_COMPUTED("word_diff_computed", 1, TraceKey.Kind.COMPARISON),
    WORD_DIFF_FALLBACK("word_diff_fallback", 1, TraceKey.Kind.COMPARISON),
    WORD_DIFF_BLOCK_COARSENED("word_diff_block_coarsened", 1, TraceKey.Kind.COMPARISON),
    COMPARISON_COMPLETED("comparison_completed", 1, TraceKey.Kind.COMPARISON),
    COMPARISON_FAILED("comparison_failed", 1, TraceKey.Kind.COMPARISON),
    PAIRING_OVERRIDDEN("pairing_overridden", 1, TraceKey.Kind.COMPARISON);

    private final String wireName;
    private final int schemaVersion;
    private final TraceKey.Kind keyKind;

    TraceEventType(String wireName, int schemaVersion, TraceKey.Kind keyKind) {
        this.wireName = wireName;
        this.schemaVersion = schemaVersion;
        this.keyKind = keyKind;
    }

    public String wireName() {
        return wireName;
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    public TraceKey.Kind keyKind() {
        return keyKind;
    }
}

package com.arthenica.differentic.trace;

import java.util.Objects;

/** The correlation key of a trace event: a file ID for registrations, a comparison ID otherwise. */
public record TraceKey(Kind kind, String id) {

    public enum Kind {
        FILE,
        COMPARISON
    }

    public TraceKey {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("Trace key ID must not be blank");
        }
    }

    public static TraceKey file(String fileId) {
        return new TraceKey(Kind.FILE, fileId);
    }

    public static TraceKey comparison(String comparisonId) {
        return new TraceKey(Kind.COMPARISON, comparisonId);
    }
}

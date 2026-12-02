package com.arthenica.differentic.diff;

import java.util.List;
import java.util.Objects;

/**
 * A run of text in a unified block. {@code EQUAL}, {@code REMOVED}, and {@code ADDED} carry
 * {@link #text()}. {@code SUPPRESSED} marks a difference hidden by the Ignore settings and carries
 * both sides' text and the categories that hid it; either side may be empty.
 */
public record Segment(Type type, String text, String originalText, String revisedText, List<IgnoreCategory> ignored) {

    public enum Type {
        EQUAL,
        REMOVED,
        ADDED,
        SUPPRESSED
    }

    public Segment {
        Objects.requireNonNull(type, "type");
        ignored = ignored == null ? List.of() : List.copyOf(ignored);
        if (type == Type.SUPPRESSED) {
            Objects.requireNonNull(originalText, "originalText");
            Objects.requireNonNull(revisedText, "revisedText");
        } else {
            Objects.requireNonNull(text, "text");
        }
    }

    public static Segment equal(String text) {
        return new Segment(Type.EQUAL, text, null, null, List.of());
    }

    public static Segment removed(String text) {
        return new Segment(Type.REMOVED, text, null, null, List.of());
    }

    public static Segment added(String text) {
        return new Segment(Type.ADDED, text, null, null, List.of());
    }

    public static Segment suppressed(String originalText, String revisedText, List<IgnoreCategory> ignored) {
        return new Segment(Type.SUPPRESSED, null, originalText, revisedText, ignored);
    }

    /** This segment's contribution to the original text. */
    public String originalSide() {
        return switch (type) {
            case EQUAL, REMOVED -> text;
            case ADDED -> "";
            case SUPPRESSED -> originalText;
        };
    }

    /** This segment's contribution to the revised text. */
    public String revisedSide() {
        return switch (type) {
            case EQUAL, ADDED -> text;
            case REMOVED -> "";
            case SUPPRESSED -> revisedText;
        };
    }
}

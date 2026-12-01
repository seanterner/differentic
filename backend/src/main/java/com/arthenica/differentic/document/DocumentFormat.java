package com.arthenica.differentic.document;

import java.util.Locale;
import java.util.Optional;

/** Supported upload formats. The format is chosen by file name extension, ignoring case. */
public enum DocumentFormat {
    MARKDOWN,
    TEXT;

    public static Optional<DocumentFormat> fromFileName(String fileName) {
        if (fileName == null) {
            return Optional.empty();
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return Optional.empty();
        }
        return switch (fileName.substring(dot + 1).toLowerCase(Locale.ROOT)) {
            case "md", "markdown" -> Optional.of(MARKDOWN);
            case "txt" -> Optional.of(TEXT);
            default -> Optional.empty();
        };
    }
}

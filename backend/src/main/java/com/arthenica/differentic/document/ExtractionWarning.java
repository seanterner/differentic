package com.arthenica.differentic.document;

import java.util.Objects;

/**
 * An extraction warning. Carries no document text, so it is safe for API responses and trace events.
 *
 * @param sectionId the affected section, or {@code null} for document-level warnings
 */
public record ExtractionWarning(Code code, String sectionId) {

    public enum Code {
        /** The document has no heading and was extracted as one section without a heading. */
        NO_HEADINGS,
        /** A heading has no paragraphs before the next heading or the end of the document. */
        EMPTY_SECTION,
        /** A heading marker has no heading text. */
        EMPTY_HEADING
    }

    public ExtractionWarning {
        Objects.requireNonNull(code, "code");
    }

    static ExtractionWarning document(Code code) {
        return new ExtractionWarning(code, null);
    }

    static ExtractionWarning section(Code code, String sectionId) {
        return new ExtractionWarning(code, Objects.requireNonNull(sectionId, "sectionId"));
    }
}

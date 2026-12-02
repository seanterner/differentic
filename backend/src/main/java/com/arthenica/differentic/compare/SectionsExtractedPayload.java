package com.arthenica.differentic.compare;

import com.arthenica.differentic.document.ExtractionWarning;
import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.trace.TracePayload;
import java.util.List;

/** Payload of {@code sections_extracted}: section and paragraph counts and warnings, without document text. */
public record SectionsExtractedPayload(
        int originalSectionCount,
        int revisedSectionCount,
        int originalParagraphCount,
        int revisedParagraphCount,
        List<Warning> originalWarnings,
        List<Warning> revisedWarnings,
        int warningCount)
        implements TracePayload {

    /** An extraction warning; {@code sectionId} is {@code null} (omitted) for document warnings. */
    public record Warning(ExtractionWarning.Code code, String sectionId) {}

    public SectionsExtractedPayload {
        originalWarnings = List.copyOf(originalWarnings);
        revisedWarnings = List.copyOf(revisedWarnings);
    }

    static SectionsExtractedPayload of(ParsedDocument original, ParsedDocument revised) {
        List<Warning> a = warnings(original);
        List<Warning> b = warnings(revised);
        return new SectionsExtractedPayload(
                original.sections().size(),
                revised.sections().size(),
                original.paragraphCount(),
                revised.paragraphCount(),
                a,
                b,
                a.size() + b.size());
    }

    private static List<Warning> warnings(ParsedDocument document) {
        return document.warnings().stream()
                .map(w -> new Warning(w.code(), w.sectionId()))
                .toList();
    }
}

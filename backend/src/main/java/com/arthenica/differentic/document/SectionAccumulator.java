package com.arthenica.differentic.document;

import java.util.ArrayList;
import java.util.List;

/**
 * Builds the flat section list shared by both extractors. Every heading starts a new section;
 * content before the first heading forms a section without a heading only if it has paragraphs.
 */
final class SectionAccumulator {

    private final List<DocumentSection> sections = new ArrayList<>();
    private final List<ExtractionWarning> warnings = new ArrayList<>();

    private boolean sawHeading;
    private boolean headed;
    private int level;
    private String headingText;
    private String headingSource;
    private final List<String> paragraphs = new ArrayList<>();

    void startHeading(int headingLevel, String text, String source) {
        closeCurrent();
        sawHeading = true;
        headed = true;
        level = headingLevel;
        headingText = text == null ? "" : text;
        headingSource = source;
    }

    void addParagraph(String text) {
        String trimmed = trimBlankLines(text);
        if (!trimmed.isEmpty()) {
            paragraphs.add(trimmed);
        }
    }

    ParsedDocument finish(DocumentFormat format) throws DocumentRejectedException {
        closeCurrent();
        if (sections.isEmpty()) {
            throw new DocumentRejectedException(DocumentRejectedException.Reason.EMPTY, "Document has no content");
        }
        if (!sawHeading) {
            warnings.add(ExtractionWarning.document(ExtractionWarning.Code.NO_HEADINGS));
        }
        return new ParsedDocument(format, sections, warnings);
    }

    private void closeCurrent() {
        if (!headed && paragraphs.isEmpty()) {
            return;
        }
        String id = "s" + (sections.size() + 1);
        List<DocumentParagraph> built = new ArrayList<>(paragraphs.size());
        for (int i = 0; i < paragraphs.size(); i++) {
            built.add(new DocumentParagraph(id + ".p" + (i + 1), paragraphs.get(i)));
        }
        String heading = null;
        if (headed) {
            String collapsed = headingText.strip();
            if (collapsed.isEmpty()) {
                warnings.add(ExtractionWarning.section(ExtractionWarning.Code.EMPTY_HEADING, id));
            } else {
                heading = collapsed;
            }
            if (built.isEmpty()) {
                warnings.add(ExtractionWarning.section(ExtractionWarning.Code.EMPTY_SECTION, id));
            }
        }
        sections.add(new DocumentSection(id, headed ? level : 0, heading, headingSource, built));
        headed = false;
        level = 0;
        headingText = null;
        headingSource = null;
        paragraphs.clear();
    }

    /** Drops leading and trailing lines that contain only whitespace; keeps inner lines unchanged. */
    static String trimBlankLines(String text) {
        String[] lines = text.split("\n", -1);
        int first = 0;
        int last = lines.length - 1;
        while (first <= last && lines[first].isBlank()) {
            first++;
        }
        while (last >= first && lines[last].isBlank()) {
            last--;
        }
        return first > last ? "" : String.join("\n", List.of(lines).subList(first, last + 1));
    }
}

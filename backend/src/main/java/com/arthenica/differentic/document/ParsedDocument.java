package com.arthenica.differentic.document;

import java.util.List;
import java.util.Objects;

/**
 * An extracted document: a flat list of sections in document order and the warnings raised while
 * extracting them. Paragraph text keeps the original source lines so later phases can tokenise and
 * render from it.
 */
public record ParsedDocument(DocumentFormat format, List<DocumentSection> sections, List<ExtractionWarning> warnings) {

    static final long DOCUMENT_OVERHEAD_BYTES = 256;
    static final long NODE_OVERHEAD_BYTES = 64;

    public ParsedDocument {
        Objects.requireNonNull(format, "format");
        sections = List.copyOf(sections);
        warnings = List.copyOf(warnings);
    }

    public int paragraphCount() {
        return sections.stream().mapToInt(section -> section.paragraphs().size()).sum();
    }

    /**
     * Estimated retained size used as the cache weight: 2 bytes per retained character, 64 bytes per
     * section and per paragraph, and 256 bytes per document.
     */
    public long estimatedBytes() {
        long bytes = DOCUMENT_OVERHEAD_BYTES;
        for (DocumentSection section : sections) {
            bytes += NODE_OVERHEAD_BYTES + 2L * (length(section.heading()) + length(section.headingSource()));
            for (DocumentParagraph paragraph : section.paragraphs()) {
                bytes += NODE_OVERHEAD_BYTES + 2L * paragraph.text().length();
            }
        }
        return bytes;
    }

    private static int length(String value) {
        return value == null ? 0 : value.length();
    }
}

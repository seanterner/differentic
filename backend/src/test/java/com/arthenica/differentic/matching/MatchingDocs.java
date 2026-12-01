package com.arthenica.differentic.matching;

import com.arthenica.differentic.document.DocumentFormat;
import com.arthenica.differentic.document.DocumentParagraph;
import com.arthenica.differentic.document.DocumentSection;
import com.arthenica.differentic.document.ParsedDocument;
import java.util.ArrayList;
import java.util.List;

/** Builds parsed documents for matching tests from heading and body pairs. */
final class MatchingDocs {

    record Sec(String heading, String body) {}

    private MatchingDocs() {}

    static Sec sec(String heading, String body) {
        return new Sec(heading, body);
    }

    /** Sections are {@code s1, s2, ...}; a body is split into paragraphs on blank lines. */
    static ParsedDocument doc(Sec... sections) {
        List<DocumentSection> parsed = new ArrayList<>();
        for (int i = 0; i < sections.length; i++) {
            String id = "s" + (i + 1);
            List<DocumentParagraph> paragraphs = new ArrayList<>();
            if (!sections[i].body().isEmpty()) {
                String[] parts = sections[i].body().split("\n\n");
                for (int p = 0; p < parts.length; p++) {
                    paragraphs.add(new DocumentParagraph(id + ".p" + (p + 1), parts[p]));
                }
            }
            String heading = sections[i].heading();
            parsed.add(new DocumentSection(
                    id, heading == null ? 0 : 1, heading, heading == null ? null : "# " + heading, paragraphs));
        }
        return new ParsedDocument(DocumentFormat.MARKDOWN, parsed, List.of());
    }
}

package com.arthenica.differentic.document;

import java.util.ArrayList;
import java.util.List;

/**
 * Plain-text extraction: a line whose first character is {@code #} is a heading whose level is the
 * number of leading {@code #} characters. Paragraphs are maximal runs of non-blank lines.
 */
final class PlainTextExtractor {

    private PlainTextExtractor() {}

    static ParsedDocument extract(String text) throws DocumentRejectedException {
        SectionAccumulator sections = new SectionAccumulator();
        List<String> run = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            if (!line.isEmpty() && line.charAt(0) == '#') {
                flush(run, sections);
                int level = 0;
                while (level < line.length() && line.charAt(level) == '#') {
                    level++;
                }
                sections.startHeading(level, line.substring(level), line);
            } else if (line.isBlank()) {
                flush(run, sections);
            } else {
                run.add(line);
            }
        }
        flush(run, sections);
        return sections.finish(DocumentFormat.TEXT);
    }

    private static void flush(List<String> run, SectionAccumulator sections) {
        if (!run.isEmpty()) {
            sections.addParagraph(String.join("\n", run));
            run.clear();
        }
    }
}

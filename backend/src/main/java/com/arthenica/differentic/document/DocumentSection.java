package com.arthenica.differentic.document;

import java.util.List;
import java.util.Objects;

/**
 * One section: an optional heading and the paragraphs up to the next heading.
 *
 * @param id section ID ({@code s1}, {@code s2}, ...), unique within the document
 * @param level heading level (number of {@code #} or the setext level); 0 when the section has no
 *     heading line
 * @param heading heading text without markers or inline markup; {@code null} when the section has
 *     no heading line or the heading line has no text
 * @param headingSource the original heading line(s); {@code null} when the section has no heading line
 * @param paragraphs paragraphs in document order
 */
public record DocumentSection(
        String id, int level, String heading, String headingSource, List<DocumentParagraph> paragraphs) {

    public DocumentSection {
        Objects.requireNonNull(id, "id");
        paragraphs = List.copyOf(paragraphs);
    }

    public boolean hasHeading() {
        return heading != null;
    }
}

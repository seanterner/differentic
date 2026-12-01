package com.arthenica.differentic.document;

import java.util.Objects;

/**
 * One paragraph: the original source lines joined with {@code \n}, without leading or trailing
 * blank lines.
 *
 * @param id paragraph ID ({@code <section id>.p1}, ...), unique within the document
 */
public record DocumentParagraph(String id, String text) {

    public DocumentParagraph {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(text, "text");
    }
}

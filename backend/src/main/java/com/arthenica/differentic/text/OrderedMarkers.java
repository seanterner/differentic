package com.arthenica.differentic.text;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The agreed ordered-marker grammar, shared by section matching and the word diff so both recognise
 * the same heading numbers and list markers. Letters and Roman numerals match case-insensitively.
 *
 * <ul>
 *   <li>Heading: a decimal outline ({@code 1.2}, {@code 1.2.3}), a decimal from 1–999 with an
 *       optional dot or a {@code )}, a single letter as {@code a.}, {@code a)} or {@code (a)}, or a
 *       Roman numeral with {@code .} or {@code )}. Whitespace and more text must follow.
 *   <li>List: a decimal from 1–999 or a single letter with {@code .} or {@code )}, a parenthesized
 *       single letter or decimal from 1–999, or a Roman numeral with {@code .} or {@code )}.
 *       Whitespace must follow.
 * </ul>
 *
 * Callers locate the marker position: a trimmed heading start, or a line start after indentation and
 * quote prefixes. Multi-letter parenthesized text such as {@code (iv)} or {@code (API)}, four-digit
 * numbers, and bullets are not ordered markers.
 */
public final class OrderedMarkers {

    /** One to three ASCII digits with a value from 1 to 999. */
    private static final String DECIMAL = "(?!0{1,3}(?![0-9]))[0-9]{1,3}(?![0-9])";

    private static final String LETTER = "[a-z]";

    /** A well-formed, non-empty Roman numeral. */
    private static final String ROMAN =
            "(?=[ivxlcdm])m{0,3}(?:cm|cd|d?c{0,3})(?:xc|xl|l?x{0,3})(?:ix|iv|v?i{0,3})";

    private static final String OUTLINE = "[0-9]{1,3}(?:\\.[0-9]{1,3})+\\.?(?![0-9])";

    private static final String SPACE = "[ \\t\\u00A0]";

    private static final Pattern HEADING = Pattern.compile(
            "(?:" + OUTLINE
                    + "|" + DECIMAL + "[.)]?"
                    + "|\\(" + LETTER + "\\)"
                    + "|" + LETTER + "[.)]"
                    + "|" + ROMAN + "[.)]"
                    + ")(?=" + SPACE + "+[^\\s\\u00A0])",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern LIST = Pattern.compile(
            "(?:" + DECIMAL + "[.)]"
                    + "|" + LETTER + "[.)]"
                    + "|\\((?:" + LETTER + "|" + DECIMAL + ")\\)"
                    + "|" + ROMAN + "[.)]"
                    + ")(?=" + SPACE + ")",
            Pattern.CASE_INSENSITIVE);

    private OrderedMarkers() {}

    /**
     * Returns the end of a leading heading number starting at {@code from}, excluding the following
     * whitespace, or {@code -1} when there is none.
     */
    public static int headingNumberEnd(CharSequence text, int from) {
        return end(HEADING, text, from);
    }

    /**
     * Returns the end of an ordered list marker starting at {@code from}, excluding the following
     * whitespace, or {@code -1} when there is none.
     */
    public static int listMarkerEnd(CharSequence text, int from) {
        return end(LIST, text, from);
    }

    /** Whitespace that may separate a marker from its text: space, tab, or no-break space. */
    public static boolean isMarkerSpace(int c) {
        return c == ' ' || c == '\t' || c == ' ';
    }

    private static int end(Pattern pattern, CharSequence text, int from) {
        if (from >= text.length()) {
            return -1;
        }
        Matcher matcher = pattern.matcher(text).region(from, text.length());
        return matcher.lookingAt() ? matcher.end() : -1;
    }
}

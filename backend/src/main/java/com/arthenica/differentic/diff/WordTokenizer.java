package com.arthenica.differentic.diff;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits headings and paragraphs into display tokens: words, whitespace runs, single punctuation
 * and symbol characters, and recognised numbering markers.
 */
final class WordTokenizer {

    /** One leading section number in a heading, followed by whitespace and more text. */
    private static final Pattern HEADING_NUMBER = Pattern.compile(
            "(?:\\d{1,3}(?:\\.\\d{1,3})*\\.?|\\d{1,3}\\)|\\(?[A-Za-z]\\)|[A-Za-z]\\.|(?i:[ivxlcdm]{1,6})[.)])(?=[ \\t\\u00A0]+\\S)");

    /** One ordered list marker at the start of a line, followed by horizontal whitespace. */
    private static final Pattern LIST_NUMBER = Pattern.compile(
            "(?:\\d{1,3}[.)]|[A-Za-z][.)]|\\([A-Za-z0-9]{1,3}\\)|(?i:[ivxlcdm]{1,6})[.)])(?=[ \\t\\u00A0])");

    private WordTokenizer() {}

    static List<DiffToken> heading(String text) {
        List<DiffToken> out = new ArrayList<>();
        int start = horizontalWhitespace(text, 0, out);
        start = numbering(text, start, HEADING_NUMBER, out);
        scan(text, start, false, out);
        return out;
    }

    static List<DiffToken> paragraph(String text) {
        List<DiffToken> out = new ArrayList<>();
        scan(text, lineStart(text, 0, out), true, out);
        return out;
    }

    private static void scan(String text, int from, boolean paragraph, List<DiffToken> out) {
        int i = from;
        int n = text.length();
        while (i < n) {
            int cp = text.codePointAt(i);
            if (isWhitespace(cp)) {
                int end = i;
                boolean newline = false;
                while (end < n && isWhitespace(text.codePointAt(end))) {
                    newline |= text.charAt(end) == '\n';
                    end += Character.charCount(text.codePointAt(end));
                }
                out.add(DiffToken.of(DiffToken.Type.WHITESPACE, text.substring(i, end)));
                i = paragraph && newline ? lineStart(text, end, out) : end;
            } else if (isWordChar(cp)) {
                int end = wordEnd(text, i);
                out.add(DiffToken.of(DiffToken.Type.WORD, text.substring(i, end)));
                i = end;
            } else {
                int end = i + Character.charCount(cp);
                DiffToken.Type type = isPunctuation(cp) ? DiffToken.Type.PUNCTUATION : DiffToken.Type.SYMBOL;
                out.add(DiffToken.of(type, text.substring(i, end)));
                i = end;
            }
        }
    }

    /** Consumes quote markers at a line start, then one ordered list marker and its whitespace. */
    private static int lineStart(String text, int from, List<DiffToken> out) {
        int i = horizontalWhitespace(text, from, out);
        while (i < text.length() && text.charAt(i) == '>') {
            out.add(DiffToken.of(DiffToken.Type.SYMBOL, ">"));
            i = horizontalWhitespace(text, i + 1, out);
        }
        return numbering(text, i, LIST_NUMBER, out);
    }

    private static int numbering(String text, int from, Pattern pattern, List<DiffToken> out) {
        Matcher matcher = pattern.matcher(text).region(from, text.length());
        if (!matcher.lookingAt()) {
            return from;
        }
        out.add(DiffToken.of(DiffToken.Type.NUMBERING, matcher.group()));
        int end = matcher.end();
        int i = end;
        while (i < text.length() && isHorizontalWhitespace(text.charAt(i))) {
            i++;
        }
        out.add(new DiffToken(DiffToken.Type.WHITESPACE, text.substring(end, i), true));
        return i;
    }

    private static int horizontalWhitespace(String text, int from, List<DiffToken> out) {
        int i = from;
        while (i < text.length() && isHorizontalWhitespace(text.charAt(i))) {
            i++;
        }
        if (i > from) {
            out.add(DiffToken.of(DiffToken.Type.WHITESPACE, text.substring(from, i)));
        }
        return i;
    }

    /** A word: letters, marks, and digits, joined by digit separators, apostrophes, and a final {@code %}. */
    private static int wordEnd(String text, int from) {
        int n = text.length();
        int i = from;
        int previous = -1;
        while (i < n) {
            int cp = text.codePointAt(i);
            int width = Character.charCount(cp);
            if (isWordChar(cp)) {
                previous = cp;
                i += width;
                continue;
            }
            int next = i + width < n ? text.codePointAt(i + width) : -1;
            if ((cp == '.' || cp == ',') && isDigit(previous) && isDigit(next)) {
                previous = cp;
                i += width;
            } else if ((cp == '\'' || cp == '’') && Character.isLetter(previous) && next >= 0 && Character.isLetter(next)) {
                previous = cp;
                i += width;
            } else if (cp == '%' && isDigit(previous)) {
                return i + width;
            } else {
                return i;
            }
        }
        return i;
    }

    static boolean isWordChar(int cp) {
        return switch (Character.getType(cp)) {
            case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                    Character.MODIFIER_LETTER, Character.OTHER_LETTER, Character.NON_SPACING_MARK,
                    Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK, Character.DECIMAL_DIGIT_NUMBER,
                    Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true;
            default -> false;
        };
    }

    static boolean isPunctuation(int cp) {
        return switch (Character.getType(cp)) {
            case Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
                    Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION -> true;
            default -> false;
        };
    }

    static boolean isWhitespace(int cp) {
        return Character.isWhitespace(cp) || Character.isSpaceChar(cp);
    }

    private static boolean isHorizontalWhitespace(char c) {
        return c == ' ' || c == '\t' || c == ' ';
    }

    private static boolean isDigit(int cp) {
        return cp >= 0 && Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER;
    }
}

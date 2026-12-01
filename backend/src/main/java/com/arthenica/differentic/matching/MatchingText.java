package com.arthenica.differentic.matching;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Matching-specific normalisation of headings and body text. It is independent of the diff Ignore
 * settings: case is always folded, while meaningful punctuation and numbers ({@code c++}, {@code 5%},
 * {@code 4.2}) are always kept. One tokeniser serves word Jaccard, TF-IDF, and word trigrams.
 */
public final class MatchingText {

    /** Leading quote markers, then one list marker and an optional task box, at the start of a line. */
    private static final Pattern LIST_MARKER = Pattern.compile(
            "^\\s*(?:>\\s*)*(?:(?:[-*+\\u2022]|\\d{1,3}[.)]|[a-z][.)]|\\([a-z0-9]{1,3}\\)|[ivxlcdm]{1,6}[.)])\\s+(?:\\[[ x]]\\s+)?)?");

    /** One recognised leading section number, stripped only when more text follows it. */
    private static final Pattern HEADING_NUMBER = Pattern.compile(
            "^(?:\\d{1,3}(?:\\.\\d{1,3})*\\.?|\\d{1,3}\\)|\\(?[a-z]\\)|[a-z]\\.|[ivxlcdm]{1,6}[.)])\\s+(?=\\S)");

    private MatchingText() {}

    /**
     * Returns the normalised heading, or {@code null} when the heading is absent or has no tokens.
     * Case, whitespace runs, cosmetic punctuation, and one recognised leading section number do not
     * affect the result.
     */
    public static String normalizeHeading(String heading) {
        if (heading == null) {
            return null;
        }
        String prepared = HEADING_NUMBER.matcher(prepare(heading).strip()).replaceFirst("");
        List<String> tokens = new ArrayList<>();
        scan(prepared, tokens);
        return tokens.isEmpty() ? null : String.join(" ", tokens);
    }

    /** Tokenises body text line by line, skipping one recognised list marker at the start of each line. */
    public static List<String> bodyTokens(String text) {
        List<String> tokens = new ArrayList<>();
        for (String line : prepare(text).split("\n", -1)) {
            scan(LIST_MARKER.matcher(line).replaceFirst(""), tokens);
        }
        return Collections.unmodifiableList(tokens);
    }

    static String prepare(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replace('’', '\'');
    }

    /** Appends the tokens of one prepared line. */
    static void scan(String line, List<String> out) {
        int n = line.length();
        int i = 0;
        while (i < n) {
            int start = i;
            int c = line.codePointAt(i);
            boolean prefixed = isPrefix(c) && i + 1 < n && Character.isDigit(line.codePointAt(i + 1));
            if (!prefixed && !isWord(c)) {
                i += Character.charCount(c);
                continue;
            }
            i += Character.charCount(c);
            while (i < n) {
                int cp = line.codePointAt(i);
                if (isWord(cp)) {
                    i += Character.charCount(cp);
                    continue;
                }
                int prev = line.codePointBefore(i);
                int next = i + 1 < n ? line.codePointAt(i + 1) : -1;
                boolean joins = ((cp == '.' || cp == '_') && isWord(next))
                        || (cp == ',' && Character.isDigit(prev) && Character.isDigit(next))
                        || (cp == '\'' && Character.isLetter(prev) && Character.isLetter(next));
                if (!joins) {
                    break;
                }
                i++;
            }
            i = suffixEnd(line, i);
            out.add(line.substring(start, i));
        }
    }

    /** Extends a token over a meaningful suffix: {@code ++}, {@code #} after a letter, {@code %} after a digit. */
    private static int suffixEnd(String line, int i) {
        int n = line.length();
        if (i >= n) {
            return i;
        }
        char c = line.charAt(i);
        int prev = line.codePointBefore(i);
        if (c == '+') {
            int j = i;
            while (j < n && line.charAt(j) == '+') {
                j++;
            }
            return j < n && isWord(line.codePointAt(j)) ? i : j;
        }
        if (c == '#' && Character.isLetter(prev) && !(i + 1 < n && isWord(line.codePointAt(i + 1)))) {
            return i + 1;
        }
        if (c == '%' && Character.isDigit(prev)) {
            return i + 1;
        }
        return i;
    }

    private static boolean isPrefix(int c) {
        return c == '$' || c == '€' || c == '£' || c == '¥' || c == '#';
    }

    private static boolean isWord(int c) {
        if (c < 0) {
            return false;
        }
        if (Character.isLetterOrDigit(c)) {
            return true;
        }
        int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }
}

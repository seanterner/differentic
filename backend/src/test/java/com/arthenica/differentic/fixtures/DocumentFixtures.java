package com.arthenica.differentic.fixtures;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * The agreed upload fixtures and the outcome each must produce. File fixtures live under
 * {@code fixtures/documents}; byte-level cases (encodings, sizes, line endings) are generated here so
 * that checkout settings cannot alter them.
 */
public final class DocumentFixtures {

    /** Default {@code differentic.upload.max-file-size}: 5MB. */
    public static final int LIMIT = 5 * 1024 * 1024;

    public enum Outcome {
        ACCEPTED,
        UNSUPPORTED_FORMAT,
        FILE_TOO_LARGE,
        EMPTY_DOCUMENT,
        MALFORMED_DOCUMENT
    }

    public record Fixture(String fileName, byte[] bytes, Outcome outcome) {
        @Override
        public String toString() {
            return fileName + " -> " + outcome;
        }
    }

    private DocumentFixtures() {}

    public static List<Fixture> all() {
        return List.of(
                // Supported inputs.
                new Fixture("markdown-sections.md", resource("markdown-sections.md"), Outcome.ACCEPTED),
                new Fixture("markdown-heading-free.md", resource("markdown-heading-free.md"), Outcome.ACCEPTED),
                new Fixture("UPPER-CASE.MARKDOWN", resource("markdown-heading-free.md"), Outcome.ACCEPTED),
                new Fixture("text-sections.txt", resource("text-sections.txt"), Outcome.ACCEPTED),
                new Fixture("text-heading-free.txt", resource("text-heading-free.txt"), Outcome.ACCEPTED),
                new Fixture("bom-crlf.txt", bomCrlfText(), Outcome.ACCEPTED),
                new Fixture("exact-limit.txt", filled(LIMIT), Outcome.ACCEPTED),
                // Unsupported formats.
                new Fixture("report.docx", bytes("PK\u0003\u0004word/document.xml"), Outcome.UNSUPPORTED_FORMAT),
                new Fixture("scan.pdf", bytes("%PDF-1.7\n"), Outcome.UNSUPPORTED_FORMAT),
                new Fixture("README", bytes("# Title\nBody\n"), Outcome.UNSUPPORTED_FORMAT),
                new Fixture("notes.", bytes("# Title\nBody\n"), Outcome.UNSUPPORTED_FORMAT),
                // Oversized inputs: size is checked before format.
                new Fixture("over-limit.txt", filled(LIMIT + 1), Outcome.FILE_TOO_LARGE),
                new Fixture("over-limit.pdf", filled(LIMIT + 1), Outcome.FILE_TOO_LARGE),
                // Empty inputs.
                new Fixture("empty.txt", new byte[0], Outcome.EMPTY_DOCUMENT),
                new Fixture("whitespace-only.md", bytes(" \n\t\r\n  \n"), Outcome.EMPTY_DOCUMENT),
                new Fixture("bom-only.txt", new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, Outcome.EMPTY_DOCUMENT),
                // Malformed inputs.
                new Fixture("invalid-utf8.txt", concat(bytes("ok "), new byte[] {(byte) 0xC3, 0x28}), Outcome.MALFORMED_DOCUMENT),
                new Fixture("truncated-utf8.md", concat(bytes("# Title\n"), new byte[] {(byte) 0xE2, (byte) 0x82}), Outcome.MALFORMED_DOCUMENT),
                new Fixture("overlong-utf8.txt", new byte[] {'a', (byte) 0xC0, (byte) 0xAF}, Outcome.MALFORMED_DOCUMENT),
                new Fixture("nul-byte.txt", bytes("before\u0000after"), Outcome.MALFORMED_DOCUMENT));
    }

    public static byte[] resource(String name) {
        try (InputStream in = DocumentFixtures.class.getResourceAsStream("/fixtures/documents/" + name)) {
            if (in == null) {
                throw new IllegalArgumentException("Missing fixture " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** BOM, CRLF line endings, and one lone CR. */
    public static byte[] bomCrlfText() {
        return concat(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF}, bytes("# Title\r\nBody line\r\n\r\nNext\rline\r\n"));
    }

    public static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] filled(int size) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) 'a');
        return bytes;
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] joined = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, joined, first.length, second.length);
        return joined;
    }
}

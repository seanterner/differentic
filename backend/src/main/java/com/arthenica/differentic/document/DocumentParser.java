package com.arthenica.differentic.document;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Validates and extracts uploaded bytes. Text must be strict UTF-8 (one leading BOM is removed) with
 * no NUL character; line endings are normalised to LF before extraction.
 */
@Component
public class DocumentParser {

    public ParsedDocument parse(DocumentFormat format, byte[] bytes) throws DocumentRejectedException {
        Objects.requireNonNull(format, "format");
        String text = decode(bytes);
        return switch (format) {
            case MARKDOWN -> MarkdownExtractor.extract(text);
            case TEXT -> PlainTextExtractor.extract(text);
        };
    }

    static String decode(byte[] bytes) throws DocumentRejectedException {
        if (bytes.length == 0) {
            throw new DocumentRejectedException(DocumentRejectedException.Reason.EMPTY, "File has no bytes");
        }
        int offset = hasBom(bytes) ? 3 : 0;
        CharsetDecoder decoder = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        CharBuffer chars;
        try {
            chars = decoder.decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset));
        } catch (CharacterCodingException e) {
            throw new DocumentRejectedException(DocumentRejectedException.Reason.MALFORMED, "File is not valid UTF-8");
        }
        String text = chars.toString();
        if (text.indexOf('\0') >= 0) {
            throw new DocumentRejectedException(
                    DocumentRejectedException.Reason.MALFORMED, "File contains a NUL character");
        }
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        if (text.isBlank()) {
            throw new DocumentRejectedException(
                    DocumentRejectedException.Reason.EMPTY, "File contains no text other than whitespace");
        }
        return text;
    }

    private static boolean hasBom(byte[] bytes) {
        return bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF;
    }
}

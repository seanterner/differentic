package com.arthenica.differentic.upload;

import com.arthenica.differentic.document.DocumentFormat;
import com.arthenica.differentic.document.DocumentParser;
import com.arthenica.differentic.document.DocumentRejectedException;
import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.metrics.ReviewMetrics;
import com.arthenica.differentic.trace.TraceEventType;
import com.arthenica.differentic.trace.TraceKey;
import com.arthenica.differentic.trace.TraceRecorder;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import org.springframework.core.io.InputStreamSource;
import org.springframework.stereotype.Service;

/**
 * Validates, parses, caches, and registers one uploaded file. Checks run in the agreed order: size,
 * format, then content. A rejected upload creates no file ID, cache entry, or trace event.
 */
@Service
public class DocumentUploadService {

    private final DocumentParser parser;
    private final ParsedDocumentCache cache;
    private final TraceRecorder trace;
    private final FileIdGenerator fileIds;
    private final long maxFileBytes;
    private final ReviewMetrics metrics;

    public DocumentUploadService(
            DocumentParser parser,
            ParsedDocumentCache cache,
            TraceRecorder trace,
            FileIdGenerator fileIds,
            UploadProperties properties,
            ReviewMetrics metrics) {
        this.metrics = metrics;
        this.parser = parser;
        this.cache = cache;
        this.trace = trace;
        this.fileIds = fileIds;
        this.maxFileBytes = properties.maxFileSize().toBytes();
    }

    public UploadResult upload(String sessionId, String fileName, long size, InputStreamSource content) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(content, "content");
        if (size > maxFileBytes) {
            throw tooLarge();
        }
        DocumentFormat format = DocumentFormat.fromFileName(fileName)
                .orElseThrow(() -> new UploadRejectedException(
                        UploadErrorCode.UNSUPPORTED_FORMAT, "Supported file types are .md, .markdown, and .txt"));
        byte[] bytes = readAtMost(content, maxFileBytes);
        metrics.inputBytes(bytes.length);
        ParsedDocument document = metrics.time(ReviewMetrics.Stage.parse, null, () -> parse(format, bytes));
        metrics.sections(document.sections().size());

        String fileId = fileIds.next();
        String contentHash = sha256Hex(bytes);
        cache.put(new ParsedDocumentCache.Entry(fileId, sessionId, fileName, contentHash, document));
        trace.append(TraceEventType.FILE_REGISTERED, TraceKey.file(fileId), new FileRegisteredPayload(fileName, contentHash));
        return new UploadResult(fileId, fileName, document);
    }

    private ParsedDocument parse(DocumentFormat format, byte[] bytes) {
        try {
            return parser.parse(format, bytes);
        } catch (DocumentRejectedException e) {
            UploadErrorCode code = switch (e.reason()) {
                case EMPTY -> UploadErrorCode.EMPTY_DOCUMENT;
                case MALFORMED -> UploadErrorCode.MALFORMED_DOCUMENT;
            };
            throw new UploadRejectedException(code, e.getMessage());
        }
    }

    /** Reads the content, failing as too large if it exceeds the limit whatever size was declared. */
    private byte[] readAtMost(InputStreamSource content, long limit) {
        try (InputStream in = content.getInputStream()) {
            byte[] bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, limit + 1));
            if (bytes.length > limit) {
                throw tooLarge();
            }
            return bytes;
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the uploaded file", e);
        }
    }

    private UploadRejectedException tooLarge() {
        return new UploadRejectedException(
                UploadErrorCode.FILE_TOO_LARGE, "Files must be at most " + maxFileBytes + " bytes");
    }

    static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}

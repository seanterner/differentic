package com.arthenica.differentic.upload;

import org.springframework.http.HttpStatus;

/** Client-visible upload failure codes, returned as the {@code code} of an RFC 9457 problem. */
public enum UploadErrorCode {
    MISSING_FILE(HttpStatus.BAD_REQUEST, "Missing file"),
    MULTIPLE_FILES(HttpStatus.BAD_REQUEST, "Multiple files"),
    FILE_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "File too large"),
    NOT_MULTIPART(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Not a multipart request"),
    UNSUPPORTED_FORMAT(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported format"),
    EMPTY_DOCUMENT(HttpStatus.UNPROCESSABLE_CONTENT, "Empty document"),
    MALFORMED_DOCUMENT(HttpStatus.UNPROCESSABLE_CONTENT, "Malformed document");

    private final HttpStatus status;
    private final String title;

    UploadErrorCode(HttpStatus status, String title) {
        this.status = status;
        this.title = title;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }
}

package com.arthenica.differentic.api;

import org.springframework.http.HttpStatus;

/** Client-visible {@code /compare} failure codes, returned as the {@code code} of an RFC 9457 problem. */
public enum ComparisonErrorCode {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Invalid request"),
    UNSUPPORTED_ALGORITHM(HttpStatus.BAD_REQUEST, "Unsupported algorithm"),
    FILE_UNAVAILABLE(HttpStatus.NOT_FOUND, "File unavailable"),
    NOT_JSON(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Not a JSON request"),
    COMPARISON_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "Comparison failed");

    private final HttpStatus status;
    private final String title;

    ComparisonErrorCode(HttpStatus status, String title) {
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

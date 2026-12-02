package com.arthenica.differentic.api;

import java.util.Objects;

/** A {@code /compare} request failed validation. The message is client-visible. */
final class ComparisonRejectedException extends RuntimeException {

    private final ComparisonErrorCode code;

    ComparisonRejectedException(ComparisonErrorCode code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    ComparisonErrorCode code() {
        return code;
    }
}

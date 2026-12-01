package com.arthenica.differentic.upload;

import java.util.Objects;

/** An upload failed validation or parsing. The message is client-visible and never contains document content. */
public final class UploadRejectedException extends RuntimeException {

    private final UploadErrorCode code;

    public UploadRejectedException(UploadErrorCode code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public UploadErrorCode code() {
        return code;
    }
}

package com.arthenica.differentic.document;

/** The uploaded bytes cannot be extracted. The message never contains document content. */
public final class DocumentRejectedException extends Exception {

    public enum Reason {
        /** No bytes, or only a byte-order mark or whitespace. */
        EMPTY,
        /** Invalid UTF-8 or a NUL character. */
        MALFORMED
    }

    private final Reason reason;

    public DocumentRejectedException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}

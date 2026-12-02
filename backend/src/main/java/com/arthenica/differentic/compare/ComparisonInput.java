package com.arthenica.differentic.compare;

/** A comparison input, named by the request field that carries its file ID. */
public enum ComparisonInput {
    ORIGINAL("oldFileId"),
    REVISED("newFileId");

    private final String requestField;

    ComparisonInput(String requestField) {
        this.requestField = requestField;
    }

    /** The {@code /compare} request field that carries this input's file ID. */
    public String requestField() {
        return requestField;
    }
}

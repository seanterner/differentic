package com.arthenica.differentic.api;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Compare request. Fields bind strictly by JSON token type (see {@link StrictJson}): a recognised field
 * of the wrong type is {@code INVALID_REQUEST}; null and omitted settings keep their defaults.
 */
@Schema(description = "Compares two uploads of the requesting browser session. A recognised field of the"
        + " wrong JSON type is rejected with INVALID_REQUEST; unknown properties are ignored.")
public record CompareRequest(
        @Schema(
                        description = "fileId of the original document from /upload.",
                        requiredMode = Schema.RequiredMode.REQUIRED,
                        example = "q2Vt3n0yQk6m8a1bXc9dEw")
                @JsonDeserialize(using = StrictJson.Text.class)
                String oldFileId,
        @Schema(
                        description = "fileId of the revised document from /upload. It may equal oldFileId.",
                        requiredMode = Schema.RequiredMode.REQUIRED,
                        example = "Zk3m0Qa9vT2xLw8bNc1dYe")
                @JsonDeserialize(using = StrictJson.Text.class)
                String newFileId,
        @Schema(
                        description = "Word-diff algorithm. Omitted or null means MYERS. Case-sensitive.",
                        allowableValues = {"MYERS", "LCS"},
                        defaultValue = "MYERS")
                @JsonDeserialize(using = StrictJson.Text.class)
                String algorithm,
        @Schema(description = "Ignore settings. Omitted or null means every setting is off.")
                @JsonDeserialize(using = StrictJson.Ignore.class)
                IgnoreOptions ignore) {}

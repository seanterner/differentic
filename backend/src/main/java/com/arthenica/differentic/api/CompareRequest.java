package com.arthenica.differentic.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Compares two uploads of the requesting browser session.")
public record CompareRequest(
        @Schema(
                        description = "fileId of the original document from /upload.",
                        requiredMode = Schema.RequiredMode.REQUIRED,
                        example = "q2Vt3n0yQk6m8a1bXc9dEw")
                String oldFileId,
        @Schema(
                        description = "fileId of the revised document from /upload. It may equal oldFileId.",
                        requiredMode = Schema.RequiredMode.REQUIRED,
                        example = "Zk3m0Qa9vT2xLw8bNc1dYe")
                String newFileId,
        @Schema(
                        description = "Word-diff algorithm. Omitted or null means MYERS. Case-sensitive.",
                        allowableValues = {"MYERS", "LCS"},
                        defaultValue = "MYERS",
                        nullable = true)
                String algorithm,
        @Schema(description = "Ignore settings. Omitted or null means every setting is off.", nullable = true)
                IgnoreOptions ignore) {}

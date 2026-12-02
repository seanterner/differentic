package com.arthenica.differentic.api;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.web.multipart.MultipartFile;

/**
 * OpenAPI documentation models for {@code POST /upload}. Documentation only: the request is bound by
 * the controller and failures are rendered from {@link org.springframework.http.ProblemDetail} as a
 * flat object with {@code title}, {@code status}, {@code detail}, and {@code code}. Each problem model
 * lists only the {@link com.arthenica.differentic.upload.UploadErrorCode} values returned with its status.
 */
public final class UploadProblems {

    private UploadProblems() {}

    @Schema(name = "UploadForm", description = "multipart/form-data with exactly one file part named `file`.")
    public record UploadForm(
            @Schema(
                            description = "The document to upload: .md, .markdown, or .txt.",
                            type = "string",
                            format = "binary",
                            requiredMode = Schema.RequiredMode.REQUIRED)
                    MultipartFile file) {}

    @Schema(name = "UploadBadRequestProblem", description = "An RFC 9457 upload problem returned with status 400.")
    public record BadRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "Missing file") String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "400") int status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String detail,
            @Schema(
                            description = "Machine-readable error code.",
                            requiredMode = Schema.RequiredMode.REQUIRED,
                            allowableValues = {"MISSING_FILE", "MULTIPLE_FILES"})
                    String code) {}

    @Schema(name = "UploadTooLargeProblem", description = "An RFC 9457 upload problem returned with status 413.")
    public record TooLarge(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "File too large") String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "413") int status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String detail,
            @Schema(
                            description = "Machine-readable error code.",
                            requiredMode = Schema.RequiredMode.REQUIRED,
                            allowableValues = {"FILE_TOO_LARGE"})
                    String code) {}

    @Schema(name = "UploadUnsupportedMediaTypeProblem", description = "An RFC 9457 upload problem returned with status 415.")
    public record UnsupportedMediaType(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "Unsupported format") String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "415") int status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String detail,
            @Schema(
                            description = "Machine-readable error code.",
                            requiredMode = Schema.RequiredMode.REQUIRED,
                            allowableValues = {"NOT_MULTIPART", "UNSUPPORTED_FORMAT"})
                    String code) {}

    @Schema(name = "UploadUnprocessableProblem", description = "An RFC 9457 upload problem returned with status 422.")
    public record Unprocessable(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "Empty document") String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "422") int status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String detail,
            @Schema(
                            description = "Machine-readable error code.",
                            requiredMode = Schema.RequiredMode.REQUIRED,
                            allowableValues = {"EMPTY_DOCUMENT", "MALFORMED_DOCUMENT"})
                    String code) {}
}

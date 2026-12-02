package com.arthenica.differentic.api;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * OpenAPI description of the RFC 9457 problem bodies this API returns. Documentation only: responses
 * are rendered from {@link org.springframework.http.ProblemDetail}.
 */
@Schema(name = "ApiProblem", description = "An RFC 9457 problem (application/problem+json). detail never contains document content.")
public record ApiProblem(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "File unavailable") String title,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "404") int status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String detail,
        @Schema(
                        description = "Machine-readable error code.",
                        requiredMode = Schema.RequiredMode.REQUIRED,
                        allowableValues = {"INVALID_REQUEST", "UNSUPPORTED_ALGORITHM", "FILE_UNAVAILABLE", "NOT_JSON", "COMPARISON_FAILED"},
                        example = "FILE_UNAVAILABLE")
                String code,
        @ArraySchema(
                        arraySchema = @Schema(description = "FILE_UNAVAILABLE only: the request fields whose file IDs are"
                                + " unavailable, in request order."),
                        schema = @Schema(allowableValues = {"oldFileId", "newFileId"}))
                List<String> unavailable,
        @Schema(description = "COMPARISON_FAILED only: the comparison ID recorded in the trace.") String comparisonId) {}

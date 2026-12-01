package com.arthenica.differentic.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartRequest;

/** HTTP contract for Differentic. Endpoint signatures and OpenAPI annotations live here. */
@Tag(name = "Document comparison")
public interface DocumentComparisonApi {

    @Operation(
            summary = "Upload one document",
            description = "Validates and parses one Markdown (.md, .markdown) or plain-text (.txt) file of at most"
                    + " 5MB and keeps the parsed document for comparisons in the same browser session. Failures"
                    + " are RFC 9457 problems with a `code` of MISSING_FILE, MULTIPLE_FILES, FILE_TOO_LARGE,"
                    + " NOT_MULTIPART, UNSUPPORTED_FORMAT, EMPTY_DOCUMENT, or MALFORMED_DOCUMENT.")
    @ApiResponse(
            responseCode = "200",
            description = "The file was registered.",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = UploadResponse.class)))
    @ApiResponse(responseCode = "400", description = "MISSING_FILE or MULTIPLE_FILES.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "413", description = "FILE_TOO_LARGE.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "415", description = "NOT_MULTIPART or UNSUPPORTED_FORMAT.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "422", description = "EMPTY_DOCUMENT or MALFORMED_DOCUMENT.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping(path = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<UploadResponse> upload(
            @Parameter(description = "The document to upload.", required = true)
                    @RequestPart(name = "file", required = false)
                    MultipartFile file,
            @Parameter(hidden = true) MultipartRequest multipartRequest,
            @Parameter(hidden = true) HttpSession session);
}

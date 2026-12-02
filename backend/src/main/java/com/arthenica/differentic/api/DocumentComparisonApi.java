package com.arthenica.differentic.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
                    + " NOT_MULTIPART, UNSUPPORTED_FORMAT, EMPTY_DOCUMENT, or MALFORMED_DOCUMENT.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(
                            mediaType = MediaType.MULTIPART_FORM_DATA_VALUE,
                            schema = @Schema(implementation = UploadProblems.UploadForm.class))))
    @ApiResponse(
            responseCode = "200",
            description = "The file was registered.",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = UploadResponse.class)))
    @ApiResponse(responseCode = "400", description = "MISSING_FILE or MULTIPLE_FILES.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = UploadProblems.BadRequest.class)))
    @ApiResponse(responseCode = "413", description = "FILE_TOO_LARGE.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = UploadProblems.TooLarge.class)))
    @ApiResponse(responseCode = "415", description = "NOT_MULTIPART or UNSUPPORTED_FORMAT.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = UploadProblems.UnsupportedMediaType.class)))
    @ApiResponse(responseCode = "422", description = "EMPTY_DOCUMENT or MALFORMED_DOCUMENT.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = UploadProblems.Unprocessable.class)))
    @PostMapping(path = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<UploadResponse> upload(
            // Documented by the operation's request body. Bound optionally so the controller can report
            // MISSING_FILE and MULTIPLE_FILES itself.
            @Parameter(hidden = true) @RequestPart(name = "file", required = false)
                    MultipartFile file,
            @Parameter(hidden = true) MultipartRequest multipartRequest,
            @Parameter(hidden = true) HttpSession session);

    @Operation(
            summary = "Compare two uploads",
            description = "Compares two file IDs uploaded in the same browser session and returns one unified"
                    + " document. The request never creates a session. Failures are RFC 9457 problems with a"
                    + " `code`. On FILE_UNAVAILABLE, `unavailable` names the request fields to re-upload; unknown,"
                    + " expired, and other-session IDs are reported identically.")
    @ApiResponse(
            responseCode = "200",
            description = "The unified comparison.",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CompareResponse.class)))
    @ApiResponse(responseCode = "400", description = "INVALID_REQUEST or UNSUPPORTED_ALGORITHM.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ApiProblem.class)))
    @ApiResponse(responseCode = "404", description = "FILE_UNAVAILABLE, with `unavailable`.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ApiProblem.class)))
    @ApiResponse(responseCode = "415", description = "NOT_JSON.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ApiProblem.class)))
    @ApiResponse(responseCode = "500", description = "COMPARISON_FAILED, with `comparisonId`.", content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ApiProblem.class)))
    @PostMapping(path = "/compare", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CompareResponse> compare(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                            required = true,
                            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = CompareRequest.class)))
                    @RequestBody
                    CompareRequest request,
            @Parameter(hidden = true) HttpServletRequest httpRequest);
}

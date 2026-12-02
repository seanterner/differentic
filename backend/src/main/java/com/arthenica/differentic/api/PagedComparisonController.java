package com.arthenica.differentic.api;

import com.arthenica.differentic.compare.DocumentComparisonService;
import com.arthenica.differentic.metrics.ReviewMetrics;
import com.arthenica.differentic.trace.TraceVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

@RestController
@Tag(name = "Document comparison")
@EnableConfigurationProperties(PagingProperties.class)
class PagedComparisonController {
    private final DocumentComparisonService comparisons;
    private final ObjectMapper json;
    private final PagingProperties properties;
    private final TraceVersions versions;
    private final PagedResultStore store;

    PagedComparisonController(DocumentComparisonService comparisons, ObjectMapper json, PagingProperties properties,
            TraceVersions versions, ReviewMetrics metrics) {
        this.comparisons = comparisons;
        this.json = json;
        this.properties = properties;
        this.versions = versions;
        store = new PagedResultStore(properties.cache(), System::nanoTime, metrics);
    }

    @Operation(summary = "Create or reuse a completed paged comparison",
            description = "Requires two available uploads owned by the requesting session. The initial page contains"
                    + " the first visible change, or page one when there is no visible change.")
    @ApiResponse(responseCode = "200", description = "Whole-result summary, settings and initial page.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PagedComparison.class)))
    @ApiResponse(responseCode = "400", description = "INVALID_REQUEST or UNSUPPORTED_ALGORITHM.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ApiProblem.class)))
    @ApiResponse(responseCode = "404", description = "FILE_UNAVAILABLE, with unavailable input fields.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ApiProblem.class)))
    @ApiResponse(responseCode = "415", description = "NOT_JSON.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ApiProblem.class)))
    @ApiResponse(responseCode = "500", description = "COMPARISON_FAILED, with comparisonId.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = ApiProblem.class)))
    @ApiResponse(responseCode = "503", description = "RESULT_CAPACITY_EXCEEDED.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = PageProblem.class)))
    @PostMapping(path = "/comparisons", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    byte[] create(@RequestBody CompareRequest request, HttpServletRequest http, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        ValidatedComparison valid = ValidatedComparison.from(request, http);
        var inputs = comparisons.resolve(valid.sessionId(), valid.oldFileId(), valid.newFileId());
        return store.getOrCreate(new PagedResultStore.Key(valid, versions), () -> new PagePartitioner(json, properties)
                .build(comparisons.compare(inputs, valid.algorithm(), valid.ignore()))).initial();
    }

    @Operation(summary = "Read an owned comparison page",
            description = "Omit the cursor for page one. Use a previousCursor or nextCursor from this comparison to navigate.")
    @ApiResponse(responseCode = "200", description = "A retained result page.", content = @Content(mediaType = "application/json", schema = @Schema(implementation = PagedComparison.Page.class)))
    @ApiResponse(responseCode = "400", description = "INVALID_PAGE_CURSOR.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = PageProblem.class)))
    @ApiResponse(responseCode = "404", description = "RESULT_UNAVAILABLE for expired, unknown or other-session results.", content = @Content(mediaType = "application/problem+json", schema = @Schema(implementation = PageProblem.class)))
    @GetMapping(path = "/comparisons/{comparisonId}/pages", produces = MediaType.APPLICATION_JSON_VALUE)
    byte[] page(@PathVariable String comparisonId,
            @Parameter(description = "Opaque token bound to this retained comparison.") @RequestParam(required = false) String cursor,
            HttpServletRequest http, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        HttpSession session = http.getSession(false);
        return store.find(session == null ? null : session.getId(), comparisonId).page(cursor);
    }

    @Schema(description = "An RFC 9457 paging problem.")
    record PageProblem(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String title,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int status,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String detail,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"INVALID_PAGE_CURSOR", "RESULT_UNAVAILABLE", "RESULT_CAPACITY_EXCEEDED"}) String code) {}
}

package com.arthenica.differentic.api;

import com.arthenica.differentic.document.ExtractionWarning;
import com.arthenica.differentic.upload.UploadResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "A registered upload.")
public record UploadResponse(
        @Schema(description = "Opaque ID for comparisons in the uploading browser session.", example = "q2Vt3n0yQk6m8a1bXc9dEw")
                String fileId,
        @Schema(description = "The client-supplied file name as received.", example = "contract-v2.md") String fileName,
        @Schema(description = "Number of extracted sections.", example = "4") int sectionCount,
        @Schema(description = "Extraction warnings; empty when there are none.") List<Warning> warnings) {

    @Schema(description = "An extraction warning. Contains no document text.")
    public record Warning(
            @Schema(description = "Warning code.", allowableValues = {"NO_HEADINGS", "EMPTY_SECTION", "EMPTY_HEADING"})
                    String code,
            @Schema(description = "Affected section ID; omitted for document-level warnings.", example = "s3")
                    @JsonInclude(JsonInclude.Include.NON_NULL)
                    String sectionId) {}

    static UploadResponse from(UploadResult result) {
        List<Warning> warnings = result.document().warnings().stream()
                .map(UploadResponse::warning)
                .toList();
        return new UploadResponse(result.fileId(), result.fileName(), result.document().sections().size(), warnings);
    }

    private static Warning warning(ExtractionWarning warning) {
        return new Warning(warning.code().name(), warning.sectionId());
    }
}

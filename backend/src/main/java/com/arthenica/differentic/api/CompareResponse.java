package com.arthenica.differentic.api;

import com.arthenica.differentic.compare.ComparisonResult;
import com.arthenica.differentic.diff.ChangeType;
import com.arthenica.differentic.diff.IgnoreCategory;
import com.arthenica.differentic.diff.Segment;
import com.arthenica.differentic.diff.UnifiedBlock;
import com.arthenica.differentic.diff.UnifiedDiff;
import com.arthenica.differentic.diff.UnifiedSection;
import com.arthenica.differentic.diff.WordAlgorithm;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** The unified comparison returned by {@code POST /compare}. Absent optional fields are omitted. */
@Schema(description = "One continuous unified comparison in review order.")
public record CompareResponse(
        @Schema(description = "Opaque comparison ID; the trace comparison_id.", requiredMode = Schema.RequiredMode.REQUIRED)
                String comparisonId,
        @Schema(description = "The requested original fileId.", requiredMode = Schema.RequiredMode.REQUIRED)
                String oldFileId,
        @Schema(description = "The requested revised fileId.", requiredMode = Schema.RequiredMode.REQUIRED)
                String newFileId,
        @Schema(description = "The effective word-diff algorithm.", requiredMode = Schema.RequiredMode.REQUIRED)
                WordAlgorithm algorithm,
        @Schema(description = "The effective Ignore settings; all four are present.", requiredMode = Schema.RequiredMode.REQUIRED)
                IgnoreOptions ignore,
        @Schema(description = "Unified sections in review order.", requiredMode = Schema.RequiredMode.REQUIRED)
                List<Section> sections) {

    @Schema(name = "UnifiedSection", description = "One section of the unified result.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Section(
            @Schema(description = "Unified section ID.", example = "u1", requiredMode = Schema.RequiredMode.REQUIRED)
                    String id,
            @Schema(description = "Visible change. Suppressed differences alone leave a section UNCHANGED.", requiredMode = Schema.RequiredMode.REQUIRED)
                    ChangeType change,
            @Schema(description = "A matched section outside the longest in-order run of original sections.", requiredMode = Schema.RequiredMode.REQUIRED)
                    boolean moved,
            @Schema(description = "How the body was compared.", requiredMode = Schema.RequiredMode.REQUIRED)
                    UnifiedSection.DiffMode diffMode,
            @Schema(description = "Original section ID; omitted for an added section.", example = "s2") String originalSectionId,
            @Schema(description = "Zero-based original section index; omitted for an added section.") Integer originalIndex,
            @Schema(description = "Original heading level, 0 without a heading line; omitted for an added section.")
                    Integer originalLevel,
            @Schema(description = "Revised section ID; omitted for a removed section.", example = "s3") String revisedSectionId,
            @Schema(description = "Zero-based revised section index; omitted for a removed section.") Integer revisedIndex,
            @Schema(description = "Revised heading level, 0 without a heading line; omitted for a removed section.")
                    Integer revisedLevel,
            @Schema(description = "Heading block; omitted when neither side has heading text, unless both sides have"
                    + " headings at different levels. That level edit is a MODIFIED block with no segments.") Block heading,
            @Schema(description = "Body blocks in display order; may be empty.", requiredMode = Schema.RequiredMode.REQUIRED)
                    List<Block> blocks) {}

    @Schema(name = "UnifiedBlock", description = "A heading or paragraph block holding content from at most one paragraph per side.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Block(
            @Schema(description = "Block ID: <section>.h for a heading, <section>.b<n> for a body block.", example = "u1.b1", requiredMode = Schema.RequiredMode.REQUIRED)
                    String id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UnifiedBlock.Kind kind,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ChangeType change,
            @Schema(description = "Contributing original paragraph; omitted when none.", example = "s2.p1") String originalParagraphId,
            @Schema(description = "Contributing revised paragraph; omitted when none.", example = "s3.p1") String revisedParagraphId,
            @Schema(description = "Whole-block removal or addition after a budget limit; no inline word highlights.", requiredMode = Schema.RequiredMode.REQUIRED)
                    boolean coarsened,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<DiffSegment> segments) {}

    @Schema(
            name = "DiffSegment",
            description = "A run of text. EQUAL, REMOVED, and ADDED carry text. SUPPRESSED carries originalText,"
                    + " revisedText (either may be empty), and the ignored categories that hid the difference.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DiffSegment(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Segment.Type type,
            @Schema(description = "Present for EQUAL, REMOVED, and ADDED.") String text,
            @Schema(description = "Present for SUPPRESSED.") String originalText,
            @Schema(description = "Present for SUPPRESSED.") String revisedText,
            @Schema(description = "Present and non-empty for SUPPRESSED.") List<IgnoreCategory> ignored) {}

    static CompareResponse from(ComparisonResult result) {
        UnifiedDiff diff = result.diff();
        return new CompareResponse(
                result.comparisonId(),
                result.oldFileId(),
                result.newFileId(),
                diff.algorithm(),
                IgnoreOptions.from(diff.ignore()),
                diff.sections().stream().map(CompareResponse::section).toList());
    }

    private static Section section(UnifiedSection s) {
        return new Section(
                s.id(),
                s.change(),
                s.moved(),
                s.diffMode(),
                s.originalSectionId(),
                s.originalIndex(),
                s.originalLevel(),
                s.revisedSectionId(),
                s.revisedIndex(),
                s.revisedLevel(),
                s.heading() == null ? null : block(s.heading()),
                s.blocks().stream().map(CompareResponse::block).toList());
    }

    private static Block block(UnifiedBlock b) {
        return new Block(
                b.id(),
                b.kind(),
                b.change(),
                b.originalParagraphId(),
                b.revisedParagraphId(),
                b.coarsened(),
                b.segments().stream().map(CompareResponse::segment).toList());
    }

    private static DiffSegment segment(Segment s) {
        return s.type() == Segment.Type.SUPPRESSED
                ? new DiffSegment(s.type(), null, s.originalText(), s.revisedText(), s.ignored())
                : new DiffSegment(s.type(), s.text(), null, null, null);
    }
}

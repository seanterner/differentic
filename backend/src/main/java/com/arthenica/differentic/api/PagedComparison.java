package com.arthenica.differentic.api;

import com.arthenica.differentic.diff.ChangeType;
import com.arthenica.differentic.diff.IgnoreCategory;
import com.arthenica.differentic.diff.Segment;
import com.arthenica.differentic.diff.UnifiedBlock;
import com.arthenica.differentic.diff.UnifiedSection;
import com.arthenica.differentic.diff.WordAlgorithm;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** The initial response and the independently retrievable page representation. */
@Schema(requiredProperties = {"comparisonId", "oldFileId", "newFileId", "algorithm", "ignore", "summary", "firstChange", "page"})
public record PagedComparison(
        String comparisonId, String oldFileId, String newFileId, WordAlgorithm algorithm, IgnoreOptions ignore,
        Summary summary,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "First visible change in unified order, or null.")
        Anchor firstChange,
        Page page) {

    @Schema(name = "ReviewSummary", requiredProperties = {"modified", "added", "removed", "moved", "ignored", "coarsened"},
            description = "Whole-result section counts, suppressed segments and coarsened blocks.")
    public record Summary(int modified, int added, int removed, int moved, int ignored, int coarsened) {}

    @Schema(name = "ReviewAnchor", requiredProperties = {"sectionId", "blockId", "partIndex"})
    public record Anchor(String sectionId, @Schema(types = {"string", "null"}) String blockId, int partIndex) {}

    @Schema(name = "ComparisonPage", requiredProperties = {"position", "totalPages", "previousCursor", "nextCursor", "sections"},
            description = "A bounded page in unified display order. Positions start at one.")
    public record Page(
            int position, int totalPages,
            @Schema(types = {"string", "null"}, description = "Opaque token for the preceding page, or null at the start.")
            String previousCursor,
            @Schema(types = {"string", "null"}, description = "Opaque token for the following page, or null at the end.")
            String nextCursor, List<Section> sections) {}

    @Schema(name = "PageSection",
            requiredProperties = {"id", "change", "moved", "diffMode", "label", "continuedBefore", "continuedAfter", "items"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Section(
            String id, ChangeType change, boolean moved, UnifiedSection.DiffMode diffMode,
            String originalSectionId, Integer originalIndex, Integer originalLevel,
            String revisedSectionId, Integer revisedIndex, Integer revisedLevel,
            String label, boolean continuedBefore, boolean continuedAfter, List<Item> items) {}

    @Schema(name = "PageItem", requiredProperties = {"id", "kind", "change", "coarsened", "partIndex", "lastPart", "segments"},
            description = "One heading or paragraph part. Parts of one block share an id and start at index zero.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Item(
            String id, UnifiedBlock.Kind kind, ChangeType change, String originalParagraphId, String revisedParagraphId,
            boolean coarsened, int partIndex, boolean lastPart, List<Fragment> segments) {
        static Item from(UnifiedBlock block, int index, boolean last, List<Fragment> segments) {
            return new Item(block.id(), block.kind(), block.change(), block.originalParagraphId(),
                    block.revisedParagraphId(), block.coarsened(), index, last, segments);
        }
    }

    @Schema(name = "PageSegment", requiredProperties = {"index", "type"},
            description = "Original segment index and fields. Concatenate same-index fragments in order on each side.")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Fragment(
            int index, Segment.Type type, String text, String originalText, String revisedText, List<IgnoreCategory> ignored) {
        static Fragment from(int index, Segment segment) {
            return new Fragment(index, segment.type(), segment.text(), segment.originalText(), segment.revisedText(),
                    segment.type() == Segment.Type.SUPPRESSED ? segment.ignored() : null);
        }
    }
}

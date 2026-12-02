package com.arthenica.differentic.diff;

import static com.arthenica.differentic.diff.DiffFixtures.assertReconstructs;
import static com.arthenica.differentic.diff.DiffFixtures.diff;
import static com.arthenica.differentic.diff.DiffFixtures.properties;
import static com.arthenica.differentic.diff.DiffFixtures.render;
import static com.arthenica.differentic.diff.DiffFixtures.section;
import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.document.DocumentSection;
import com.arthenica.differentic.trace.TraceEventType;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Budget fallback: Histogram paragraph alignment, selected-algorithm reruns on changed blocks, and
 * coarsening of blocks that still exceed the budget. Single-token replacements are trimmed by JGit
 * before the core runs, so they cost no work and fit any budget.
 */
class FallbackTest {

    private static final String LONG = "one two three four five six seven eight nine ten eleven twelve";
    private static final String LONG_EDITED = "ONE two three four five six seven eight nine ten eleven TWELVE";

    /** p1 has a one-token edit, p2 to p4 are unchanged, p5 has two edits far apart. */
    private static final DocumentSection ORIGINAL = section("s1", "Scope",
            "alpha beta gamma delta", "Unchanged paragraph number two.", "Unchanged paragraph number three.",
            "Unchanged paragraph number four.", LONG);
    private static final DocumentSection REVISED = section("s1", "Scope",
            "alpha BETA gamma delta", "Unchanged paragraph number two.", "Unchanged paragraph number three.",
            "Unchanged paragraph number four.", LONG_EDITED);

    @Test
    void myersBudgetLimitLeadsToParagraphAlignmentRerunAndCoarsening() {
        SectionDiffer.Result result = diff(properties(10, 1 << 20, 1 << 20, 1 << 30), ORIGINAL, REVISED, WordAlgorithm.MYERS);
        UnifiedSection section = result.section();
        assertThat(section.diffMode()).isEqualTo(UnifiedSection.DiffMode.PARAGRAPH_ALIGNED);

        List<UnifiedBlock> blocks = section.blocks();
        assertThat(render(blocks.getFirst())).isEqualTo("alpha [-beta-]{+BETA+} gamma delta");
        assertThat(blocks.getFirst().coarsened()).isFalse();
        assertThat(blocks.subList(1, 4)).extracting(UnifiedBlock::change).containsOnly(ChangeType.UNCHANGED);
        assertThat(blocks.subList(4, 6)).extracting(UnifiedBlock::change).containsExactly(ChangeType.REMOVED, ChangeType.ADDED);
        assertThat(blocks.subList(4, 6)).allSatisfy(block -> {
            assertThat(block.coarsened()).isTrue();
            assertThat(block.segments()).hasSize(1); // whole block, no inline word highlights
        });
        assertThat(blocks.get(4).segments().getFirst().text()).isEqualTo(LONG);
        assertThat(blocks.get(5).segments().getFirst().text()).isEqualTo(LONG_EDITED);

        WordDiffComputedPayload computed = payload(result, TraceEventType.WORD_DIFF_COMPUTED, WordDiffComputedPayload.class);
        assertThat(computed.requestedAlgorithm()).isEqualTo(WordAlgorithm.MYERS);
        assertThat(computed.actualAlgorithm()).isEqualTo(WordDiffComputedPayload.ActualAlgorithm.HISTOGRAM);
        assertThat(computed.budgetExceeded()).isEqualTo(BudgetKind.WORK);
        assertThat(computed.workUsed()).isEqualTo(11);
        assertThat(computed.workLimit()).isEqualTo(10);

        WordDiffFallbackPayload fallback = payload(result, TraceEventType.WORD_DIFF_FALLBACK, WordDiffFallbackPayload.class);
        assertThat(fallback.reason()).isEqualTo(WordDiffFallbackPayload.Reason.MYERS_BUDGET_EXCEEDED);
        assertThat(fallback.exceededBudget()).isEqualTo(BudgetKind.WORK);
        assertThat(fallback.histogramRan()).isTrue();
        assertThat(fallback.alignedParagraphCount()).isEqualTo(3);
        assertThat(fallback.selectedAlgorithmRerun()).isTrue();
        assertThat(fallback.blocks()).extracting(WordDiffFallbackPayload.Block::blockId, WordDiffFallbackPayload.Block::outcome)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("c1", WordDiffFallbackPayload.Outcome.DIFFED),
                        org.assertj.core.groups.Tuple.tuple("c2", WordDiffFallbackPayload.Outcome.COARSENED));
        // The block safeguard is the same Myers budget: c2 aborts on its own work count.
        WordDiffFallbackPayload.Block c2 = fallback.blocks().get(1);
        assertThat(c2.budgetExceeded()).isEqualTo(BudgetKind.WORK);
        assertThat(c2.workUsed()).isEqualTo(11);

        WordDiffBlockCoarsenedPayload coarsened = payload(result, TraceEventType.WORD_DIFF_BLOCK_COARSENED, WordDiffBlockCoarsenedPayload.class);
        assertThat(coarsened.blockId()).isEqualTo("c2");
        assertThat(coarsened.originalParagraphIds()).containsExactly("s1.p5");
        assertThat(coarsened.revisedParagraphIds()).containsExactly("s1.p5");
        assertThat(coarsened.exceededBudget()).isEqualTo(BudgetKind.WORK);
        assertThat(coarsened.treatment()).isEqualTo(WordDiffBlockCoarsenedPayload.Treatment.WHOLE_BLOCK_REMOVED_AND_ADDED);
        assertThat(result.events()).extracting(SectionDiffer.Event::type).containsExactly(
                TraceEventType.WORD_DIFF_COMPUTED, TraceEventType.WORD_DIFF_FALLBACK, TraceEventType.WORD_DIFF_BLOCK_COARSENED);
    }

    @Test
    void myersMemoryLimitAlsoLeadsToParagraphAlignment() {
        SectionDiffer.Result result = diff(properties(1 << 30, 100, 1 << 20, 1 << 30), ORIGINAL, REVISED, WordAlgorithm.MYERS);
        assertThat(result.section().diffMode()).isEqualTo(UnifiedSection.DiffMode.PARAGRAPH_ALIGNED);
        WordDiffFallbackPayload fallback = payload(result, TraceEventType.WORD_DIFF_FALLBACK, WordDiffFallbackPayload.class);
        assertThat(fallback.exceededBudget()).isEqualTo(BudgetKind.MEMORY);
    }

    @Test
    void lcsRejectionBeforeAllocationLeadsToParagraphAlignment() {
        List<Integer> allocations = new ArrayList<>();
        DiffProperties limits = properties(1 << 30, 1 << 30, 100, 1 << 30);
        SectionDiffer differ = new SectionDiffer(new WordDiffEngine(limits, n -> {
            allocations.add(n);
            return new int[n];
        }));
        SectionDiffer.Result result = differ.matched("u1", ORIGINAL, 0, REVISED, 0, false, WordAlgorithm.LCS, IgnoreSettings.NONE);
        assertReconstructs(result.section(), ORIGINAL, REVISED);

        assertThat(allocations).isEmpty(); // section-wide and c2 tables were both rejected; c1 never needed one
        WordDiffFallbackPayload fallback = payload(result, TraceEventType.WORD_DIFF_FALLBACK, WordDiffFallbackPayload.class);
        assertThat(fallback.reason()).isEqualTo(WordDiffFallbackPayload.Reason.LCS_REJECTED_BEFORE_ALLOCATION);
        assertThat(fallback.blocks()).extracting(WordDiffFallbackPayload.Block::outcome)
                .containsExactly(WordDiffFallbackPayload.Outcome.DIFFED, WordDiffFallbackPayload.Outcome.COARSENED);
        // 12 words and 11 whitespace runs per side: (23 + 1) x (23 + 1) cells.
        assertThat(fallback.blocks().get(1).workUsed()).isEqualTo(24 * 24);
        assertThat(fallback.blocks().get(1).memoryPeakBytes()).isEqualTo(24 * 24 * 4);
        assertThat(render(result.section().blocks().getFirst())).isEqualTo("alpha [-beta-]{+BETA+} gamma delta");
    }

    @Test
    void blockWithinBudgetGetsWordEditsFromTheSelectedAlgorithm() {
        // Section-wide work exceeds 25, but each changed block fits.
        DiffProperties limits = properties(25, 1 << 20, 1 << 20, 1 << 30);
        DocumentSection a = section("s1", null, "red green blue", "same text here today", "same words here as well", "cat dog bird");
        DocumentSection b = section("s1", null, "red GREEN blue", "same text here today", "same words here as well", "cat DOG bird");
        SectionDiffer.Result result = diff(limits, a, b, WordAlgorithm.MYERS);
        assertThat(result.section().diffMode()).isEqualTo(UnifiedSection.DiffMode.PARAGRAPH_ALIGNED);
        assertThat(render(result.section().blocks()))
                .isEqualTo("red [-green-]{+GREEN+} blue ¶ same text here today ¶ same words here as well ¶ cat [-dog-]{+DOG+} bird");
        assertThat(result.events()).extracting(SectionDiffer.Event::type)
                .doesNotContain(TraceEventType.WORD_DIFF_BLOCK_COARSENED);
    }

    @Test
    void histogramAppliesIgnoreSettingsDuringAlignmentAndInBlocks() {
        DiffProperties limits = properties(10, 1 << 20, 1 << 20, 1 << 30);
        String renamed = "uno two three four five six seven eight nine ten eleven doce";
        DocumentSection a = section("s1", null, "Alpha beta gamma.", "keep this text", "One, two", LONG);
        DocumentSection b = section("s1", null, "alpha beta gamma.", "keep this text", "one two", renamed);

        SectionDiffer.Result ignored = diff(limits, a, b, WordAlgorithm.MYERS, IgnoreCategory.CASE);
        assertThat(ignored.section().diffMode()).isEqualTo(UnifiedSection.DiffMode.PARAGRAPH_ALIGNED);
        WordDiffFallbackPayload fallback = payload(ignored, TraceEventType.WORD_DIFF_FALLBACK, WordDiffFallbackPayload.class);
        // p1 and p2 align because case is ignored; p3 and p4 form one changed block.
        assertThat(fallback.alignedParagraphCount()).isEqualTo(2);
        List<UnifiedBlock> blocks = ignored.section().blocks();
        assertThat(render(blocks.getFirst())).isEqualTo("<~Alpha|alpha~> beta gamma.");
        assertThat(blocks.getFirst().change()).isEqualTo(ChangeType.UNCHANGED);

        // Without the setting, p1 is a changed block instead of an aligned paragraph.
        SectionDiffer.Result visible = diff(limits, a, b, WordAlgorithm.MYERS);
        assertThat(payload(visible, TraceEventType.WORD_DIFF_FALLBACK, WordDiffFallbackPayload.class).alignedParagraphCount())
                .isEqualTo(1);
        assertThat(render(visible.section().blocks().getFirst())).isEqualTo("[-Alpha-]{+alpha+} beta gamma.");

        // A rerun block carries suppressed markers for its ignored edits.
        DocumentSection c = section("s1", null, "Red green", "keep this text", "same words here as well", "Blue cat");
        DocumentSection d = section("s1", null, "red GREY", "keep this text", "same words here as well", "blue dog");
        SectionDiffer.Result rerun = diff(properties(5, 1 << 20, 1 << 20, 1 << 30), c, d, WordAlgorithm.MYERS, IgnoreCategory.CASE);
        assertThat(rerun.section().diffMode()).isEqualTo(UnifiedSection.DiffMode.PARAGRAPH_ALIGNED);
        assertThat(render(rerun.section().blocks().getFirst())).isEqualTo("<~Red|red~> [-green-]{+GREY+}");
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void histogramRerunKeepsParenthesizedProseVisibleUnderNumberingIgnore(WordAlgorithm algorithm) {
        // Myers: work limit 10. LCS: 100 cells. The section exceeds either; single-token blocks fit.
        DiffProperties limits = algorithm == WordAlgorithm.MYERS
                ? properties(10, 1 << 20, 1 << 20, 1 << 30)
                : properties(1 << 30, 1 << 30, 100, 1 << 30);
        String api = "(API) reference documentation lists stable details.";
        String rfc = "(RFC) reference documentation lists stable details.";
        DocumentSection a = section("s1", null, "(a) alpha beta gamma", "Unchanged paragraph number two.", api,
                "Unchanged paragraph number four.", LONG);
        DocumentSection b = section("s1", null, "(b) alpha beta gamma", "Unchanged paragraph number two.", rfc,
                "Unchanged paragraph number four.", LONG_EDITED);

        SectionDiffer.Result result = diff(limits, a, b, algorithm, IgnoreCategory.NUMBERING);
        assertThat(result.section().diffMode()).isEqualTo(UnifiedSection.DiffMode.PARAGRAPH_ALIGNED);
        WordDiffFallbackPayload fallback = payload(result, TraceEventType.WORD_DIFF_FALLBACK, WordDiffFallbackPayload.class);
        assertThat(fallback.histogramRan()).isTrue();
        // p1 aligns because only its marker differs; p2 and p4 are equal.
        assertThat(fallback.alignedParagraphCount()).isEqualTo(3);
        assertThat(fallback.blocks()).extracting(WordDiffFallbackPayload.Block::outcome)
                .containsExactly(WordDiffFallbackPayload.Outcome.DIFFED, WordDiffFallbackPayload.Outcome.COARSENED);

        List<UnifiedBlock> blocks = result.section().blocks();
        assertThat(render(blocks.getFirst())).isEqualTo("<~(a) |(b) ~>alpha beta gamma");
        assertThat(blocks.getFirst().change()).isEqualTo(ChangeType.UNCHANGED);
        assertThat(blocks.getFirst().segments()).filteredOn(seg -> seg.type() == Segment.Type.SUPPRESSED).singleElement()
                .satisfies(seg -> assertThat(seg.ignored()).containsExactly(IgnoreCategory.NUMBERING));
        UnifiedBlock rerun = blocks.get(2);
        assertThat(rerun.coarsened()).isFalse();
        SectionDifferTest.assertApiToRfcIsVisible(rerun);
    }

    @Test
    void oversizedHeadingIsCoarsenedWithoutHistogram() {
        DocumentSection a = section("s1", "one two three four five six seven", "Body.");
        DocumentSection b = section("s1", "ONE two three four five six SEVEN", "Body.");
        SectionDiffer.Result result = diff(properties(5, 1 << 20, 1 << 20, 1 << 30), a, b, WordAlgorithm.MYERS);
        UnifiedBlock heading = result.section().heading();
        assertThat(heading.coarsened()).isTrue();
        assertThat(render(heading)).isEqualTo("[-one two three four five six seven-]{+ONE two three four five six SEVEN+}");
        WordDiffBlockCoarsenedPayload coarsened = payload(result, TraceEventType.WORD_DIFF_BLOCK_COARSENED, WordDiffBlockCoarsenedPayload.class);
        assertThat(coarsened.blockId()).isEqualTo("h");
        assertThat(coarsened.blockKind()).isEqualTo(WordDiffBlockCoarsenedPayload.BlockKind.HEADING);
        assertThat(result.section().diffMode()).isEqualTo(UnifiedSection.DiffMode.WORD);
    }

    @Test
    void sectionWithinBudgetReportsUsageAndNoFallback() {
        SectionDiffer.Result result = diff(ORIGINAL, REVISED, WordAlgorithm.MYERS);
        assertThat(result.events()).extracting(SectionDiffer.Event::type).containsExactly(TraceEventType.WORD_DIFF_COMPUTED);
        WordDiffComputedPayload computed = payload(result, TraceEventType.WORD_DIFF_COMPUTED, WordDiffComputedPayload.class);
        assertThat(computed.actualAlgorithm()).isEqualTo(WordDiffComputedPayload.ActualAlgorithm.MYERS);
        assertThat(computed.budgetExceeded()).isNull();
        assertThat(computed.workUsed()).isPositive().isLessThanOrEqualTo(computed.workLimit());
        assertThat(computed.workLimit()).isEqualTo(20_000_000);
        assertThat(computed.memoryPeakBytes()).isPositive();
        assertThat(computed.memoryLimitBytes()).isEqualTo(1 << 20);
        assertThat(computed.originalParagraphCount()).isEqualTo(5);
        assertThat(computed.editCount()).isEqualTo(6);
        assertThat(computed.durationMicros()).isNotNegative();
    }

    private static <T> T payload(SectionDiffer.Result result, TraceEventType type, Class<T> payloadType) {
        return result.events().stream().filter(e -> e.type() == type).map(e -> payloadType.cast(e.payload()))
                .findFirst().orElseThrow();
    }
}

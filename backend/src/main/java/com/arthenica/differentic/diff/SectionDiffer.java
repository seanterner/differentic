package com.arthenica.differentic.diff;

import com.arthenica.differentic.document.DocumentParagraph;
import com.arthenica.differentic.document.DocumentSection;
import com.arthenica.differentic.trace.TraceEventType;
import com.arthenica.differentic.trace.TracePayload;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.EditList;

/**
 * Diffs one matched section pair: the heading, then the body as one section-wide word diff. When the
 * selected algorithm exceeds its budget, Histogram aligns paragraphs and the selected algorithm runs
 * again on each changed block; a block that still exceeds its budget is coarsened.
 */
final class SectionDiffer {

    /** A trace event to append once the section is complete. */
    record Event(TraceEventType type, TracePayload payload) {}

    record Result(UnifiedSection section, List<Event> events) {}

    private final WordDiffEngine engine;

    SectionDiffer(WordDiffEngine engine) {
        this.engine = engine;
    }

    Result matched(
            String unifiedId,
            DocumentSection original,
            int originalIndex,
            DocumentSection revised,
            int revisedIndex,
            boolean moved,
            WordAlgorithm algorithm,
            IgnoreSettings ignore) {
        long started = System.nanoTime();
        Run run = new Run(unifiedId, original, revised, algorithm, ignore);
        UnifiedBlock heading = run.heading();
        List<UnifiedBlock> blocks = run.body();

        boolean changed = (heading != null && heading.change() != ChangeType.UNCHANGED)
                || blocks.stream().anyMatch(b -> b.change() != ChangeType.UNCHANGED);
        UnifiedSection section = new UnifiedSection(
                unifiedId,
                changed ? ChangeType.MODIFIED : ChangeType.UNCHANGED,
                original.id(), originalIndex, revised.id(), revisedIndex, moved,
                original.level(), revised.level(),
                run.fallback == null ? UnifiedSection.DiffMode.WORD : UnifiedSection.DiffMode.PARAGRAPH_ALIGNED,
                heading, blocks);

        List<Event> events = new ArrayList<>();
        events.add(new Event(TraceEventType.WORD_DIFF_COMPUTED, run.computed(section, micros(started))));
        if (run.fallback != null) {
            events.add(new Event(TraceEventType.WORD_DIFF_FALLBACK, run.fallback));
        }
        for (WordDiffBlockCoarsenedPayload coarsened : run.coarsened) {
            events.add(new Event(TraceEventType.WORD_DIFF_BLOCK_COARSENED, coarsened));
        }
        return new Result(section, events);
    }

    /** An added or removed section, shown whole. */
    static UnifiedSection whole(String unifiedId, DocumentSection section, int index, boolean added) {
        ChangeType change = added ? ChangeType.ADDED : ChangeType.REMOVED;
        UnifiedBlock heading = section.heading() == null ? null
                : wholeBlock(unifiedId + ".h", UnifiedBlock.Kind.HEADING, null, section.heading(), added, false);
        List<UnifiedBlock> blocks = new ArrayList<>();
        int n = 0;
        for (DocumentParagraph paragraph : section.paragraphs()) {
            blocks.add(wholeBlock(unifiedId + ".b" + (++n), UnifiedBlock.Kind.PARAGRAPH, paragraph.id(), paragraph.text(), added, false));
        }
        return new UnifiedSection(
                unifiedId, change,
                added ? null : section.id(), added ? null : index,
                added ? section.id() : null, added ? index : null,
                false,
                added ? null : section.level(), added ? section.level() : null,
                UnifiedSection.DiffMode.WHOLE_SECTION, heading, blocks);
    }

    private static UnifiedBlock wholeBlock(String id, UnifiedBlock.Kind kind, String paragraphId, String text, boolean added, boolean coarsened) {
        return new UnifiedBlock(
                id, kind, added ? ChangeType.ADDED : ChangeType.REMOVED,
                added ? null : paragraphId, added ? paragraphId : null,
                coarsened, List.of(added ? Segment.added(text) : Segment.removed(text)));
    }

    private static long micros(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000;
    }

    /** State for one section pair. */
    private final class Run {

        private final String unifiedId;
        private final DocumentSection original;
        private final DocumentSection revised;
        private final WordAlgorithm algorithm;
        private final IgnoreSettings ignore;
        private final KeyInterner interner = new KeyInterner();
        private final List<WordDiffBlockCoarsenedPayload> coarsened = new ArrayList<>();
        private int blockNumber;
        private PreparedSide sectionOriginal;
        private PreparedSide sectionRevised;
        private WordDiffEngine.Outcome sectionOutcome;
        private WordDiffFallbackPayload fallback;

        Run(String unifiedId, DocumentSection original, DocumentSection revised, WordAlgorithm algorithm, IgnoreSettings ignore) {
            this.unifiedId = unifiedId;
            this.original = original;
            this.revised = revised;
            this.algorithm = algorithm;
            this.ignore = ignore;
        }

        private Supplier<String> blockIds() {
            return () -> unifiedId + ".b" + (++blockNumber);
        }

        UnifiedBlock heading() {
            String a = original.heading();
            String b = revised.heading();
            String id = unifiedId + ".h";
            if (a == null && b == null) {
                // A level edit between two empty headings is still a visible modification.
                boolean relevelled = original.level() > 0 && revised.level() > 0 && original.level() != revised.level();
                return relevelled
                        ? new UnifiedBlock(id, UnifiedBlock.Kind.HEADING, ChangeType.MODIFIED, null, null, false, List.of())
                        : null;
            }
            if (a == null || b == null) {
                return wholeBlock(id, UnifiedBlock.Kind.HEADING, null, a == null ? b : a, a == null, false);
            }
            PreparedSide pa = PreparedSide.of(List.of(WordTokenizer.heading(a)), List.of(), ignore, interner);
            PreparedSide pb = PreparedSide.of(List.of(WordTokenizer.heading(b)), List.of(), ignore, interner);
            WordDiffEngine.Outcome outcome = engine.run(algorithm, pa.sequence(), pb.sequence());
            if (!outcome.completed()) {
                coarsened.add(coarsenedPayload("h", WordDiffBlockCoarsenedPayload.BlockKind.HEADING,
                        List.of(), List.of(), outcome, pa, pb));
                return new UnifiedBlock(id, UnifiedBlock.Kind.HEADING, ChangeType.MODIFIED, null, null, true,
                        List.of(Segment.removed(a), Segment.added(b)));
            }
            List<UnifiedBlock> out = new ArrayList<>();
            BlockBuilder builder = new BlockBuilder(UnifiedBlock.Kind.HEADING, () -> id, null, null, out);
            SegmentWalker.walk(pa, pb, outcome.edits(), ignore, builder);
            builder.finish();
            UnifiedBlock block = out.getFirst();
            if (block.change() == ChangeType.UNCHANGED && original.level() != revised.level()) {
                block = new UnifiedBlock(id, block.kind(), ChangeType.MODIFIED, null, null, false, block.segments());
            }
            return block;
        }

        List<UnifiedBlock> body() {
            List<List<DiffToken>> originalTokens = tokens(original);
            List<List<DiffToken>> revisedTokens = tokens(revised);
            List<String> originalIds = ids(original);
            List<String> revisedIds = ids(revised);
            sectionOriginal = PreparedSide.of(originalTokens, originalIds, ignore, interner);
            sectionRevised = PreparedSide.of(revisedTokens, revisedIds, ignore, interner);
            sectionOutcome = engine.run(algorithm, sectionOriginal.sequence(), sectionRevised.sequence());

            List<UnifiedBlock> blocks = new ArrayList<>();
            if (sectionOutcome.completed()) {
                BlockBuilder builder = new BlockBuilder(UnifiedBlock.Kind.PARAGRAPH, blockIds(), originalIds, revisedIds, blocks);
                SegmentWalker.walk(sectionOriginal, sectionRevised, sectionOutcome.edits(), ignore, builder);
                builder.finish();
                return blocks;
            }
            paragraphAligned(originalTokens, revisedTokens, originalIds, revisedIds, blocks);
            return blocks;
        }

        private void paragraphAligned(
                List<List<DiffToken>> originalTokens,
                List<List<DiffToken>> revisedTokens,
                List<String> originalIds,
                List<String> revisedIds,
                List<UnifiedBlock> blocks) {
            long started = System.nanoTime();
            List<PreparedSide> singleOriginal = singles(originalTokens, originalIds);
            List<PreparedSide> singleRevised = singles(revisedTokens, revisedIds);
            KeyInterner paragraphKeys = new KeyInterner();
            KeySequence a = paragraphSequence(singleOriginal, paragraphKeys);
            KeySequence b = paragraphSequence(singleRevised, paragraphKeys);
            EditList alignment = engine.alignParagraphs(a, b);
            long histogramMicros = micros(started);

            List<WordDiffFallbackPayload.Block> changed = new ArrayList<>();
            int aligned = 0;
            int rerun = 0;
            int coarsenedBlocks = 0;
            int pi = 0;
            int pj = 0;
            for (Edit edit : alignment) {
                while (pi < edit.getBeginA()) {
                    alignedPair(singleOriginal.get(pi++), singleRevised.get(pj++), blocks);
                    aligned++;
                }
                String blockId = "c" + (changed.size() + 1);
                List<List<DiffToken>> oBlock = originalTokens.subList(edit.getBeginA(), edit.getEndA());
                List<List<DiffToken>> rBlock = revisedTokens.subList(edit.getBeginB(), edit.getEndB());
                List<String> oIds = originalIds.subList(edit.getBeginA(), edit.getEndA());
                List<String> rIds = revisedIds.subList(edit.getBeginB(), edit.getEndB());
                switch (edit.getType()) {
                    case INSERT -> {
                        wholeParagraphs(rBlock, rIds, true, false, blocks);
                        changed.add(new WordDiffFallbackPayload.Block(blockId, WordDiffFallbackPayload.Outcome.ADDED,
                                0, tokenCount(singleRevised, edit.getBeginB(), edit.getEndB()), null, null, null));
                    }
                    case DELETE -> {
                        wholeParagraphs(oBlock, oIds, false, false, blocks);
                        changed.add(new WordDiffFallbackPayload.Block(blockId, WordDiffFallbackPayload.Outcome.REMOVED,
                                tokenCount(singleOriginal, edit.getBeginA(), edit.getEndA()), 0, null, null, null));
                    }
                    case REPLACE -> {
                        rerun++;
                        PreparedSide ps = PreparedSide.of(oBlock, oIds, ignore, interner);
                        PreparedSide rs = PreparedSide.of(rBlock, rIds, ignore, interner);
                        WordDiffEngine.Outcome outcome = engine.run(algorithm, ps.sequence(), rs.sequence());
                        WordDiffFallbackPayload.Outcome result;
                        if (outcome.completed()) {
                            BlockBuilder builder = new BlockBuilder(UnifiedBlock.Kind.PARAGRAPH, blockIds(), oIds, rIds, blocks);
                            SegmentWalker.walk(ps, rs, outcome.edits(), ignore, builder);
                            builder.finish();
                            result = WordDiffFallbackPayload.Outcome.DIFFED;
                        } else {
                            wholeParagraphs(oBlock, oIds, false, true, blocks);
                            wholeParagraphs(rBlock, rIds, true, true, blocks);
                            coarsened.add(coarsenedPayload(blockId, WordDiffBlockCoarsenedPayload.BlockKind.PARAGRAPHS,
                                    oIds, rIds, outcome, ps, rs));
                            coarsenedBlocks++;
                            result = WordDiffFallbackPayload.Outcome.COARSENED;
                        }
                        changed.add(new WordDiffFallbackPayload.Block(blockId, result,
                                ps.comparisonCount(), rs.comparisonCount(),
                                outcome.usage().workUsed(), outcome.usage().memoryPeakBytes(), outcome.exceeded()));
                    }
                    case EMPTY -> {}
                }
                pi = edit.getEndA();
                pj = edit.getEndB();
            }
            while (pi < singleOriginal.size()) {
                alignedPair(singleOriginal.get(pi++), singleRevised.get(pj++), blocks);
                aligned++;
            }

            fallback = new WordDiffFallbackPayload(
                    original.id(), revised.id(), algorithm,
                    algorithm == WordAlgorithm.MYERS
                            ? WordDiffFallbackPayload.Reason.MYERS_BUDGET_EXCEEDED
                            : WordDiffFallbackPayload.Reason.LCS_REJECTED_BEFORE_ALLOCATION,
                    sectionOutcome.exceeded(), true, histogramMicros, aligned,
                    changed.size(), rerun > 0, rerun, coarsenedBlocks, changed);
        }

        private void alignedPair(PreparedSide a, PreparedSide b, List<UnifiedBlock> blocks) {
            BlockBuilder builder = new BlockBuilder(UnifiedBlock.Kind.PARAGRAPH, blockIds(), a.paragraphIds, b.paragraphIds, blocks);
            SegmentWalker.walk(a, b, List.of(), ignore, builder);
            builder.finish();
        }

        private void wholeParagraphs(List<List<DiffToken>> paragraphs, List<String> ids, boolean added, boolean coarse, List<UnifiedBlock> blocks) {
            for (int i = 0; i < paragraphs.size(); i++) {
                StringBuilder text = new StringBuilder();
                paragraphs.get(i).forEach(t -> text.append(t.text()));
                blocks.add(wholeBlock(blockIds().get(), UnifiedBlock.Kind.PARAGRAPH, ids.get(i), text.toString(), added, coarse));
            }
        }

        private List<PreparedSide> singles(List<List<DiffToken>> paragraphs, List<String> ids) {
            List<PreparedSide> out = new ArrayList<>(paragraphs.size());
            for (int i = 0; i < paragraphs.size(); i++) {
                out.add(PreparedSide.of(List.of(paragraphs.get(i)), List.of(ids.get(i)), ignore, interner));
            }
            return out;
        }

        private static KeySequence paragraphSequence(List<PreparedSide> paragraphs, KeyInterner keys) {
            int[] out = new int[paragraphs.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = keys.intern(Arrays.toString(paragraphs.get(i).keys));
            }
            return new KeySequence(out);
        }

        private static int tokenCount(List<PreparedSide> paragraphs, int from, int to) {
            int count = 0;
            for (int i = from; i < to; i++) {
                count += paragraphs.get(i).comparisonCount();
            }
            return count;
        }

        private WordDiffBlockCoarsenedPayload coarsenedPayload(
                String blockId,
                WordDiffBlockCoarsenedPayload.BlockKind kind,
                List<String> originalIds,
                List<String> revisedIds,
                WordDiffEngine.Outcome outcome,
                PreparedSide a,
                PreparedSide b) {
            BudgetUsage usage = outcome.usage();
            return new WordDiffBlockCoarsenedPayload(
                    original.id(), revised.id(), blockId, kind, List.copyOf(originalIds), List.copyOf(revisedIds),
                    algorithm, outcome.exceeded(),
                    usage.workUsed(), usage.workLimit(), usage.memoryPeakBytes(), usage.memoryLimitBytes(),
                    a.comparisonCount(), b.comparisonCount(),
                    WordDiffBlockCoarsenedPayload.Treatment.WHOLE_BLOCK_REMOVED_AND_ADDED);
        }

        WordDiffComputedPayload computed(UnifiedSection section, long durationMicros) {
            int edits = 0;
            int suppressed = 0;
            List<UnifiedBlock> all = new ArrayList<>(section.blocks());
            if (section.heading() != null) {
                all.add(section.heading());
            }
            for (UnifiedBlock block : all) {
                for (Segment segment : block.segments()) {
                    switch (segment.type()) {
                        case ADDED, REMOVED -> edits++;
                        case SUPPRESSED -> suppressed++;
                        case EQUAL -> {}
                    }
                }
            }
            BudgetUsage usage = sectionOutcome.usage();
            return new WordDiffComputedPayload(
                    original.id(), revised.id(), algorithm,
                    fallback != null ? WordDiffComputedPayload.ActualAlgorithm.HISTOGRAM
                            : algorithm == WordAlgorithm.MYERS ? WordDiffComputedPayload.ActualAlgorithm.MYERS
                            : WordDiffComputedPayload.ActualAlgorithm.LCS,
                    ignore.ordered(),
                    sectionOriginal.comparisonCount(), sectionRevised.comparisonCount(),
                    original.paragraphs().size(), revised.paragraphs().size(),
                    durationMicros,
                    usage.workUsed(), usage.workLimit(), usage.memoryPeakBytes(), usage.memoryLimitBytes(),
                    sectionOutcome.exceeded(), edits, suppressed);
        }
    }

    private static List<List<DiffToken>> tokens(DocumentSection section) {
        return section.paragraphs().stream().map(p -> WordTokenizer.paragraph(p.text())).toList();
    }

    private static List<String> ids(DocumentSection section) {
        return section.paragraphs().stream().map(DocumentParagraph::id).toList();
    }
}

package com.arthenica.differentic.diff;

import com.arthenica.differentic.document.DocumentSection;
import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.matching.SectionMatching;
import com.arthenica.differentic.trace.TraceKey;
import com.arthenica.differentic.trace.TraceRecorder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds the unified result for a matched document pair and records the word diff trace: for each
 * matched pair in unified order, {@code word_diff_computed}, then {@code word_diff_fallback} and
 * {@code word_diff_block_coarsened} when they apply. Added and removed sections run no diff.
 */
public class DocumentDiffService {

    private final SectionDiffer differ;
    private final TraceRecorder trace;

    public DocumentDiffService(DiffProperties properties, TraceRecorder trace) {
        this(new WordDiffEngine(properties), trace);
    }

    DocumentDiffService(WordDiffEngine engine, TraceRecorder trace) {
        this.differ = new SectionDiffer(Objects.requireNonNull(engine, "engine"));
        this.trace = Objects.requireNonNull(trace, "trace");
    }

    public UnifiedDiff diff(
            String comparisonId,
            ParsedDocument original,
            ParsedDocument revised,
            SectionMatching matching,
            WordAlgorithm algorithm,
            IgnoreSettings ignore) {
        Objects.requireNonNull(algorithm, "algorithm");
        Objects.requireNonNull(ignore, "ignore");
        TraceKey key = TraceKey.comparison(comparisonId);
        List<UnifiedSection> sections = new ArrayList<>();
        for (UnifiedOrdering.Entry entry : UnifiedOrdering.order(matching)) {
            String id = "u" + (sections.size() + 1);
            switch (entry.kind()) {
                case MATCHED -> {
                    SectionMatching.Pair pair = entry.pair();
                    DocumentSection a = original.sections().get(pair.originalIndex());
                    DocumentSection b = revised.sections().get(pair.revisedIndex());
                    SectionDiffer.Result result = differ.matched(
                            id, a, pair.originalIndex(), b, pair.revisedIndex(), entry.moved(), algorithm, ignore);
                    sections.add(result.section());
                    for (SectionDiffer.Event event : result.events()) {
                        trace.append(event.type(), key, event.payload());
                    }
                }
                case ADDED -> sections.add(SectionDiffer.whole(
                        id, revised.sections().get(entry.section().index()), entry.section().index(), true));
                case REMOVED -> sections.add(SectionDiffer.whole(
                        id, original.sections().get(entry.section().index()), entry.section().index(), false));
            }
        }
        return new UnifiedDiff(algorithm, ignore.ordered(), sections);
    }
}

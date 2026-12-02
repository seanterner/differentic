package com.arthenica.differentic.diff;

import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.document.DocumentFormat;
import com.arthenica.differentic.document.DocumentParagraph;
import com.arthenica.differentic.document.DocumentSection;
import com.arthenica.differentic.document.ParsedDocument;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.util.unit.DataSize;

/** Builders, rendering, and reconstruction checks for word diff tests. */
final class DiffFixtures {

    private DiffFixtures() {}

    static DocumentSection section(String id, String heading, String... paragraphs) {
        List<DocumentParagraph> parsed = new ArrayList<>();
        for (int i = 0; i < paragraphs.length; i++) {
            parsed.add(new DocumentParagraph(id + ".p" + (i + 1), paragraphs[i]));
        }
        return new DocumentSection(id, heading == null ? 0 : 2, heading, heading == null ? null : "## " + heading, parsed);
    }

    static DocumentSection section(String id, int level, String heading, String... paragraphs) {
        DocumentSection base = section(id, heading, paragraphs);
        return new DocumentSection(id, level, heading, base.headingSource(), base.paragraphs());
    }

    static ParsedDocument document(DocumentSection... sections) {
        return new ParsedDocument(DocumentFormat.MARKDOWN, List.of(sections), List.of());
    }

    static DiffProperties properties(long myersWork, long myersMemory, long lcsCells, long lcsMemory) {
        return new DiffProperties(
                new DiffProperties.Myers(myersWork, DataSize.ofBytes(myersMemory)),
                new DiffProperties.Lcs(lcsCells, DataSize.ofBytes(lcsMemory)),
                new DiffProperties.Histogram(64));
    }

    static SectionDiffer.Result diff(DocumentSection a, DocumentSection b, WordAlgorithm algorithm, IgnoreCategory... ignore) {
        return diff(DiffProperties.defaults(), a, b, algorithm, ignore);
    }

    static SectionDiffer.Result diff(
            DiffProperties properties, DocumentSection a, DocumentSection b, WordAlgorithm algorithm, IgnoreCategory... ignore) {
        SectionDiffer.Result result = new SectionDiffer(new WordDiffEngine(properties))
                .matched("u1", a, 0, b, 0, false, algorithm, IgnoreSettings.of(ignore));
        assertReconstructs(result.section(), a, b);
        return result;
    }

    /**
     * Renders segments: equal text as is, {@code [-removed-]}, {@code {+added+}}, and
     * {@code <~original|revised~>} for suppressed differences. Blocks are joined with {@code " ¶ "}.
     */
    static String render(List<UnifiedBlock> blocks) {
        return blocks.stream().map(DiffFixtures::render).collect(Collectors.joining(" ¶ "));
    }

    static String render(UnifiedBlock block) {
        StringBuilder out = new StringBuilder();
        for (Segment segment : block.segments()) {
            switch (segment.type()) {
                case EQUAL -> out.append(segment.text());
                case REMOVED -> out.append("[-").append(segment.text()).append("-]");
                case ADDED -> out.append("{+").append(segment.text()).append("+}");
                case SUPPRESSED -> out.append("<~").append(segment.originalText()).append('|')
                        .append(segment.revisedText()).append("~>");
            }
        }
        return out.toString();
    }

    /** Every paragraph and heading of both sides is reproduced exactly from the unified section. */
    static void assertReconstructs(UnifiedSection section, DocumentSection original, DocumentSection revised) {
        Map<String, StringBuilder> originalText = new LinkedHashMap<>();
        Map<String, StringBuilder> revisedText = new LinkedHashMap<>();
        for (UnifiedBlock block : section.blocks()) {
            StringBuilder a = new StringBuilder();
            StringBuilder b = new StringBuilder();
            block.segments().forEach(s -> {
                a.append(s.originalSide());
                b.append(s.revisedSide());
            });
            if (block.originalParagraphId() != null) {
                originalText.computeIfAbsent(block.originalParagraphId(), k -> new StringBuilder()).append(a);
            } else {
                assertThat(a.toString()).as("original text without paragraph in %s", block.id()).isEmpty();
            }
            if (block.revisedParagraphId() != null) {
                revisedText.computeIfAbsent(block.revisedParagraphId(), k -> new StringBuilder()).append(b);
            } else {
                assertThat(b.toString()).as("revised text without paragraph in %s", block.id()).isEmpty();
            }
        }
        assertThat(flatten(originalText)).isEqualTo(paragraphs(original));
        assertThat(flatten(revisedText)).isEqualTo(paragraphs(revised));
        if (section.heading() != null) {
            StringBuilder a = new StringBuilder();
            StringBuilder b = new StringBuilder();
            section.heading().segments().forEach(s -> {
                a.append(s.originalSide());
                b.append(s.revisedSide());
            });
            assertThat(a.toString()).isEqualTo(original.heading() == null ? "" : original.heading());
            assertThat(b.toString()).isEqualTo(revised.heading() == null ? "" : revised.heading());
        }
    }

    private static Map<String, String> flatten(Map<String, StringBuilder> texts) {
        Map<String, String> out = new LinkedHashMap<>();
        texts.forEach((k, v) -> out.put(k, v.toString()));
        return out;
    }

    private static Map<String, String> paragraphs(DocumentSection section) {
        Map<String, String> out = new LinkedHashMap<>();
        section.paragraphs().forEach(p -> out.put(p.id(), p.text()));
        return out;
    }
}

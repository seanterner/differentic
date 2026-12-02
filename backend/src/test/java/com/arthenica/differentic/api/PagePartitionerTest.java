package com.arthenica.differentic.api;

import static com.arthenica.differentic.diff.ChangeType.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.api.PagedComparison.*;
import com.arthenica.differentic.compare.ComparisonResult;
import com.arthenica.differentic.diff.*;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;

class PagePartitionerTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int BYTES = 1280;

    @Test
    void reassemblesEverySectionBlockAndSegmentAndStartsAtALateVisibleEdit() {
        String special = "é🦊\n\t\"\\東".repeat(700);
        UnifiedBlock heading = block("u1.h", true, UNCHANGED, false,
                Segment.suppressed(special, "Ss".repeat(7000), List.of(IgnoreCategory.CASE, IgnoreCategory.WHITESPACE)));
        UnifiedBlock paragraph = block("u1.b1", false, MODIFIED, false, Segment.equal(special),
                Segment.suppressed("", special, List.of(IgnoreCategory.NUMBERING)),
                Segment.removed("old" + special), Segment.added("new" + special), Segment.equal("suffix"));
        UnifiedSection first = section("u1", MODIFIED, false, 1, 1, heading, List.of(paragraph));
        UnifiedSection added = section("u2", ADDED, false, null, 1, null, List.of());
        UnifiedSection gone = section("u3", REMOVED, false, 1, null, null,
                List.of(block("u3.b1", false, REMOVED, true, Segment.removed("retired"))));
        UnifiedSection moved = section("u4", UNCHANGED, true, 1, 1, null, List.of());
        var logical = List.of(first, added, gone, moved);
        PagedSnapshot snapshot = build(logical);
        PagedComparison response = JSON.readValue(snapshot.initial(), PagedComparison.class);
        assertThat(response.summary()).isEqualTo(new Summary(1, 1, 1, 1, 2, 1));
        assertThat(response.page().position()).isGreaterThan(2);
        assertThat(response.firstChange().blockId()).isEqualTo("u1.b1");
        assertThat(response.firstChange().partIndex()).isPositive();

        List<UnifiedSection> reconstructed = new ArrayList<>();
        List<Item> parts = new ArrayList<>();
        int firstVisiblePage = 0;
        int firstVisiblePart = -1;
        for (int i = 0; i < snapshot.pages().size(); i++) {
            byte[] bytes = snapshot.pages().get(i);
            assertThat(bytes.length).isLessThanOrEqualTo(BYTES);
            Page page = JSON.readValue(bytes, Page.class);
            assertThat(page.position()).isEqualTo(i + 1);
            assertThat(page.totalPages()).isEqualTo(snapshot.pages().size());
            assertThat(page.sections().stream().mapToInt(s -> Math.max(1, s.items().size())).sum()).isBetween(1, 3);
            if (i == 0) assertThat(page.previousCursor()).isNull();
            else assertThat(snapshot.page(page.previousCursor())).isEqualTo(snapshot.pages().get(i - 1));
            if (i + 1 == page.totalPages()) assertThat(page.nextCursor()).isNull();
            else assertThat(snapshot.page(page.nextCursor())).isEqualTo(snapshot.pages().get(i + 1));
            for (Section section : page.sections()) {
                assertThat(section.continuedBefore()).isEqualTo(!parts.isEmpty());
                assertThat(section.label().length()).isLessThanOrEqualTo(40);
                for (Item item : section.items()) {
                    parts.add(item);
                    if (firstVisiblePage == 0 && item.segments().stream().anyMatch(s -> s.type() == Segment.Type.REMOVED)) {
                        firstVisiblePage = page.position();
                        firstVisiblePart = item.partIndex();
                    }
                }
                if (!section.continuedAfter()) {
                    List<UnifiedBlock> blocks = reassemble(parts);
                    UnifiedBlock h = !blocks.isEmpty() && blocks.getFirst().kind() == UnifiedBlock.Kind.HEADING
                            ? blocks.removeFirst() : null;
                    reconstructed.add(new UnifiedSection(section.id(), section.change(), section.originalSectionId(),
                            section.originalIndex(), section.revisedSectionId(), section.revisedIndex(), section.moved(),
                            section.originalLevel(), section.revisedLevel(), section.diffMode(), h, blocks));
                    parts.clear();
                }
            }
        }
        assertThat(reconstructed).isEqualTo(logical);
        assertThat(firstVisiblePage).isEqualTo(response.page().position());
        assertThat(firstVisiblePart).isEqualTo(response.firstChange().partIndex());
    }

    private static List<UnifiedBlock> reassemble(List<Item> parts) {
        List<UnifiedBlock> result = new ArrayList<>();
        List<Segment> segments = new ArrayList<>();
        int index = 0;
        for (Item item : parts) {
            assertThat(item.partIndex()).isEqualTo(index++);
            for (Fragment f : item.segments()) {
                Segment s = f.type() == Segment.Type.SUPPRESSED ? Segment.suppressed(f.originalText(), f.revisedText(), f.ignored())
                        : new Segment(f.type(), f.text(), null, null, null);
                for (String side : List.of(s.originalSide(), s.revisedSide())) {
                    if (!side.isEmpty()) {
                        assertThat(Character.isLowSurrogate(side.charAt(0))).isFalse();
                        assertThat(Character.isHighSurrogate(side.charAt(side.length() - 1))).isFalse();
                    }
                }
                if (f.index() == segments.size()) segments.add(s);
                else {
                    assertThat(f.index()).isEqualTo(segments.size() - 1);
                    Segment previous = segments.removeLast();
                    assertThat(s.type()).isEqualTo(previous.type());
                    assertThat(s.ignored()).isEqualTo(previous.ignored());
                    segments.add(s.type() == Segment.Type.SUPPRESSED ? Segment.suppressed(
                            previous.originalText() + s.originalText(), previous.revisedText() + s.revisedText(), s.ignored())
                            : new Segment(s.type(), previous.text() + s.text(), null, null, null));
                }
            }
            if (item.lastPart()) {
                result.add(new UnifiedBlock(item.id(), item.kind(), item.change(), item.originalParagraphId(),
                        item.revisedParagraphId(), item.coarsened(), segments));
                segments.clear();
                index = 0;
            }
        }
        assertThat(index).isZero();
        return result;
    }

    @Test
    void minimumBudgetHoldsEscapedSectionMetadataAndTwoSidedFragments() {
        var config = new PagingProperties(100, DataSize.ofBytes(1024),
                new PagingProperties.Cache(DataSize.ofMegabytes(1), Duration.ofMinutes(1)));
        String id = "u2147483647";
        String sourceId = "s2147483647";
        String paragraphId = sourceId + ".p2147483647";
        var heading = block(id + ".h", true, UNCHANGED, false, Segment.equal("\u0001".repeat(40)));
        var body = new UnifiedBlock(id + ".b2147483647", UnifiedBlock.Kind.PARAGRAPH, MODIFIED, paragraphId, paragraphId,
                false, List.of(Segment.suppressed("🦊".repeat(70), "🦁".repeat(71), List.of(IgnoreCategory.values())),
                        Segment.added("change")));
        var section = new UnifiedSection(id, MODIFIED, sourceId, Integer.MAX_VALUE, sourceId, Integer.MAX_VALUE, false,
                1, 1, UnifiedSection.DiffMode.PARAGRAPH_ALIGNED, heading, List.of(body));
        var result = new ComparisonResult("id", "a", "b", new UnifiedDiff(WordAlgorithm.MYERS, List.of(), List.of(section)));
        var mapper = JsonMapper.builder().enable(tools.jackson.databind.SerializationFeature.INDENT_OUTPUT).build();
        var snapshot = new PagePartitioner(mapper, config).build(result);
        assertThat(snapshot.pages()).hasSizeGreaterThan(1).allSatisfy(bytes -> assertThat(bytes.length).isLessThanOrEqualTo(1024));
        assertThat(JSON.readValue(snapshot.initial(), PagedComparison.class).firstChange().blockId()).isEqualTo(body.id());
    }

    @Test
    void anchorsEmptyHeadingLevelEditMoveOnlyAndEmptySection() {
        assertThat(initial(section("u1", MODIFIED, false, 1, 2, block("u1.h", true, MODIFIED, false), List.of())).firstChange())
                .isEqualTo(new Anchor("u1", "u1.h", 0));
        assertThat(initial(section("u1", UNCHANGED, true, 1, 1, null, List.of())).firstChange())
                .isEqualTo(new Anchor("u1", null, 0));
        assertThat(initial(section("u1", ADDED, false, null, 0, null, List.of())).firstChange())
                .isEqualTo(new Anchor("u1", null, 0));
        PagedComparison same = initial(section("u1", UNCHANGED, false, 1, 1, null,
                List.of(block("u1.b1", false, UNCHANGED, false, Segment.suppressed("X", "x", List.of(IgnoreCategory.CASE))))));
        assertThat(same.firstChange()).isNull();
        assertThat(same.page().position()).isOne();
        assertThat(same.summary()).isEqualTo(new Summary(0, 0, 0, 0, 1, 0));
        assertThat(JSON.readTree(build(List.of()).initial()).get("firstChange").isNull()).isTrue();
    }

    private PagedComparison initial(UnifiedSection section) {
        return JSON.readValue(build(List.of(section)).initial(), PagedComparison.class);
    }

    private PagedSnapshot build(List<UnifiedSection> sections) {
        var config = new PagingProperties(3, DataSize.ofBytes(BYTES),
                new PagingProperties.Cache(DataSize.ofMegabytes(1), Duration.ofMinutes(1)));
        return new PagePartitioner(JSON, config).build(new ComparisonResult("id", "a", "b",
                new UnifiedDiff(WordAlgorithm.MYERS, List.of(IgnoreCategory.CASE), sections)));
    }

    private UnifiedSection section(String id, ChangeType change, boolean moved, Integer oldLevel, Integer newLevel,
            UnifiedBlock heading, List<UnifiedBlock> body) {
        return new UnifiedSection(id, change, oldLevel == null ? null : "s1", oldLevel == null ? null : 0,
                newLevel == null ? null : "s2", newLevel == null ? null : 1, moved, oldLevel, newLevel,
                UnifiedSection.DiffMode.WORD, heading, body);
    }

    private UnifiedBlock block(String id, boolean heading, ChangeType change, boolean coarse, Segment... segments) {
        return new UnifiedBlock(id, heading ? UnifiedBlock.Kind.HEADING : UnifiedBlock.Kind.PARAGRAPH, change,
                heading ? null : "s1.p1", heading ? null : "s2.p1", coarse, List.of(segments));
    }
}

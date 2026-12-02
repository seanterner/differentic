package com.arthenica.differentic.diff;

import static com.arthenica.differentic.diff.DiffFixtures.diff;
import static com.arthenica.differentic.diff.DiffFixtures.render;
import static com.arthenica.differentic.diff.DiffFixtures.section;
import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.document.DocumentSection;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Section-wide word diff, Ignore rules, suppression markers, and unified block assembly. */
class SectionDifferTest {

    /** One paragraph per category, then a visible word edit. */
    private static final DocumentSection ORIGINAL = section("s1", "Scope",
            "one  two", "Three four", "five, six", "1. seven", "eight nine");
    private static final DocumentSection REVISED = section("s1", "Scope",
            "one two", "three four", "five six", "2. seven", "eight ten");

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void wordEditsAreInline(WordAlgorithm algorithm) {
        UnifiedSection section = diff(
                section("s1", null, "The quick brown fox jumps."),
                section("s1", null, "The quick red fox jumps."), algorithm).section();
        assertThat(render(section.blocks())).isEqualTo("The quick [-brown-]{+red+} fox jumps.");
        assertThat(section.change()).isEqualTo(ChangeType.MODIFIED);
        assertThat(section.diffMode()).isEqualTo(UnifiedSection.DiffMode.WORD);
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void withoutIgnoreEveryCategoryIsVisible(WordAlgorithm algorithm) {
        List<UnifiedBlock> blocks = diff(ORIGINAL, REVISED, algorithm).section().blocks();
        assertThat(blocks).extracting(UnifiedBlock::change).containsOnly(ChangeType.MODIFIED).hasSize(5);
        assertThat(blocks).noneMatch(UnifiedBlock::hasSuppressed);
        assertThat(render(blocks.get(3))).isEqualTo("[-1.-]{+2.+} seven");
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void eachIgnoreSettingSuppressesOnlyItsCategory(WordAlgorithm algorithm) {
        for (IgnoreCategory category : IgnoreCategory.values()) {
            List<UnifiedBlock> blocks = diff(ORIGINAL, REVISED, algorithm, category).section().blocks();
            assertThat(blocks).as(category.name()).hasSize(5);
            for (int i = 0; i < 4; i++) {
                UnifiedBlock block = blocks.get(i);
                if (i == category.ordinal()) {
                    assertThat(block.change()).as("%s suppresses its own fixture", category).isEqualTo(ChangeType.UNCHANGED);
                    assertThat(block.segments()).filteredOn(s -> s.type() == Segment.Type.SUPPRESSED)
                            .singleElement().satisfies(s -> assertThat(s.ignored()).containsExactly(category));
                } else {
                    assertThat(block.change()).as("%s leaves fixture %d visible", category, i).isEqualTo(ChangeType.MODIFIED);
                    assertThat(block.hasSuppressed()).isFalse();
                }
            }
            assertThat(render(blocks.get(4))).isEqualTo("eight [-nine-]{+ten+}");
        }
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void suppressedMarkersKeepBothSidesForDisclosure(WordAlgorithm algorithm) {
        List<UnifiedBlock> blocks = diff(ORIGINAL, REVISED, algorithm, IgnoreCategory.values()).section().blocks();
        assertThat(render(blocks)).isEqualTo(
                "one<~  | ~>two ¶ <~Three|three~> four ¶ five<~, | ~>six ¶ <~1. |2. ~>seven ¶ eight [-nine-]{+ten+}");
        assertThat(blocks.subList(0, 4)).extracting(UnifiedBlock::change).containsOnly(ChangeType.UNCHANGED);
        assertThat(blocks.get(2).segments().get(1).ignored()).containsExactly(IgnoreCategory.PUNCTUATION);
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void agreedCombinationsSuppressOnlyTheirCategories(WordAlgorithm algorithm) {
        UnifiedSection caseAndPunctuation = diff(ORIGINAL, REVISED, algorithm, IgnoreCategory.CASE, IgnoreCategory.PUNCTUATION).section();
        assertThat(caseAndPunctuation.blocks()).extracting(UnifiedBlock::change).containsExactly(
                ChangeType.MODIFIED, ChangeType.UNCHANGED, ChangeType.UNCHANGED, ChangeType.MODIFIED, ChangeType.MODIFIED);

        UnifiedSection whitespaceAndNumbering = diff(ORIGINAL, REVISED, algorithm, IgnoreCategory.WHITESPACE, IgnoreCategory.NUMBERING).section();
        assertThat(whitespaceAndNumbering.blocks()).extracting(UnifiedBlock::change).containsExactly(
                ChangeType.UNCHANGED, ChangeType.MODIFIED, ChangeType.MODIFIED, ChangeType.UNCHANGED, ChangeType.MODIFIED);
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void mixedVisibleAndSuppressedEditsInOneParagraph(WordAlgorithm algorithm) {
        UnifiedSection section = diff(
                section("s1", null, "Hello, World  today"),
                section("s1", null, "hello world tomorrow"),
                algorithm, IgnoreCategory.CASE, IgnoreCategory.PUNCTUATION, IgnoreCategory.WHITESPACE).section();
        UnifiedBlock block = section.blocks().getFirst();
        assertThat(render(block)).isEqualTo("<~Hello, World  |hello world ~>[-today-]{+tomorrow+}");
        assertThat(block.segments().getFirst().ignored())
                .containsExactly(IgnoreCategory.WHITESPACE, IgnoreCategory.CASE, IgnoreCategory.PUNCTUATION);
        assertThat(block.change()).isEqualTo(ChangeType.MODIFIED);
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void ignoredGapsPairBeforeAnInsertionOrDeletion(WordAlgorithm algorithm) {
        assertThat(render(diff(section("s1", null, "a b c"), section("s1", null, "a c"), algorithm, IgnoreCategory.WHITESPACE)
                .section().blocks())).isEqualTo("a [-b -]c");
        assertThat(render(diff(section("s1", null, "a c"), section("s1", null, "a b, c"), algorithm,
                IgnoreCategory.WHITESPACE, IgnoreCategory.PUNCTUATION).section().blocks())).isEqualTo("a {+b, +}c");
        assertThat(render(diff(section("s1", null, "a  c"), section("s1", null, "a b c"), algorithm, IgnoreCategory.WHITESPACE)
                .section().blocks())).isEqualTo("a<~  | ~>{+b +}c");
        assertThat(render(diff(section("s1", null, "five, six"), section("s1", null, "five six"), algorithm, IgnoreCategory.WHITESPACE)
                .section().blocks())).isEqualTo("five[-,-] six");
        assertThat(render(diff(section("s1", null, "five six"), section("s1", null, "five, six"), algorithm, IgnoreCategory.WHITESPACE)
                .section().blocks())).isEqualTo("five{+,+} six");
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void addedRemovedSplitAndMergedParagraphsFormSeparateBlocks(WordAlgorithm algorithm) {
        UnifiedSection added = diff(
                section("s1", null, "First paragraph here.", "Last paragraph here."),
                section("s1", null, "First paragraph here.", "Brand new words.", "Last paragraph here."), algorithm).section();
        assertThat(added.blocks()).extracting(UnifiedBlock::change)
                .containsExactly(ChangeType.UNCHANGED, ChangeType.ADDED, ChangeType.UNCHANGED);
        assertThat(added.blocks().get(1).revisedParagraphId()).isEqualTo("s1.p2");
        assertThat(added.blocks().get(1).originalParagraphId()).isNull();
        assertThat(added.blocks()).noneMatch(UnifiedBlock::coarsened);

        UnifiedSection split = diff(
                section("s1", null, "alpha beta gamma delta"),
                section("s1", null, "alpha beta", "gamma delta"), algorithm).section();
        assertThat(split.blocks()).hasSize(2);
        assertThat(split.blocks()).extracting(UnifiedBlock::originalParagraphId).containsExactly("s1.p1", "s1.p1");
        assertThat(split.blocks()).extracting(UnifiedBlock::revisedParagraphId).containsExactly("s1.p1", "s1.p2");

        UnifiedSection merged = diff(
                section("s1", null, "alpha beta", "gamma delta"),
                section("s1", null, "alpha beta gamma delta"), algorithm).section();
        assertThat(merged.blocks()).extracting(UnifiedBlock::revisedParagraphId).containsExactly("s1.p1", "s1.p1");
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void numberingIgnoreSuppressesAgreedMarkersWithRecoverableText(WordAlgorithm algorithm) {
        DocumentSection a = section("s1", "1.2 Scope",
                "(a) first", "(12) second", "3) third", "iv. fourth", "  > iv) fifth", "(API) reference documentation lists stable details.");
        DocumentSection b = section("s1", "2.1 Scope",
                "(b) first", "(13) second", "4) third", "v. fourth", "  > v) fifth", "(RFC) reference documentation lists stable details.");
        UnifiedSection section = diff(a, b, algorithm, IgnoreCategory.NUMBERING).section();

        assertThat(section.heading().change()).isEqualTo(ChangeType.UNCHANGED);
        assertThat(render(section.heading())).isEqualTo("<~1.2 |2.1 ~>Scope");
        List<UnifiedBlock> blocks = section.blocks();
        assertThat(blocks).hasSize(6);
        assertThat(render(blocks.subList(0, 5))).isEqualTo(
                "<~(a) |(b) ~>first ¶ <~(12) |(13) ~>second ¶ <~3) |4) ~>third ¶ <~iv. |v. ~>fourth ¶   > <~iv) |v) ~>fifth");
        assertThat(blocks.subList(0, 5)).allSatisfy(block -> {
            assertThat(block.change()).isEqualTo(ChangeType.UNCHANGED);
            assertThat(block.segments()).filteredOn(seg -> seg.type() == Segment.Type.SUPPRESSED).singleElement()
                    .satisfies(seg -> assertThat(seg.ignored()).containsExactly(IgnoreCategory.NUMBERING));
        });

        assertApiToRfcIsVisible(blocks.get(5));
        assertThat(section.change()).isEqualTo(ChangeType.MODIFIED);
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void numberingIgnoreLeavesNonMarkersVisible(WordAlgorithm algorithm) {
        DocumentSection a = section("s1", "(iv) Scope",
                "(iv) clause text", "2024. budget line", "- bullet text", "see 1. inside", "(a1) mixed term", "(0) zero item");
        DocumentSection b = section("s1", "(vi) Scope",
                "(vi) clause text", "2025. budget line", "* bullet text", "see 2. inside", "(b2) mixed term", "(00) zero item");
        UnifiedSection section = diff(a, b, algorithm, IgnoreCategory.NUMBERING).section();

        assertThat(render(section.heading())).isEqualTo("([-iv-]{+vi+}) Scope");
        assertThat(render(section.blocks())).isEqualTo(
                "([-iv-]{+vi+}) clause text ¶ [-2024-]{+2025+}. budget line ¶ [---]{+*+} bullet text"
                        + " ¶ see [-1-]{+2+}. inside ¶ ([-a1-]{+b2+}) mixed term ¶ ([-0-]{+00+}) zero item");
        assertThat(section.blocks()).allSatisfy(block -> {
            assertThat(block.change()).isEqualTo(ChangeType.MODIFIED);
            assertThat(block.hasSuppressed()).isFalse();
        });
    }

    /** The report's paragraph: the edit is removed and added content, never a NUMBERING suppression. */
    static void assertApiToRfcIsVisible(UnifiedBlock block) {
        assertThat(render(block)).isEqualTo("([-API-]{+RFC+}) reference documentation lists stable details.");
        assertThat(block.change()).isEqualTo(ChangeType.MODIFIED);
        assertThat(block.segments()).noneMatch(seg -> seg.type() == Segment.Type.SUPPRESSED);
        assertThat(block.segments()).filteredOn(seg -> seg.type() == Segment.Type.REMOVED).extracting(Segment::text)
                .containsExactly("API");
        assertThat(block.segments()).filteredOn(seg -> seg.type() == Segment.Type.ADDED).extracting(Segment::text)
                .containsExactly("RFC");
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void headingNumberingAndLevelChanges(WordAlgorithm algorithm) {
        DocumentSection a = section("s1", 2, "1.2 Project Scope", "Body text.");
        DocumentSection renumbered = section("s1", 2, "2.1 Project Scope", "Body text.");
        assertThat(render(diff(a, renumbered, algorithm).section().heading())).isEqualTo("[-1.2-]{+2.1+} Project Scope");

        UnifiedSection ignored = diff(a, renumbered, algorithm, IgnoreCategory.NUMBERING).section();
        assertThat(ignored.heading().change()).isEqualTo(ChangeType.UNCHANGED);
        assertThat(render(ignored.heading())).isEqualTo("<~1.2 |2.1 ~>Project Scope");
        assertThat(ignored.change()).isEqualTo(ChangeType.UNCHANGED);

        UnifiedSection relevelled = diff(a, section("s1", 3, "1.2 Project Scope", "Body text."), algorithm).section();
        assertThat(relevelled.heading().change()).isEqualTo(ChangeType.MODIFIED);
        assertThat(relevelled.change()).isEqualTo(ChangeType.MODIFIED);
        assertThat(relevelled.originalLevel()).isEqualTo(2);
        assertThat(relevelled.revisedLevel()).isEqualTo(3);

        UnifiedSection lost = diff(a, section("s1", null, "Body text."), algorithm).section();
        assertThat(lost.heading().change()).isEqualTo(ChangeType.REMOVED);
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void emptyHeadingLevelEditIsAModifiedHeadingBlock(WordAlgorithm algorithm) {
        String body = "Body text stays the same.";
        DocumentSection h1 = section("s1", 1, null, body);
        DocumentSection h2 = section("s1", 2, null, body);
        for (IgnoreCategory[] ignore : List.of(
                new IgnoreCategory[0], new IgnoreCategory[] {IgnoreCategory.NUMBERING}, IgnoreCategory.values())) {
            UnifiedSection section = diff(h1, h2, algorithm, ignore).section();
            assertThat(section.originalLevel()).isEqualTo(1);
            assertThat(section.revisedLevel()).isEqualTo(2);
            assertThat(section.change()).isEqualTo(ChangeType.MODIFIED);
            UnifiedBlock heading = section.heading();
            assertThat(heading.id()).isEqualTo("u1.h");
            assertThat(heading.kind()).isEqualTo(UnifiedBlock.Kind.HEADING);
            assertThat(heading.change()).isEqualTo(ChangeType.MODIFIED);
            assertThat(heading.coarsened()).isFalse();
            assertThat(heading.segments()).isEmpty();
            assertThat(section.blocks()).singleElement().satisfies(block -> {
                assertThat(block.change()).isEqualTo(ChangeType.UNCHANGED);
                assertThat(render(block)).isEqualTo(body);
            });
        }

        // Equal levels, or a side without a heading line, are not a level edit.
        for (DocumentSection other : List.of(section("s1", 1, null, body), section("s1", 0, null, body))) {
            UnifiedSection same = diff(h1, other, algorithm, IgnoreCategory.NUMBERING).section();
            assertThat(same.heading()).isNull();
            assertThat(same.change()).isEqualTo(ChangeType.UNCHANGED);
            assertThat(same.blocks()).extracting(UnifiedBlock::change).containsOnly(ChangeType.UNCHANGED);
        }

        // Non-empty headings keep their word diff alongside a level edit.
        UnifiedSection textAndLevel = diff(section("s1", 1, "Alpha scope", body), section("s1", 2, "Beta scope", body), algorithm)
                .section();
        assertThat(render(textAndLevel.heading())).isEqualTo("[-Alpha-]{+Beta+} scope");
        assertThat(textAndLevel.change()).isEqualTo(ChangeType.MODIFIED);
    }

    @ParameterizedTest
    @EnumSource(WordAlgorithm.class)
    void unifiedSectionReproducesBothSidesUnderEveryIgnoreCombination(WordAlgorithm algorithm) {
        Random random = new Random(3);
        String[] words = {"Alpha", "alpha", "beta", "Beta", "1.", "2)", "(a)", "gamma", "delta,", "x", "4.2", "don't", "C++"};
        String[] spaces = {" ", "  ", "\n", " ", " "};
        for (int round = 0; round < 40; round++) {
            DocumentSection a = randomSection(random, words, spaces);
            DocumentSection b = randomSection(random, words, spaces);
            for (int mask = 0; mask < 16; mask++) {
                EnumSet<IgnoreCategory> ignore = EnumSet.noneOf(IgnoreCategory.class);
                for (IgnoreCategory category : IgnoreCategory.values()) {
                    if ((mask & (1 << category.ordinal())) != 0) {
                        ignore.add(category);
                    }
                }
                diff(a, b, algorithm, ignore.toArray(IgnoreCategory[]::new)); // asserts reconstruction
            }
        }
    }

    private static DocumentSection randomSection(Random random, String[] words, String[] spaces) {
        int paragraphs = 1 + random.nextInt(4);
        List<String> texts = new ArrayList<>();
        for (int p = 0; p < paragraphs; p++) {
            StringBuilder text = new StringBuilder(words[random.nextInt(words.length)]);
            for (int w = random.nextInt(8); w > 0; w--) {
                text.append(spaces[random.nextInt(spaces.length)]).append(words[random.nextInt(words.length)]);
            }
            texts.add(text.toString());
        }
        return section("s1", random.nextBoolean() ? "1. Heading" : "2) heading", texts.toArray(String[]::new));
    }
}

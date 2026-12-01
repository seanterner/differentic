package com.arthenica.differentic.document;

import static com.arthenica.differentic.fixtures.DocumentFixtures.bytes;
import static com.arthenica.differentic.fixtures.DocumentFixtures.resource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.arthenica.differentic.document.ExtractionWarning.Code;
import com.arthenica.differentic.fixtures.DocumentFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DocumentParserTest {

    private final DocumentParser parser = new DocumentParser();

    @Test
    void markdownHeadingsDivideSectionsAndKeepOriginalParagraphText() throws Exception {
        ParsedDocument doc = parser.parse(DocumentFormat.MARKDOWN, resource("markdown-sections.md"));

        assertThat(doc.format()).isEqualTo(DocumentFormat.MARKDOWN);
        assertThat(doc.sections()).extracting(DocumentSection::id).containsExactly("s1", "s2", "s3", "s4", "s5", "s6");

        DocumentSection preamble = doc.sections().get(0);
        assertSection(preamble, 0, null, null, "Intro paragraph before any heading.");

        assertSection(
                doc.sections().get(1),
                1,
                "1. Overview",
                "# 1. Overview",
                "The **overview** explains C++ usage at 5% overhead.\nIt continues on a second line.");

        // Inline markup is removed from heading text; list items are separate paragraphs; a '#' inside
        // a fenced code block is content.
        assertSection(
                doc.sections().get(2),
                2,
                "Scope: limits",
                "## `Scope`: *limits*",
                "- First item",
                "- Second item\n  continued\n    - nested item",
                "```text\n# not a heading\n```");

        assertSection(
                doc.sections().get(3),
                1,
                "Setext Heading",
                "Setext Heading\n==============",
                "> A quoted paragraph\n> spanning two lines.");

        assertSection(doc.sections().get(4), 3, "Empty Section", "### Empty Section");
        assertSection(doc.sections().get(5), 1, null, "#", "Trailing paragraph under the empty heading.");

        assertThat(doc.warnings())
                .containsExactly(new ExtractionWarning(Code.EMPTY_SECTION, "s5"), new ExtractionWarning(Code.EMPTY_HEADING, "s6"));
        assertThat(doc.sections().get(2).paragraphs())
                .extracting(DocumentParagraph::id)
                .containsExactly("s3.p1", "s3.p2", "s3.p3");
    }

    @Test
    void headingFreeMarkdownIsOneSectionWithoutHeading() throws Exception {
        ParsedDocument doc = parser.parse(DocumentFormat.MARKDOWN, resource("markdown-heading-free.md"));

        assertThat(doc.sections()).hasSize(1);
        assertSection(
                doc.sections().getFirst(),
                0,
                null,
                null,
                "First paragraph with *emphasis*.",
                "1. numbered item",
                "2. second item",
                "Closing paragraph.");
        assertThat(doc.warnings()).containsExactly(new ExtractionWarning(Code.NO_HEADINGS, null));
    }

    @Test
    void plainTextHashLinesStartSectionsUntilTheNextHashLine() throws Exception {
        ParsedDocument doc = parser.parse(DocumentFormat.TEXT, resource("text-sections.txt"));

        assertThat(doc.format()).isEqualTo(DocumentFormat.TEXT);
        assertThat(doc.sections()).hasSize(5);
        assertSection(doc.sections().get(0), 0, null, null, "Preamble line one\npreamble line two");
        // A '#' that is not the first character is text; indentation and inner spacing are kept.
        assertSection(
                doc.sections().get(1),
                1,
                "Introduction",
                "# Introduction",
                "Intro paragraph.\n # indented hash is text",
                "  Indented paragraph keeps   its spacing.");
        // No space is needed after the markers; the level is the number of '#'.
        assertSection(doc.sections().get(2), 2, "1.2 Scope", "##1.2 Scope", "Scope text.");
        assertSection(doc.sections().get(3), 1, null, "#", "Body under empty heading.");
        assertSection(doc.sections().get(4), 3, "Final", "### Final");

        assertThat(doc.warnings())
                .containsExactly(new ExtractionWarning(Code.EMPTY_HEADING, "s4"), new ExtractionWarning(Code.EMPTY_SECTION, "s5"));
    }

    @Test
    void headingFreePlainTextIsOneSectionWithoutHeading() throws Exception {
        ParsedDocument doc = parser.parse(DocumentFormat.TEXT, resource("text-heading-free.txt"));

        assertThat(doc.sections()).hasSize(1);
        assertSection(doc.sections().getFirst(), 0, null, null, "Just text.\nMore text.", "Second paragraph.");
        assertThat(doc.warnings()).containsExactly(new ExtractionWarning(Code.NO_HEADINGS, null));
    }

    @Test
    void stripsBomAndNormalisesLineEndings() throws Exception {
        ParsedDocument doc = parser.parse(DocumentFormat.TEXT, DocumentFixtures.bomCrlfText());

        assertThat(doc.sections()).hasSize(1);
        assertSection(doc.sections().getFirst(), 1, "Title", "# Title", "Body line", "Next\nline");
        assertThat(doc.warnings()).isEmpty();
    }

    @Test
    void documentWithOnlyHeadingsHasEmptySections() throws Exception {
        ParsedDocument doc = parser.parse(DocumentFormat.MARKDOWN, bytes("# A\n## B\n"));

        assertThat(doc.sections()).extracting(DocumentSection::heading).containsExactly("A", "B");
        assertThat(doc.warnings())
                .containsExactly(new ExtractionWarning(Code.EMPTY_SECTION, "s1"), new ExtractionWarning(Code.EMPTY_SECTION, "s2"));
    }

    @Test
    void markdownRequiresCommonMarkHeadingSyntax() throws Exception {
        // In Markdown '#hashtag' is not an ATX heading; in plain text it is.
        assertThat(parser.parse(DocumentFormat.MARKDOWN, bytes("#hashtag\n")).sections().getFirst().hasHeading()).isFalse();
        assertThat(parser.parse(DocumentFormat.TEXT, bytes("#hashtag\n")).sections().getFirst().heading()).isEqualTo("hashtag");
    }

    @ParameterizedTest
    @CsvSource({
        "empty.txt, EMPTY",
        "whitespace-only.md, EMPTY",
        "bom-only.txt, EMPTY",
        "invalid-utf8.txt, MALFORMED",
        "truncated-utf8.md, MALFORMED",
        "overlong-utf8.txt, MALFORMED",
        "nul-byte.txt, MALFORMED"
    })
    void rejectsEmptyAndMalformedInput(String fixture, DocumentRejectedException.Reason reason) {
        byte[] bytes = DocumentFixtures.all().stream()
                .filter(f -> f.fileName().equals(fixture))
                .findFirst()
                .orElseThrow()
                .bytes();
        for (DocumentFormat format : DocumentFormat.values()) {
            assertThatThrownBy(() -> parser.parse(format, bytes))
                    .isInstanceOf(DocumentRejectedException.class)
                    .satisfies(e -> assertThat(((DocumentRejectedException) e).reason()).isEqualTo(reason))
                    // Messages are client-visible and must not echo content.
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("before", "after", "ok "));
        }
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "null",
            value = {
                "a.md, MARKDOWN",
                "a.MD, MARKDOWN",
                "a.Markdown, MARKDOWN",
                "a.txt, TEXT",
                "archive.tar.TXT, TEXT",
                "a.docx, null",
                "a.pdf, null",
                "README, null",
                "trailing., null",
                ".txt, TEXT",
                "null, null"
            })
    void formatComesFromTheExtension(String fileName, DocumentFormat expected) {
        assertThat(DocumentFormat.fromFileName(fileName)).isEqualTo(java.util.Optional.ofNullable(expected));
    }

    @Test
    void estimatedBytesFollowTheAgreedWeightFormula() throws Exception {
        ParsedDocument doc = parser.parse(DocumentFormat.TEXT, bytes("# Ab\ncd\n\nefg\n"));
        // 256 per document + 64 per section + 2 x (heading "Ab" 2 + source "# Ab" 4)
        // + 64 per paragraph x 2 + 2 x ("cd" 2 + "efg" 3)
        assertThat(doc.estimatedBytes()).isEqualTo(256 + 64 + 2 * 6 + 2 * 64 + 2 * 5);
        assertThat(doc.paragraphCount()).isEqualTo(2);
    }

    private static void assertSection(
            DocumentSection section, int level, String heading, String headingSource, String... paragraphs) {
        assertThat(section.level()).as("level of %s", section.id()).isEqualTo(level);
        assertThat(section.heading()).as("heading of %s", section.id()).isEqualTo(heading);
        assertThat(section.headingSource()).as("heading source of %s", section.id()).isEqualTo(headingSource);
        assertThat(section.paragraphs())
                .as("paragraphs of %s", section.id())
                .extracting(DocumentParagraph::text)
                .containsExactlyElementsOf(List.of(paragraphs));
    }
}

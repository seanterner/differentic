package com.arthenica.differentic.document;

import java.util.Arrays;
import java.util.List;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.ListBlock;
import org.commonmark.node.Node;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

/**
 * Markdown extraction with CommonMark core. ATX and setext headings start sections. Every other
 * top-level block is one paragraph, except that a top-level list contributes one paragraph per item.
 * Paragraph text is the block's original source lines.
 */
final class MarkdownExtractor {

    private static final Parser PARSER =
            Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build();

    private MarkdownExtractor() {}

    static ParsedDocument extract(String text) throws DocumentRejectedException {
        String[] lines = text.split("\n", -1);
        Node document = PARSER.parse(text);
        SectionAccumulator sections = new SectionAccumulator();
        for (Node block = document.getFirstChild(); block != null; block = block.getNext()) {
            if (block instanceof Heading heading) {
                sections.startHeading(heading.getLevel(), plainText(heading), source(heading, lines));
            } else if (block instanceof ListBlock) {
                for (Node item = block.getFirstChild(); item != null; item = item.getNext()) {
                    sections.addParagraph(source(item, lines));
                }
            } else {
                sections.addParagraph(source(block, lines));
            }
        }
        return sections.finish(DocumentFormat.MARKDOWN);
    }

    /** The full original lines spanned by a block, without leading or trailing blank lines. */
    private static String source(Node node, String[] lines) {
        List<SourceSpan> spans = node.getSourceSpans();
        if (spans.isEmpty()) {
            return "";
        }
        int first = spans.getFirst().getLineIndex();
        int last = spans.getLast().getLineIndex();
        return SectionAccumulator.trimBlankLines(String.join("\n", Arrays.asList(lines).subList(first, last + 1)));
    }

    /** Heading text with inline markup removed and line breaks turned into spaces. */
    private static String plainText(Heading heading) {
        StringBuilder text = new StringBuilder();
        heading.accept(new AbstractVisitor() {
            @Override
            public void visit(Text node) {
                text.append(node.getLiteral());
            }

            @Override
            public void visit(Code node) {
                text.append(node.getLiteral());
            }

            @Override
            public void visit(SoftLineBreak node) {
                text.append(' ');
            }

            @Override
            public void visit(HardLineBreak node) {
                text.append(' ');
            }
        });
        return text.toString();
    }
}

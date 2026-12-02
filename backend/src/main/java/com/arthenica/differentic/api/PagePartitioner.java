package com.arthenica.differentic.api;

import com.arthenica.differentic.api.PagedComparison.Anchor;
import com.arthenica.differentic.api.PagedComparison.Item;
import com.arthenica.differentic.api.PagedComparison.Page;
import com.arthenica.differentic.api.PagedComparison.Section;
import com.arthenica.differentic.api.PagedComparison.Summary;
import com.arthenica.differentic.compare.ComparisonResult;
import com.arthenica.differentic.diff.ChangeType;
import com.arthenica.differentic.diff.Segment;
import com.arthenica.differentic.diff.UnifiedBlock;
import com.arthenica.differentic.diff.UnifiedSection;
import com.arthenica.differentic.upload.FileIdGenerator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.SerializationFeature;

/** Request-local builder. Final pages and navigation tokens are encoded before publishing the result. */
final class PagePartitioner {
    // Reserve the maximum digit widths and both 128-bit base64url tokens, including on the end pages.
    private static final String TOKEN = "x".repeat(22);
    private static final FileIdGenerator CURSORS = new FileIdGenerator();
    private final ObjectWriter json;
    private final int maxBytes;
    private final int maxItems;
    private final int headerBytes;

    private final List<List<Section>> pages = new ArrayList<>();
    private List<Section> page = new ArrayList<>();
    private int bytes;
    private int count;
    private String label;
    private int metadataBytes;
    private List<Item> items;
    private boolean continued;
    private Anchor anchor;
    private int initialIndex;

    PagePartitioner(ObjectMapper json, PagingProperties properties) {
        this.json = json.writer().without(SerializationFeature.INDENT_OUTPUT);
        maxBytes = Math.toIntExact(properties.maxBytes().toBytes());
        maxItems = properties.maxItems();
        headerBytes = this.json.writeValueAsBytes(new Page(Integer.MAX_VALUE, Integer.MAX_VALUE, TOKEN, TOKEN, List.of())).length;
        bytes = headerBytes;
    }

    PagedSnapshot build(ComparisonResult result) {
        int modified = 0, added = 0, removed = 0, moved = 0, ignored = 0, coarsened = 0;
        for (UnifiedSection section : result.diff().sections()) {
            switch (section.change()) {
                case MODIFIED -> modified++;
                case ADDED -> added++;
                case REMOVED -> removed++;
                case UNCHANGED -> { }
            }
            if (section.moved()) moved++;
            label = label(section);
            metadataBytes = json.writeValueAsBytes(metadata(section, false, false, List.of())).length;
            // On a tiny page, an escaped heading label can consume the space needed for source IDs
            // and a single two-sided suppressed fragment. Its full heading is still in the stream.
            if (maxBytes - headerBytes - metadataBytes < 512 && !label.equals(section.id())) {
                label = section.id();
                metadataBytes = json.writeValueAsBytes(metadata(section, false, false, List.of())).length;
            }
            continued = false;
            items = null;
            if (section.heading() == null && section.blocks().isEmpty()) {
                add(section, null, 0);
            } else {
                if (section.heading() != null) {
                    UnifiedBlock heading = section.heading();
                    ignored += emit(section, heading);
                    if (heading.coarsened()) coarsened++;
                }
                for (UnifiedBlock block : section.blocks()) {
                    ignored += emit(section, block);
                    if (block.coarsened()) coarsened++;
                }
            }
            page.add(metadata(section, continued, false, items));
        }
        pages.add(page);
        Summary summary = new Summary(modified, added, removed, moved, ignored, coarsened);
        return encode(result, summary);
    }

    private int emit(UnifiedSection section, UnifiedBlock block) {
        int budget = maxBytes - headerBytes - metadataBytes;
        new BlockParts(json, block, budget, (item, size) -> add(section, item, size)).emit();
        int ignored = 0;
        for (Segment segment : block.segments()) if (segment.type() == Segment.Type.SUPPRESSED) ignored++;
        return ignored;
    }

    private void add(UnifiedSection section, Item item, int size) {
        int overhead = items == null ? metadataBytes + (page.isEmpty() ? 0 : 1) : (items.isEmpty() ? 0 : 1);
        if (count == maxItems || (long) bytes + overhead + size > maxBytes) {
            if (items != null) {
                page.add(metadata(section, continued, true, items));
                continued = true;
            }
            pages.add(page);
            page = new ArrayList<>();
            items = null;
            count = 0;
            bytes = headerBytes;
            overhead = metadataBytes;
        }
        if (items == null) items = new ArrayList<>();
        if (item != null) items.add(item);
        bytes += overhead + size;
        count++;
        if (anchor == null) {
            if ((section.moved() && section.change() == ChangeType.UNCHANGED)
                    || (item == null && section.change() != ChangeType.UNCHANGED)) {
                anchor = new Anchor(section.id(), null, 0);
            } else if (item != null && visible(section, item)) {
                anchor = new Anchor(section.id(), item.id(), item.partIndex());
            }
            if (anchor != null) initialIndex = pages.size();
        }
    }

    private static boolean visible(UnifiedSection section, Item item) {
        if (item.change() == ChangeType.UNCHANGED) return false;
        if (item.kind() == UnifiedBlock.Kind.HEADING && !Objects.equals(section.originalLevel(), section.revisedLevel())) {
            return true;
        }
        if (item.change() == ChangeType.ADDED || item.change() == ChangeType.REMOVED) return true;
        return item.segments().stream().anyMatch(s -> s.type() == Segment.Type.ADDED || s.type() == Segment.Type.REMOVED);
    }

    private Section metadata(UnifiedSection s, boolean before, boolean after, List<Item> content) {
        return new Section(s.id(), s.change(), s.moved(), s.diffMode(), s.originalSectionId(), s.originalIndex(),
                s.originalLevel(), s.revisedSectionId(), s.revisedIndex(), s.revisedLevel(), label, before, after, content);
    }

    /** Read just a bounded heading prefix. A deleted section uses its original heading. */
    private static String label(UnifiedSection section) {
        StringBuilder text = new StringBuilder();
        if (section.heading() != null) {
            for (Segment segment : section.heading().segments()) {
                String side = section.change() == ChangeType.REMOVED ? segment.originalSide() : segment.revisedSide();
                int take = Math.min(40 - text.length(), side.length());
                if (take < side.length() && take > 0 && Character.isHighSurrogate(side.charAt(take - 1))) take--;
                text.append(side, 0, take);
                if (take < side.length() || text.length() == 40) break;
            }
        }
        return text.isEmpty() ? section.id() : text.toString();
    }

    private PagedSnapshot encode(ComparisonResult result, Summary summary) {
        List<String> tokens = new ArrayList<>(pages.size());
        Map<String, Integer> positions = new HashMap<>();
        for (int i = 0; i < pages.size(); i++) {
            String token = CURSORS.next();
            tokens.add(token);
            positions.put(token, i);
        }
        byte[] initial = null;
        List<byte[]> encoded = new ArrayList<>(pages.size());
        for (int i = 0; i < pages.size(); i++) {
            Page rendered = new Page(i + 1, pages.size(), i == 0 ? null : tokens.get(i - 1),
                    i + 1 == pages.size() ? null : tokens.get(i + 1), pages.get(i));
            byte[] body = json.writeValueAsBytes(rendered);
            if (body.length > maxBytes) throw new IllegalStateException("Encoded page exceeded its byte budget");
            encoded.add(body);
            if (i == initialIndex) {
                initial = json.writeValueAsBytes(new PagedComparison(result.comparisonId(), result.oldFileId(),
                        result.newFileId(), result.diff().algorithm(), IgnoreOptions.from(result.diff().ignore()),
                        summary, anchor, rendered));
            }
        }
        return new PagedSnapshot(result.comparisonId(), initial, encoded, positions);
    }
}

package com.arthenica.differentic.api;

import java.util.List;
import java.util.Map;

/** Only encoded responses and their cursor index survive publication. */
record PagedSnapshot(String id, byte[] initial, List<byte[]> pages, Map<String, Integer> positions) {
    PagedSnapshot {
        pages = List.copyOf(pages);
        positions = Map.copyOf(positions);
    }

    byte[] page(String cursor) {
        if (cursor == null) return pages.getFirst();
        Integer index = positions.get(cursor);
        if (index == null) {
            throw new ComparisonRejectedException(ComparisonErrorCode.INVALID_PAGE_CURSOR, "The page cursor is invalid");
        }
        return pages.get(index);
    }

    long weight() {
        // Two byte-array/list slots per page plus token strings, map slots and boxed indexes.
        long bytes = 256L + id.length() * 2L + initial.length;
        for (byte[] page : pages) bytes += page.length + 160L;
        return bytes;
    }
}

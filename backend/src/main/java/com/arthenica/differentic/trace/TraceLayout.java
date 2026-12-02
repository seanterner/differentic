package com.arthenica.differentic.trace;

import java.nio.file.Path;

/** Directory layout under the trace root. */
final class TraceLayout {

    static final String LOCK_FILE = "compaction.lock";
    static final String PENDING_DIR = "compaction-pending";
    static final String PENDING_SUFFIX = ".rebuild";

    private TraceLayout() {}

    static Path rawDir(Path root) {
        return root.resolve("raw");
    }

    static Path parquetDir(Path root) {
        return root.resolve("parquet");
    }

    static Path lockFile(Path root) {
        return root.resolve(LOCK_FILE);
    }

    /** Durable rebuild markers, kept apart from Parquet output and its temporary-file cleanup. */
    static Path pendingDir(Path root) {
        return root.resolve(PENDING_DIR);
    }

    static Path pendingMarker(Path root, String segmentName) {
        return pendingDir(root).resolve(segmentName + PENDING_SUFFIX);
    }
}

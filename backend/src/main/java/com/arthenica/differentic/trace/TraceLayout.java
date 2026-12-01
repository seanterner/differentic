package com.arthenica.differentic.trace;

import java.nio.file.Path;

/** Directory layout under the trace root. */
final class TraceLayout {

    static final String LOCK_FILE = "compaction.lock";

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
}

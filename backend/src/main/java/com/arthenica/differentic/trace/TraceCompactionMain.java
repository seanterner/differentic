package com.arthenica.differentic.trace;

import java.nio.file.Path;

/**
 * On-demand compaction: {@code TraceCompactionMain <trace-root> [--force]}.
 * Exit codes: 0 success, 1 a segment failed, 2 another compactor holds the lock, 64 usage error.
 */
public final class TraceCompactionMain {

    private TraceCompactionMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2 || (args.length == 2 && !"--force".equals(args[1]))) {
            System.err.println("usage: TraceCompactionMain <trace-root> [--force]");
            System.exit(64);
        }
        Path root = Path.of(args[0]);
        TraceCompactor.CompactionRun run = new TraceCompactor().compact(root, args.length == 2);
        if (run.busy()) {
            System.err.println("Another compactor holds " + TraceLayout.lockFile(root));
            System.exit(2);
        }
        for (TraceCompactor.SegmentReport report : run.segments()) {
            System.out.printf("%s %s raw_lines=%d events=%d malformed=%d duplicates=%d%s%n",
                    report.status(), report.segment(), report.rawLines(), report.eventsWritten(),
                    report.malformedLines(), report.duplicatesDropped(),
                    report.error() == null ? "" : " error=" + report.error());
        }
        System.exit(run.hasFailures() ? 1 : 0);
    }
}

package com.arthenica.differentic.trace;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * Appends trace events as JSONL to rotating raw segments.
 *
 * <p>Each JVM run has one {@code writer_run_id}; {@code seq} starts at 1 and is assigned under the
 * append lock, so file order equals sequence order. The active segment is {@code <name>.jsonl.open}
 * and is sealed to {@code <name>.jsonl} on rotation, after a failed write, and on close. Writes
 * fail open: I/O and serialization failures are logged and counted, and the sequence number of a
 * dropped event is not reused.
 */
public final class JsonlTraceWriter implements TraceRecorder, AutoCloseable {

    static final String SEALED_SUFFIX = ".jsonl";
    static final String OPEN_SUFFIX = ".jsonl.open";

    private static final Logger log = LoggerFactory.getLogger(JsonlTraceWriter.class);
    private static final DateTimeFormatter SEGMENT_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private final Path rawDir;
    private final long segmentMaxBytes;
    private final Clock clock;
    private final TraceVersions versions;
    private final SegmentSink.Factory sinkFactory;
    private final Consumer<Path> sealedListener;
    private final JsonMapper mapper;
    private final String runId = UUID.randomUUID().toString();

    private long nextSeq = 1;
    private int segmentNumber;
    private Path openPath;
    private SegmentSink sink;
    private long segmentBytes;
    private LocalDate segmentDate;
    private boolean closed;

    private long appendedCount;
    private long failedCount;
    private long failedSinceLastSuccess;

    public JsonlTraceWriter(
            Path traceRoot, long segmentMaxBytes, Clock clock, TraceVersions versions, Consumer<Path> sealedListener) {
        this(traceRoot, segmentMaxBytes, clock, versions, sealedListener, SegmentSink::openFile);
    }

    JsonlTraceWriter(
            Path traceRoot,
            long segmentMaxBytes,
            Clock clock,
            TraceVersions versions,
            Consumer<Path> sealedListener,
            SegmentSink.Factory sinkFactory) {
        if (segmentMaxBytes <= 0) {
            throw new IllegalArgumentException("segmentMaxBytes must be positive");
        }
        this.rawDir = TraceLayout.rawDir(traceRoot);
        this.segmentMaxBytes = segmentMaxBytes;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.sealedListener = sealedListener != null ? sealedListener : path -> {};
        this.sinkFactory = Objects.requireNonNull(sinkFactory, "sinkFactory");
        this.mapper = JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        sealStaleSegments();
    }

    public String runId() {
        return runId;
    }

    @Override
    public void append(TraceEventType type, TraceKey key, TracePayload payload) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(payload, "payload");
        if (type.keyKind() != key.kind()) {
            throw new IllegalArgumentException(
                    type.wireName() + " must be keyed by " + type.keyKind() + " but was keyed by " + key.kind());
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        synchronized (this) {
            if (closed) {
                recordFailure(type, nextSeq++, new IllegalStateException("trace writer is closed"));
                return;
            }
            long seq = nextSeq++;
            byte[] line;
            try {
                line = serialize(type, key, payload, now, seq);
            } catch (RuntimeException e) {
                recordFailure(type, seq, e);
                return;
            }
            try {
                prepareSegment(now, line.length);
                sink.write(ByteBuffer.wrap(line));
                segmentBytes += line.length;
                recordSuccess();
            } catch (IOException | RuntimeException e) {
                recordFailure(type, seq, e);
                // Seal what was written so partial bytes can only appear at a segment tail.
                sealCurrent();
            }
        }
    }

    public synchronized TraceWriterStats stats() {
        return new TraceWriterStats(appendedCount, failedCount, nextSeq - 1);
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            sealCurrent();
        }
    }

    private byte[] serialize(TraceEventType type, TraceKey key, TracePayload payload, Instant now, long seq) {
        TraceEnvelope envelope = new TraceEnvelope(
                UUID.randomUUID().toString(),
                type.wireName(),
                type.schemaVersion(),
                DateTimeFormatter.ISO_INSTANT.format(now),
                runId,
                seq,
                versions.engineVersion(),
                versions.configVersion(),
                key.kind() == TraceKey.Kind.FILE ? key.id() : null,
                key.kind() == TraceKey.Kind.COMPARISON ? key.id() : null,
                payload);
        byte[] json = mapper.writeValueAsBytes(envelope);
        byte[] line = new byte[json.length + 1];
        System.arraycopy(json, 0, line, 0, json.length);
        line[json.length] = '\n';
        return line;
    }

    private void prepareSegment(Instant now, int recordLength) throws IOException {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        if (sink != null
                && (!today.equals(segmentDate) || (segmentBytes > 0 && segmentBytes + recordLength > segmentMaxBytes))) {
            sealCurrent();
        }
        if (sink == null) {
            Files.createDirectories(rawDir);
            segmentNumber++;
            String name = "events-%s-%s-%05d".formatted(SEGMENT_TIME.format(now), runId, segmentNumber);
            Path path = rawDir.resolve(name + OPEN_SUFFIX);
            sink = sinkFactory.open(path);
            openPath = path;
            segmentBytes = 0;
            segmentDate = today;
        }
    }

    /** Syncs, closes, and renames the open segment; never throws. */
    private void sealCurrent() {
        if (openPath == null) {
            return;
        }
        Path open = openPath;
        SegmentSink current = sink;
        openPath = null;
        sink = null;
        if (current != null) {
            try {
                current.sync();
            } catch (IOException | RuntimeException e) {
                log.warn("Could not sync trace segment {}", open, e);
            }
            try {
                current.close();
            } catch (IOException | RuntimeException e) {
                log.warn("Could not close trace segment {}", open, e);
            }
        }
        Path sealed = seal(open);
        if (sealed != null) {
            notifySealed(sealed);
        }
    }

    private void sealStaleSegments() {
        if (!Files.isDirectory(rawDir)) {
            return;
        }
        try (DirectoryStream<Path> stale = Files.newDirectoryStream(rawDir, "*" + OPEN_SUFFIX)) {
            for (Path open : stale) {
                if (seal(open) != null) {
                    log.info("Sealed trace segment {} left open by an earlier run", open.getFileName());
                }
            }
        } catch (IOException e) {
            log.error("Could not scan {} for unsealed trace segments", rawDir, e);
        }
    }

    private static Path seal(Path open) {
        if (!Files.exists(open)) {
            return null;
        }
        String name = open.getFileName().toString();
        Path sealed = open.resolveSibling(name.substring(0, name.length() - OPEN_SUFFIX.length()) + SEALED_SUFFIX);
        try {
            return Files.move(open, sealed, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.error("Could not seal trace segment {}; it will be sealed at the next startup", open, e);
            return null;
        }
    }

    private void notifySealed(Path sealed) {
        try {
            sealedListener.accept(sealed);
        } catch (RuntimeException e) {
            log.warn("Trace segment listener failed for {}", sealed, e);
        }
    }

    private void recordSuccess() {
        appendedCount++;
        if (failedSinceLastSuccess > 0) {
            log.warn("Trace writing recovered after dropping {} event(s)", failedSinceLastSuccess);
            failedSinceLastSuccess = 0;
        }
    }

    private void recordFailure(TraceEventType type, long seq, Exception cause) {
        failedCount++;
        if (failedSinceLastSuccess++ == 0) {
            log.error("Dropped trace event {} (seq {}); the request continues without it", type.wireName(), seq, cause);
        }
    }
}

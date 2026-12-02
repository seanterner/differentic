package com.arthenica.differentic.upload;

import static com.arthenica.differentic.fixtures.DocumentFixtures.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.arthenica.differentic.metrics.ReviewMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.arthenica.differentic.document.DocumentParser;
import com.arthenica.differentic.fixtures.DocumentFixtures;
import com.arthenica.differentic.fixtures.DocumentFixtures.Fixture;
import com.arthenica.differentic.fixtures.DocumentFixtures.Outcome;
import com.arthenica.differentic.trace.JsonlTraceWriter;
import com.arthenica.differentic.trace.TraceVersions;
import com.github.benmanes.caffeine.cache.Ticker;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DocumentUploadServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SESSION = "session-a";

    @TempDir
    Path traceRoot;

    private JsonlTraceWriter trace;
    private ParsedDocumentCache cache;
    private DocumentUploadService service;

    @BeforeEach
    void setUp() {
        trace = new JsonlTraceWriter(
                traceRoot, 1 << 20, Clock.systemUTC(), new TraceVersions("0.1.0-test", "cfg-0123456789abcdef"), null);
        cache = new ParsedDocumentCache(Duration.ofMinutes(30), 256L << 20, Ticker.systemTicker());
        service = new DocumentUploadService(
                new DocumentParser(),
                cache,
                trace,
                new FileIdGenerator(),
                new UploadProperties(DataSize.ofMegabytes(5), new UploadProperties.Cache(Duration.ofMinutes(30), DataSize.ofMegabytes(256))),
                new ReviewMetrics(new SimpleMeterRegistry()));
    }

    @AfterEach
    void tearDown() {
        trace.close();
    }

    static Stream<Fixture> fixtures() {
        return DocumentFixtures.all().stream();
    }

    /** Every agreed fixture maps to its agreed outcome; rejected inputs leave no ID, entry, or event. */
    @ParameterizedTest
    @MethodSource("fixtures")
    void fixtureProducesItsAgreedOutcome(Fixture fixture) throws IOException {
        if (fixture.outcome() == Outcome.ACCEPTED) {
            UploadResult result = upload(fixture.fileName(), fixture.bytes());
            assertThat(result.document().sections()).isNotEmpty();
            assertThat(cache.find(SESSION, result.fileId())).isPresent();
            assertThat(fileRegisteredEvents()).hasSize(1);
        } else {
            assertThatThrownBy(() -> upload(fixture.fileName(), fixture.bytes()))
                    .isInstanceOf(UploadRejectedException.class)
                    .extracting(e -> ((UploadRejectedException) e).code().name())
                    .isEqualTo(fixture.outcome().name());
            assertThat(cache.size()).isZero();
            assertThat(fileRegisteredEvents()).isEmpty();
        }
    }

    @Test
    void successfulUploadEmitsFileRegisteredWithoutComparisonId() throws IOException {
        byte[] content = DocumentFixtures.resource("markdown-sections.md");

        UploadResult result = upload("markdown-sections.md", content);

        assertThat(result.fileId()).matches("[A-Za-z0-9_-]{22}");
        List<JsonNode> events = fileRegisteredEvents();
        assertThat(events).hasSize(1);
        JsonNode event = events.getFirst();
        assertThat(event.get("event_type").asString()).isEqualTo("file_registered");
        assertThat(event.get("file_id").asString()).isEqualTo(result.fileId());
        assertThat(event.has("comparison_id")).isFalse();
        assertThat(event.get("payload").get("name").asString()).isEqualTo("markdown-sections.md");
        assertThat(event.get("payload").get("content_hash").asString())
                .isEqualTo(DocumentUploadService.sha256Hex(content))
                .matches("[0-9a-f]{64}");
        assertThat(event.get("payload").propertyNames()).containsExactlyInAnyOrder("name", "content_hash");
        // Metadata only: no document text reaches the trace.
        assertThat(rawTrace()).doesNotContain("Overview", "overview", "Intro paragraph");
    }

    @Test
    void cachedEntryKeepsOwnerNameHashAndDocument() {
        byte[] content = bytes("# Title\nBody\n");
        UploadResult result = upload("notes.txt", content);

        ParsedDocumentCache.Entry entry = cache.find(SESSION, result.fileId()).orElseThrow();
        assertThat(entry.ownerSessionId()).isEqualTo(SESSION);
        assertThat(entry.fileName()).isEqualTo("notes.txt");
        assertThat(entry.contentHash()).isEqualTo(DocumentUploadService.sha256Hex(content));
        assertThat(entry.document()).isSameAs(result.document());
        assertThat(cache.find("session-b", result.fileId())).isEmpty();
    }

    @Test
    void identicalBytesUploadedAgainGetANewIdAndRegistration() throws IOException {
        byte[] content = bytes("# Title\nBody\n");

        UploadResult first = upload("a.txt", content);
        UploadResult second = upload("a.txt", content);

        assertThat(second.fileId()).isNotEqualTo(first.fileId());
        List<JsonNode> events = fileRegisteredEvents();
        assertThat(events).extracting(e -> e.get("file_id").asString()).containsExactly(first.fileId(), second.fileId());
        assertThat(events).extracting(e -> e.get("payload").get("content_hash").asString()).containsOnly(DocumentUploadService.sha256Hex(content));
    }

    @Test
    void declaredSizeOverTheLimitIsRejectedBeforeReading() {
        ByteArrayResource unreadable = new ByteArrayResource(new byte[0]) {
            @Override
            public java.io.InputStream getInputStream() {
                throw new AssertionError("content must not be read");
            }
        };
        assertThatThrownBy(() -> service.upload(SESSION, "big.txt", DocumentFixtures.LIMIT + 1L, unreadable))
                .isInstanceOf(UploadRejectedException.class)
                .extracting(e -> ((UploadRejectedException) e).code())
                .isEqualTo(UploadErrorCode.FILE_TOO_LARGE);
    }

    @Test
    void contentLongerThanDeclaredIsStillCappedAtTheLimit() {
        byte[] content = new byte[DocumentFixtures.LIMIT + 1];
        java.util.Arrays.fill(content, (byte) 'a');
        assertThatThrownBy(() -> service.upload(SESSION, "liar.txt", 10, new ByteArrayResource(content)))
                .isInstanceOf(UploadRejectedException.class)
                .extracting(e -> ((UploadRejectedException) e).code())
                .isEqualTo(UploadErrorCode.FILE_TOO_LARGE);
    }

    private UploadResult upload(String fileName, byte[] content) {
        return service.upload(SESSION, fileName, content.length, new ByteArrayResource(content));
    }

    private List<JsonNode> fileRegisteredEvents() throws IOException {
        List<JsonNode> events = new ArrayList<>();
        for (String line : rawTrace().split("\n")) {
            if (!line.isBlank()) {
                JsonNode node = JSON.readTree(line);
                if (node.get("event_type").asString().equals("file_registered")) {
                    events.add(node);
                }
            }
        }
        return events;
    }

    private String rawTrace() throws IOException {
        Path raw = traceRoot.resolve("raw");
        if (!Files.isDirectory(raw)) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        try (Stream<Path> files = Files.list(raw)) {
            for (Path file : files.sorted().toList()) {
                text.append(Files.readString(file, StandardCharsets.UTF_8));
            }
        }
        return text.toString();
    }
}

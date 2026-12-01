package com.arthenica.differentic.upload;

import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.document.DocumentFormat;
import com.arthenica.differentic.document.DocumentParagraph;
import com.arthenica.differentic.document.DocumentSection;
import com.arthenica.differentic.document.ParsedDocument;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class ParsedDocumentCacheTest {

    private static final Duration IDLE = Duration.ofMinutes(30);

    private final FakeTicker ticker = new FakeTicker();

    @Test
    void sameSessionReusesTheParsedDocument() {
        ParsedDocumentCache cache = cache(1 << 20);
        ParsedDocumentCache.Entry entry = entry("F1", "session-a", 10);
        cache.put(entry);

        assertThat(cache.find("session-a", "F1")).containsSame(entry);
        assertThat(cache.find("session-a", "F1")).containsSame(entry);
        assertThat(cache.find("session-a", "unknown")).isEmpty();
    }

    @Test
    void entryBecomesUnavailableExactlyAtTheIdleBoundary() {
        ParsedDocumentCache cache = cache(1 << 20);
        cache.put(entry("F1", "session-a", 10));

        ticker.advance(IDLE.minusNanos(1));
        assertThat(cache.find("session-a", "F1")).isPresent();

        // The owner's lookup refreshed the idle timer.
        ticker.advance(IDLE.minusNanos(1));
        assertThat(cache.find("session-a", "F1")).isPresent();

        ticker.advance(IDLE);
        assertThat(cache.find("session-a", "F1")).isEmpty();
        assertThat(cache.size()).isZero();
    }

    @Test
    void residentEntriesStayWithinTheWeightCap() {
        ParsedDocumentCache.Entry probe = entry("probe", "s", 1000);
        int weight = ParsedDocumentCache.weight(probe);
        long cap = 3L * weight;
        ParsedDocumentCache cache = cache(cap);

        for (int i = 0; i < 10; i++) {
            cache.put(entry("F" + i, "session-a", 1000));
            assertThat(cache.weightedSize()).isLessThanOrEqualTo(cap);
        }
        assertThat(cache.size()).isEqualTo(3);
        assertThat(cache.weightedSize()).isEqualTo(cap);
    }

    @Test
    void documentHeavierThanTheCapIsNotRetained() {
        ParsedDocumentCache cache = cache(500);
        cache.put(entry("F1", "session-a", 1000));

        assertThat(cache.find("session-a", "F1")).isEmpty();
        assertThat(cache.weightedSize()).isZero();
    }

    @Test
    void otherSessionCannotSeeTheEntryAndDoesNotExtendItsLifetime() {
        ParsedDocumentCache cache = cache(1 << 20);
        ParsedDocumentCache.Entry entry = entry("F1", "session-a", 10);
        cache.put(entry);

        ticker.advance(IDLE.minusSeconds(1));
        // A cross-session lookup sees nothing, exactly like an unknown ID.
        assertThat(cache.find("session-b", "F1")).isEmpty();
        assertThat(cache.find("session-b", "F1")).isEqualTo(cache.find("session-b", "never-issued"));
        // The owner still sees its entry afterwards.
        ticker.advance(Duration.ofMillis(500));
        assertThat(cache.find("session-a", "F1")).containsSame(entry);

        // Only the owner's lookups refresh the entry: repeated foreign lookups leave it to expire.
        ticker.advance(IDLE.minusSeconds(1));
        assertThat(cache.find("session-b", "F1")).isEmpty();
        ticker.advance(Duration.ofSeconds(1));
        assertThat(cache.find("session-a", "F1")).isEmpty();
    }

    @Test
    void endingASessionEvictsOnlyItsEntries() {
        ParsedDocumentCache cache = cache(1 << 20);
        cache.put(entry("A1", "session-a", 10));
        cache.put(entry("A2", "session-a", 10));
        cache.put(entry("B1", "session-b", 10));

        assertThat(cache.evictSession("session-a")).isEqualTo(2);

        assertThat(cache.find("session-a", "A1")).isEmpty();
        assertThat(cache.find("session-a", "A2")).isEmpty();
        assertThat(cache.find("session-b", "B1")).isPresent();
    }

    @Test
    void nullSessionOrFileIdIsUnavailable() {
        ParsedDocumentCache cache = cache(1 << 20);
        cache.put(entry("F1", "session-a", 10));

        assertThat(cache.find(null, "F1")).isEmpty();
        assertThat(cache.find("session-a", null)).isEmpty();
    }

    private ParsedDocumentCache cache(long maxWeight) {
        return new ParsedDocumentCache(IDLE, maxWeight, ticker);
    }

    private static ParsedDocumentCache.Entry entry(String fileId, String session, int textLength) {
        DocumentSection section =
                new DocumentSection("s1", 0, null, null, List.of(new DocumentParagraph("s1.p1", "x".repeat(textLength))));
        ParsedDocument document = new ParsedDocument(DocumentFormat.TEXT, List.of(section), List.of());
        return new ParsedDocumentCache.Entry(fileId, session, fileId + ".txt", "hash-" + fileId, document);
    }

    static final class FakeTicker implements Ticker {
        private final AtomicLong nanos = new AtomicLong();

        @Override
        public long read() {
            return nanos.get();
        }

        void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
        }
    }
}

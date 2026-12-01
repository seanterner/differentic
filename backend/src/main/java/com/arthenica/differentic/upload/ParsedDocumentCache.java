package com.arthenica.differentic.upload;

import com.arthenica.differentic.document.ParsedDocument;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Bounded, short-lived, in-memory store of parsed documents keyed by file ID and owned by one
 * browser session. Entries expire after an idle timeout measured from the owner's last use; the total
 * estimated size is capped. Lookups are scoped to the owner: unknown, expired, evicted, and
 * other-session IDs all report "not available", and a non-owner lookup does not refresh the entry.
 */
public final class ParsedDocumentCache {

    /** A cached upload. The owner session ID is never exposed outside the backend. */
    public record Entry(
            String fileId, String ownerSessionId, String fileName, String contentHash, ParsedDocument document) {

        public Entry {
            Objects.requireNonNull(fileId, "fileId");
            Objects.requireNonNull(ownerSessionId, "ownerSessionId");
            Objects.requireNonNull(document, "document");
        }
    }

    private final Cache<String, Entry> cache;

    public ParsedDocumentCache(Duration idleTimeout, long maxWeightBytes, Ticker ticker) {
        if (idleTimeout.isNegative() || idleTimeout.isZero()) {
            throw new IllegalArgumentException("idleTimeout must be positive");
        }
        if (maxWeightBytes <= 0) {
            throw new IllegalArgumentException("maxWeightBytes must be positive");
        }
        this.cache = Caffeine.newBuilder()
                .expireAfterAccess(idleTimeout)
                .maximumWeight(maxWeightBytes)
                .weigher((String fileId, Entry entry) -> weight(entry))
                .ticker(ticker)
                // Maintenance (expiry and eviction) runs on the calling thread, keeping it deterministic.
                .executor(Runnable::run)
                .build();
    }

    public void put(Entry entry) {
        cache.put(entry.fileId(), entry);
    }

    /** Returns the entry only when it is available and owned by {@code sessionId}. */
    public Optional<Entry> find(String sessionId, String fileId) {
        if (sessionId == null || fileId == null) {
            return Optional.empty();
        }
        Entry peeked = cache.policy().getIfPresentQuietly(fileId);
        if (peeked == null || !peeked.ownerSessionId().equals(sessionId)) {
            return Optional.empty();
        }
        // The owner's lookup refreshes the idle timer.
        return Optional.ofNullable(cache.getIfPresent(fileId));
    }

    /** Removes every entry owned by {@code sessionId}; returns how many were removed. */
    public int evictSession(String sessionId) {
        int[] removed = {0};
        cache.asMap().values().removeIf(entry -> {
            boolean owned = entry.ownerSessionId().equals(sessionId);
            if (owned) {
                removed[0]++;
            }
            return owned;
        });
        return removed[0];
    }

    /** Number of resident entries after pending maintenance. */
    public long size() {
        cache.cleanUp();
        return cache.estimatedSize();
    }

    /** Total weight of resident entries after pending maintenance. */
    public long weightedSize() {
        cache.cleanUp();
        return cache.policy().eviction().orElseThrow().weightedSize().orElse(0);
    }

    static int weight(Entry entry) {
        return (int) Math.min(Integer.MAX_VALUE, entry.document().estimatedBytes());
    }
}

package com.arthenica.differentic.matching;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.Objects;

/** Bounded, session-scoped cache of immutable matching outcomes and their trace evidence. */
public final class MatchingOutcomeCache {

    record Key(String sessionId, String oldFileId, String newFileId, String engineVersion, MatchingProperties settings) {
        Key {
            Objects.requireNonNull(sessionId, "sessionId");
            Objects.requireNonNull(oldFileId, "oldFileId");
            Objects.requireNonNull(newFileId, "newFileId");
        }
    }

    private record Entry(MatchingOutcome outcome, int weight) {}

    private final long maxWeightBytes;
    private final Cache<Key, Entry> cache;

    public MatchingOutcomeCache(Duration idleTimeout, long maxWeightBytes, Ticker ticker) {
        if (idleTimeout.isNegative() || idleTimeout.isZero()) {
            throw new IllegalArgumentException("idleTimeout must be positive");
        }
        if (maxWeightBytes <= 0) {
            throw new IllegalArgumentException("maxWeightBytes must be positive");
        }
        this.maxWeightBytes = maxWeightBytes;
        cache = Caffeine.newBuilder()
                .expireAfterAccess(idleTimeout)
                .maximumWeight(maxWeightBytes)
                .weigher((Key key, Entry entry) -> entry.weight())
                .ticker(ticker)
                .executor(Runnable::run)
                .build();
    }

    MatchingOutcome getIfPresent(Key key) {
        Entry entry = cache.getIfPresent(key);
        return entry == null ? null : entry.outcome();
    }

    void put(Key key, MatchingOutcome outcome) {
        long weight = weight(outcome);
        if (weight <= maxWeightBytes && weight <= Integer.MAX_VALUE) {
            cache.put(key, new Entry(outcome, (int) weight));
        }
    }

    private static long weight(MatchingOutcome outcome) {
        SectionMatching matching = outcome.matching();
        // Estimates include record and list overhead, boxed scores, heading and skipped-component
        // evidence for each pair, and section IDs shared across the outcome.
        long sectionEntries = (long) matching.pairs().size() + matching.removedSections().size() + matching.addedSections().size();
        long bytes = 512L + 512L * outcome.candidates().size() + 256L * outcome.decisions().size() + 128L * sectionEntries;
        for (MatchDecision decision : outcome.decisions()) {
            bytes += 8L * decision.unavailableTargetIds().size();
            if (decision.contenderIds() != null) {
                bytes += 8L * decision.contenderIds().size();
            }
        }
        return bytes;
    }
}

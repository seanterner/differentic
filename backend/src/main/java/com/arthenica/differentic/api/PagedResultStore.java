package com.arthenica.differentic.api;

import com.arthenica.differentic.metrics.ReviewMetrics;
import com.arthenica.differentic.trace.TraceVersions;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Two indexes on one weighted, idle-expiring LRU. Only metadata operations hold the store monitor. */
final class PagedResultStore {
    record Key(ValidatedComparison request, TraceVersions versions) {
        long weight() {
            // Objects, hash nodes in the two indexes, settings and the identifiers carried by the key.
            return 512L + 2L * (request.sessionId().length() + request.oldFileId().length() + request.newFileId().length());
        }
    }

    private record Entry(Key key, PagedSnapshot snapshot, long weight, long accessed) {}
    private final Map<Key, CompletableFuture<PagedSnapshot>> flights = new HashMap<>();
    private final Map<String, Key> handles = new HashMap<>();
    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private final long capacity;
    private final long ttlNanos;
    private final LongSupplier now;
    private final ReviewMetrics metrics;
    private long weight;

    PagedResultStore(PagingProperties.Cache config, LongSupplier now, ReviewMetrics metrics) {
        capacity = config.maxWeight().toBytes();
        ttlNanos = config.idleTimeout().toNanos();
        this.now = now;
        this.metrics = metrics;
    }

    PagedSnapshot getOrCreate(Key key, Supplier<PagedSnapshot> work) {
        CompletableFuture<PagedSnapshot> flight;
        boolean leader;
        synchronized (this) {
            long time = now.getAsLong();
            expire(time);
            PagedSnapshot cached = touch(key, time);
            if (cached != null) {
                metrics.reuse(ReviewMetrics.Cache.result, ReviewMetrics.Reuse.hit);
                return cached;
            }
            flight = flights.get(key);
            leader = flight == null;
            if (leader) {
                flight = new CompletableFuture<>();
                flights.put(key, flight);
            }
        }
        metrics.reuse(ReviewMetrics.Cache.result, leader ? ReviewMetrics.Reuse.miss : ReviewMetrics.Reuse.joined);
        if (!leader) {
            try {
                return flight.join();
            } catch (CompletionException e) {
                if (e.getCause() instanceof RuntimeException failure) throw failure;
                if (e.getCause() instanceof Error failure) throw failure;
                throw e;
            }
        }
        try {
            PagedSnapshot result = work.get();
            long cost = key.weight() + result.weight();
            if (cost > capacity) {
                throw new ComparisonRejectedException(ComparisonErrorCode.RESULT_CAPACITY_EXCEEDED,
                        "The result exceeds the configured result capacity");
            }
            synchronized (this) {
                long time = now.getAsLong();
                expire(time);
                while (weight > capacity - cost) removeOldest();
                entries.put(key, new Entry(key, result, cost, time));
                handles.put(result.id(), key);
                weight += cost;
                flights.remove(key);
                flight.complete(result);
            }
            return result;
        } catch (RuntimeException | Error failure) {
            synchronized (this) {
                flights.remove(key);
                flight.completeExceptionally(failure);
            }
            throw failure;
        }
    }

    synchronized PagedSnapshot find(String sessionId, String id) {
        long time = now.getAsLong();
        expire(time);
        Key key = handles.get(id);
        if (key == null || !key.request().sessionId().equals(sessionId)) {
            throw new ComparisonRejectedException(ComparisonErrorCode.RESULT_UNAVAILABLE, "The result is unavailable");
        }
        return touch(key, time);
    }

    private PagedSnapshot touch(Key key, long time) {
        Entry entry = entries.get(key);
        if (entry == null) return null;
        entries.put(key, new Entry(key, entry.snapshot(), entry.weight(), time));
        return entry.snapshot();
    }

    private void expire(long time) {
        while (!entries.isEmpty() && time - entries.firstEntry().getValue().accessed() >= ttlNanos) removeOldest();
    }

    private void removeOldest() {
        Entry entry = entries.pollFirstEntry().getValue();
        handles.remove(entry.snapshot().id());
        weight -= entry.weight();
    }
}

package com.arthenica.differentic.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.arthenica.differentic.api.PagedResultStore.Key;
import com.arthenica.differentic.diff.IgnoreSettings;
import com.arthenica.differentic.diff.WordAlgorithm;
import com.arthenica.differentic.metrics.ReviewMetrics;
import com.arthenica.differentic.trace.TraceVersions;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

class PagedResultStoreTest {
    private final AtomicLong time = new AtomicLong();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final Key key = key("owner", "a", "b", "v1");

    @Test
    void concurrentMissAndJoinPublishOneSnapshotAndAHitDoesNotCompute() throws Exception {
        var joined = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var computing = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var metrics = new ReviewMetrics(meters) {
            @Override public void reuse(Cache cache, Reuse reuse) {
                super.reuse(cache, reuse);
                if (reuse == Reuse.joined) joined.countDown();
            }
        };
        var store = store(10_000, metrics);
        var value = sample("id");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> store.getOrCreate(key, () -> {
                calls.incrementAndGet();
                computing.countDown();
                await(release);
                return value;
            }));
            await(computing);
            var second = pool.submit(() -> store.getOrCreate(key, () -> { throw new AssertionError("duplicate work"); }));
            try {
                await(joined);
            } finally {
                release.countDown();
            }
            assertThat(first.get(5, TimeUnit.SECONDS)).isSameAs(value);
            assertThat(second.get(5, TimeUnit.SECONDS)).isSameAs(value);
        }
        assertThat(store.getOrCreate(key, () -> { throw new AssertionError("unexpected work"); })).isSameAs(value);
        assertThat(calls).hasValue(1);
        for (String outcome : List.of("hit", "joined", "miss")) {
            assertThat(meters.get("differentic.cache.requests").tags("cache", "result", "reuse", outcome)
                    .counter().count()).isEqualTo(1);
        }
    }

    @Test
    void evictionAndIdleExpiryCleanBothIndexesAndForeignReadsCannotExtendTheLifetime() {
        var first = sample("one");
        var store = store(first.weight() + key.weight(), new ReviewMetrics(meters));
        store.getOrCreate(key, () -> first);
        var changed = key("owner", "a", "b", "v2");
        store.getOrCreate(changed, () -> sample("two"));
        assertUnavailable(store, "owner", "one");
        var fresh = store.getOrCreate(key, () -> sample("new"));
        assertUnavailable(store, "owner", "two");
        time.set(9);
        assertThat(store.find("owner", "new")).isSameAs(fresh);
        time.set(18);
        assertUnavailable(store, "other", "new");
        time.set(19);
        assertUnavailable(store, "owner", "new");
        assertThat(store.getOrCreate(key, () -> sample("end")).id()).isEqualTo("end");
    }

    @Test
    void retryAfterFailedComputationAndCapacityRejection() {
        var store = store(2000, new ReviewMetrics(meters));
        assertThatThrownBy(() -> store.getOrCreate(key, () -> { throw new IllegalArgumentException("failed"); }))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.getOrCreate(key, () ->
                new PagedSnapshot("big", new byte[2048], List.of(new byte[128]), Map.of())))
                .isInstanceOfSatisfying(ComparisonRejectedException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ComparisonErrorCode.RESULT_CAPACITY_EXCEEDED));
        assertUnavailable(store, "owner", "big");
        assertThat(store.getOrCreate(key, () -> sample("ok")).id()).isEqualTo("ok");
    }

    private void assertUnavailable(PagedResultStore store, String session, String handle) {
        assertThatThrownBy(() -> store.find(session, handle)).isInstanceOfSatisfying(ComparisonRejectedException.class,
                e -> assertThat(e.code()).isEqualTo(ComparisonErrorCode.RESULT_UNAVAILABLE));
    }

    private PagedResultStore store(long bytes, ReviewMetrics metrics) {
        return new PagedResultStore(new PagingProperties.Cache(DataSize.ofBytes(bytes), Duration.ofNanos(10)), time::get, metrics);
    }

    private static Key key(String session, String a, String b, String version) {
        return new Key(new ValidatedComparison(session, a, b, WordAlgorithm.MYERS, IgnoreSettings.NONE),
                new TraceVersions("engine", version));
    }

    private static PagedSnapshot sample(String id) {
        return new PagedSnapshot(id, new byte[2], List.of(new byte[2]), Map.of("token", 0));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}

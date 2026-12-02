package com.arthenica.differentic.matching;

import static com.arthenica.differentic.matching.MatchingDocs.doc;
import static com.arthenica.differentic.matching.MatchingDocs.sec;
import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.metrics.ReviewMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class MatchingOutcomeCacheTest {

    private static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);
    private static final MatchingProperties DEFAULTS = MatchingProperties.defaults();
    private static final ParsedDocument ORIGINAL = doc(sec("Scope", "alpha beta gamma"));
    private static final ParsedDocument REVISED = doc(sec("Scope", "alpha beta gamma delta"));

    private final AtomicLong clock = new AtomicLong();
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @AfterEach
    void closeRegistry() {
        registry.close();
    }

    @Test
    void reversedInputsAndReplacementIdsComputeFreshMatching() {
        SectionMatchingService service = service(cache(1 << 20), DEFAULTS, "v1");
        SectionMatching first = service.match("C1", "owner", "F1", "F2", ORIGINAL, REVISED);

        SectionMatching reversed = service.match("C2", "owner", "F2", "F1", REVISED, ORIGINAL);
        assertThat(reversed).isNotSameAs(first).isEqualTo(new SectionMatcher(DEFAULTS).match(REVISED, ORIGINAL).matching());

        SectionMatching replaced = service.match("C3", "owner", "F1", "replacement", ORIGINAL, REVISED);
        assertThat(replaced).isNotSameAs(first).isEqualTo(first);
        assertThat(service.match("C4", "owner", "F1", "F2", ORIGINAL, REVISED)).isSameAs(first);
    }

    @Test
    void accessRefreshesIdleExpiryOnlyForTheSessionThatUsesTheEntry() {
        SectionMatchingService service = service(cache(1 << 20), DEFAULTS, "v1");
        SectionMatching first = service.match("C1", "owner", "F1", "F2", ORIGINAL, REVISED);
        clock.addAndGet(IDLE_TIMEOUT.toNanos() - 1);
        assertThat(service.match("C2", "owner", "F1", "F2", ORIGINAL, REVISED)).isSameAs(first);

        clock.addAndGet(IDLE_TIMEOUT.toNanos() - 1);
        ParsedDocument unrelated = doc(sec("Schedule", "moon sun star"));
        SectionMatching foreign = service.match("C3", "other", "F1", "F2", ORIGINAL, unrelated);
        assertThat(foreign.pairs()).isEmpty();
        clock.incrementAndGet();
        assertThat(service.match("C4", "owner", "F1", "F2", ORIGINAL, REVISED)).isNotSameAs(first).isEqualTo(first);
        assertThat(service.match("C5", "other", "F1", "F2", ORIGINAL, unrelated)).isSameAs(foreign);
    }

    @Test
    void matchingSettingsAndEngineVersionBothInvalidateReuse() {
        MatchingOutcomeCache cache = cache(1 << 20);
        SectionMatchingService service = service(cache, DEFAULTS, "v1");
        SectionMatching first = service.match("C1", "owner", "F1", "F2", ORIGINAL, REVISED);
        assertThat(first.pairs()).hasSize(1);

        MatchingProperties stricter = new MatchingProperties(DEFAULTS.jaccardWeight(), DEFAULTS.fallbackThreshold(),
                DEFAULTS.tfidfWeight(), 1.0, DEFAULTS.headingBonus(), DEFAULTS.tieMargin());
        SectionMatchingService changedSettings = service(cache, stricter, "v1");
        assertThat(changedSettings.match("C2", "owner", "F1", "F2", ORIGINAL, REVISED).pairs()).isEmpty();

        SectionMatchingService changedEngine = service(cache, DEFAULTS, "v2");
        assertThat(changedEngine.match("C3", "owner", "F1", "F2", ORIGINAL, REVISED)).isNotSameAs(first).isEqualTo(first);
    }

    @Test
    void oversizedEvidenceIsUsedForTheCurrentComparisonWithoutEvictingAResidentEntry() {
        SectionMatchingService service = service(cache(2_000), DEFAULTS, "v1");
        SectionMatching small = service.match("C1", "owner", "F1", "F2", ORIGINAL, REVISED);

        ParsedDocument manySections = doc(sec("Scope", "alpha beta gamma"), sec("Schedule", "delta epsilon zeta"),
                sec("Owner", "eta theta iota"));
        SectionMatching large = service.match("C2", "owner", "F3", "F4", manySections, manySections);
        assertThat(large.pairs()).hasSize(3);
        assertThat(service.match("C3", "owner", "F3", "F4", manySections, manySections)).isNotSameAs(large).isEqualTo(large);
        assertThat(service.match("C4", "owner", "F1", "F2", ORIGINAL, REVISED)).isSameAs(small);
    }

    @Test
    void theCacheEvictsOutcomesWhenTheirCombinedWeightExceedsTheCapacity() {
        MatchingOutcomeCache cache = cache(3_000);
        MatchingOutcome outcome = new SectionMatcher(DEFAULTS).match(ORIGINAL, REVISED);
        List<MatchingOutcomeCache.Key> keys = List.of(key("F1"), key("F2"), key("F3"));
        keys.forEach(key -> cache.put(key, outcome));

        assertThat(keys.stream().map(cache::getIfPresent).filter(value -> value != null).count()).isEqualTo(2);
    }

    private MatchingOutcomeCache cache(long bytes) {
        return new MatchingOutcomeCache(IDLE_TIMEOUT, bytes, clock::get);
    }

    private SectionMatchingService service(MatchingOutcomeCache cache, MatchingProperties settings, String version) {
        return new SectionMatchingService(new SectionMatcher(settings), (type, key, payload) -> {},
                new ReviewMetrics(registry), cache, version);
    }

    private static MatchingOutcomeCache.Key key(String oldFileId) {
        return new MatchingOutcomeCache.Key("owner", oldFileId, "revised", "v1", DEFAULTS);
    }
}

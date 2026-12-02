package com.arthenica.differentic.matching;

import static com.arthenica.differentic.matching.MatchingDocs.doc;
import static com.arthenica.differentic.matching.MatchingDocs.sec;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.util.unit.DataSize;

@SpringBootTest(properties = "differentic.trace.dir=${java.io.tmpdir}/differentic-matching-config-test-${random.uuid}")
class MatchingConfigurationTests {

    @Autowired
    private MatchingProperties properties;

    @Autowired
    private MatchingCacheProperties cacheProperties;

    @Autowired
    private SectionMatchingService service;

    @Autowired
    private Environment environment;

    @Test
    void bindsTheAgreedDefaults() {
        assertThat(properties).isEqualTo(MatchingProperties.defaults());
        assertThat(cacheProperties).isEqualTo(new MatchingCacheProperties(Duration.ofMinutes(30), DataSize.ofMegabytes(128)));
    }

    @Test
    void declaresEverySettingSoTheConfigVersionCoversIt() {
        for (String key : new String[] {
            "jaccard-weight", "fallback-threshold", "tfidf-weight", "body-floor", "heading-bonus", "tie-margin"
        }) {
            assertThat(environment.containsProperty("differentic.matching." + key)).as(key).isTrue();
        }
    }

    @Test
    void serviceMatchesThroughTheApplicationTraceRecorder() {
        SectionMatching matching = service.match(
                "C-config", "session-config", "F1", "F2", doc(sec("Scope", "alpha beta")), doc(sec("Scope", "alpha beta")));
        assertThat(matching.pairs()).hasSize(1);
    }
}

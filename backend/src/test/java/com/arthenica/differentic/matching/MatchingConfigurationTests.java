package com.arthenica.differentic.matching;

import static com.arthenica.differentic.matching.MatchingDocs.doc;
import static com.arthenica.differentic.matching.MatchingDocs.sec;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

@SpringBootTest(properties = "differentic.trace.dir=${java.io.tmpdir}/differentic-matching-config-test-${random.uuid}")
class MatchingConfigurationTests {

    @Autowired
    private MatchingProperties properties;

    @Autowired
    private SectionMatchingService service;

    @Autowired
    private Environment environment;

    @Test
    void bindsTheAgreedDefaults() {
        assertThat(properties).isEqualTo(MatchingProperties.defaults());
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
        SectionMatching matching = service.match("C-config", doc(sec("Scope", "alpha beta")), doc(sec("Scope", "alpha beta")));
        assertThat(matching.pairs()).hasSize(1);
    }
}

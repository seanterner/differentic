package com.arthenica.differentic.diff;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;

@SpringBootTest(properties = "differentic.trace.dir=${java.io.tmpdir}/differentic-diff-config-test-${random.uuid}")
class DiffConfigurationTests {

    @Autowired
    private DiffProperties properties;

    @Autowired
    private DocumentDiffService service;

    @Autowired
    private Environment environment;

    @Test
    void bindsTheAgreedDefaults() {
        assertThat(properties).isEqualTo(DiffProperties.defaults());
        assertThat(service).isNotNull();
    }

    @Test
    void declaresEverySettingSoTheConfigVersionCoversIt() {
        for (String key : new String[] {
            "myers.max-work", "myers.max-memory", "lcs.max-cells", "lcs.max-memory", "histogram.max-chain-length"
        }) {
            assertThat(environment.containsProperty("differentic.diff." + key)).as(key).isTrue();
        }
    }
}

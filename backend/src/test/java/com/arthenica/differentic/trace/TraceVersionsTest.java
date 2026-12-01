package com.arthenica.differentic.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.info.BuildProperties;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;

class TraceVersionsTest {

    @Test
    void configVersionIsStableAndOrderIndependent() {
        String version = TraceVersions.configVersion(Map.of("differentic.a", "1", "differentic.b", "2"));
        assertThat(version).matches("cfg-[0-9a-f]{16}");
        assertThat(TraceVersions.configVersion(new java.util.LinkedHashMap<>(
                        Map.of("differentic.b", "2", "differentic.a", "1"))))
                .isEqualTo(version);
        assertThat(TraceVersions.configVersion(Map.of("differentic.a", "1", "differentic.b", "3")))
                .isNotEqualTo(version);
    }

    @Test
    void effectiveSettingsUseDifferenticPropertiesExceptTrace() {
        StandardEnvironment environment = environment(Map.of(
                "differentic.matching.weight", "0.7",
                "differentic.trace.dir", "/somewhere",
                "spring.application.name", "differentic"));

        assertThat(TraceVersions.effectiveSettings(environment))
                .containsExactlyEntriesOf(Map.of("differentic.matching.weight", "0.7"));

        String base = TraceVersions.from(environment, null).configVersion();
        String movedTrace = TraceVersions.from(environment(Map.of(
                        "differentic.matching.weight", "0.7", "differentic.trace.dir", "/elsewhere")), null)
                .configVersion();
        assertThat(movedTrace).isEqualTo(base);
    }

    @Test
    void engineVersionComesFromBuildInfoOrFallsBackToDev() {
        StandardEnvironment environment = environment(Map.of());
        Properties build = new Properties();
        build.setProperty("version", "0.1.0-SNAPSHOT");

        assertThat(TraceVersions.from(environment, new BuildProperties(build)).engineVersion())
                .isEqualTo("0.1.0-SNAPSHOT");
        assertThat(TraceVersions.from(environment, null).engineVersion()).isEqualTo("dev");
    }

    private static StandardEnvironment environment(Map<String, String> values) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        Properties properties = new Properties();
        properties.putAll(values);
        environment.getPropertySources().addFirst(new PropertiesPropertySource("test", properties));
        ConfigurationPropertySources.attach(environment);
        return environment;
    }
}

package com.arthenica.differentic.trace;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.IterableConfigurationPropertySource;
import org.springframework.boot.info.BuildProperties;
import org.springframework.core.env.ConfigurableEnvironment;

/** Engine and configuration versions stamped on every trace event. */
public record TraceVersions(String engineVersion, String configVersion) {

    static final String DEV_ENGINE_VERSION = "dev";

    private static final ConfigurationPropertyName APP_PREFIX = ConfigurationPropertyName.of("differentic");
    private static final ConfigurationPropertyName TRACE_PREFIX =
            ConfigurationPropertyName.of("differentic.trace");

    public static TraceVersions from(ConfigurableEnvironment environment, BuildProperties buildProperties) {
        String engineVersion = buildProperties != null && buildProperties.getVersion() != null
                ? buildProperties.getVersion()
                : DEV_ENGINE_VERSION;
        return new TraceVersions(engineVersion, configVersion(effectiveSettings(environment)));
    }

    /**
     * Returns {@code cfg-} plus the first 16 hex digits of the SHA-256 of the sorted settings,
     * one {@code key=value} line each.
     */
    public static String configVersion(Map<String, String> settings) {
        StringBuilder canonical = new StringBuilder();
        new TreeMap<>(settings).forEach((key, value) -> canonical.append(key).append('=').append(value).append('\n'));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            return "cfg-" + HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    /** Collects effective {@code differentic.*} settings, excluding {@code differentic.trace.*}. */
    static SortedMap<String, String> effectiveSettings(ConfigurableEnvironment environment) {
        SortedMap<String, String> settings = new TreeMap<>();
        for (ConfigurationPropertySource source : ConfigurationPropertySources.get(environment)) {
            if (source instanceof IterableConfigurationPropertySource iterable) {
                iterable.stream()
                        .filter(APP_PREFIX::isAncestorOf)
                        .filter(name -> !TRACE_PREFIX.isAncestorOf(name))
                        .map(ConfigurationPropertyName::toString)
                        .forEach(name -> settings.computeIfAbsent(name, environment::getProperty));
            }
        }
        settings.values().removeIf(java.util.Objects::isNull);
        return settings;
    }
}

package com.arthenica.differentic.trace;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/** Trace storage settings. These are excluded from {@code config_version}. */
@ConfigurationProperties("differentic.trace")
public record TraceProperties(
        @DefaultValue("trace") Path dir,
        @DefaultValue("64MB") DataSize segmentMaxSize,
        @DefaultValue("5GB") DataSize sizeWarningThreshold,
        @DefaultValue("true") boolean compactOnStartup,
        @DefaultValue("true") boolean compactAfterRotation) {}

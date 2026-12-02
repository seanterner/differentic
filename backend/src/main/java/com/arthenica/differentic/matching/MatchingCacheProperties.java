package com.arthenica.differentic.matching;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/** Retention limits for reusable section matching outcomes. */
@ConfigurationProperties("differentic.matching.cache")
record MatchingCacheProperties(@DefaultValue("30m") Duration idleTimeout, @DefaultValue("128MB") DataSize maxWeight) {}

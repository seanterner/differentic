package com.arthenica.differentic.matching;

import com.arthenica.differentic.metrics.ReviewMetrics;
import com.arthenica.differentic.trace.TraceRecorder;
import com.arthenica.differentic.trace.TraceVersions;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({MatchingProperties.class, MatchingCacheProperties.class})
class MatchingConfiguration {

    @Bean
    SectionMatcher sectionMatcher(MatchingProperties properties) {
        return new SectionMatcher(properties);
    }

    @Bean
    SectionMatchingService sectionMatchingService(
            SectionMatcher matcher, TraceRecorder trace, ReviewMetrics metrics, TraceVersions versions,
            MatchingCacheProperties properties) {
        MatchingOutcomeCache cache = new MatchingOutcomeCache(
                properties.idleTimeout(), properties.maxWeight().toBytes(), Ticker.systemTicker());
        return new SectionMatchingService(matcher, trace, metrics, cache, versions.engineVersion());
    }
}

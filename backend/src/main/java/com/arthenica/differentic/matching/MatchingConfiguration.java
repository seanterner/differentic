package com.arthenica.differentic.matching;

import com.arthenica.differentic.trace.TraceRecorder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MatchingProperties.class)
class MatchingConfiguration {

    @Bean
    SectionMatcher sectionMatcher(MatchingProperties properties) {
        return new SectionMatcher(properties);
    }

    @Bean
    SectionMatchingService sectionMatchingService(SectionMatcher matcher, TraceRecorder trace) {
        return new SectionMatchingService(matcher, trace);
    }
}

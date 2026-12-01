package com.arthenica.differentic.trace;

import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TraceProperties.class)
class TraceConfiguration {

    @Bean
    TraceVersions traceVersions(ConfigurableEnvironment environment, ObjectProvider<BuildProperties> buildProperties) {
        return TraceVersions.from(environment, buildProperties.getIfAvailable());
    }

    @Bean(destroyMethod = "close")
    TraceCompactionScheduler traceCompactionScheduler(TraceProperties properties) {
        return new TraceCompactionScheduler(
                new TraceCompactor(), properties.dir(), properties.sizeWarningThreshold().toBytes());
    }

    @Bean(destroyMethod = "close")
    JsonlTraceWriter traceWriter(
            TraceProperties properties, TraceVersions versions, TraceCompactionScheduler scheduler) {
        return new JsonlTraceWriter(
                properties.dir(),
                properties.segmentMaxSize().toBytes(),
                Clock.systemUTC(),
                versions,
                properties.compactAfterRotation() ? sealed -> scheduler.request() : null);
    }

    @Bean
    ApplicationListener<ApplicationReadyEvent> traceStartupCompaction(
            TraceProperties properties, TraceCompactionScheduler scheduler) {
        return event -> {
            if (properties.compactOnStartup()) {
                scheduler.request();
            } else {
                scheduler.warnIfOverSize();
            }
        };
    }
}

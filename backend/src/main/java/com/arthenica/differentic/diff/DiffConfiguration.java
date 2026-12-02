package com.arthenica.differentic.diff;

import com.arthenica.differentic.trace.TraceRecorder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DiffProperties.class)
class DiffConfiguration {

    @Bean
    DocumentDiffService documentDiffService(DiffProperties properties, TraceRecorder trace) {
        return new DocumentDiffService(properties, trace);
    }
}

package com.arthenica.differentic.upload;

import com.github.benmanes.caffeine.cache.Ticker;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(UploadProperties.class)
class UploadConfiguration {

    @Bean
    ParsedDocumentCache parsedDocumentCache(UploadProperties properties) {
        return new ParsedDocumentCache(
                properties.cache().idleTimeout(),
                properties.cache().maxWeight().toBytes(),
                Ticker.systemTicker());
    }

    @Bean
    FileIdGenerator fileIdGenerator() {
        return new FileIdGenerator();
    }

    /** Evicts a session's parsed documents when the container destroys the session. */
    @Bean
    HttpSessionListener parsedDocumentSessionEviction(ParsedDocumentCache cache) {
        return new HttpSessionListener() {
            @Override
            public void sessionDestroyed(HttpSessionEvent event) {
                cache.evictSession(event.getSession().getId());
            }
        };
    }
}

package com.arthenica.differentic.api;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

@ConfigurationProperties("differentic.paging")
record PagingProperties(
        @DefaultValue("100") int maxItems, @DefaultValue("128KB") DataSize maxBytes, @DefaultValue Cache cache) {
    PagingProperties {
        // Even an empty part requires a navigation envelope, source IDs, and section metadata.
        if (maxItems < 1 || maxBytes.toBytes() < 1024 || maxBytes.toBytes() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Paging requires positive max-items and max-bytes between 1KB and 2GB-1");
        }
    }

    record Cache(@DefaultValue("256MB") DataSize maxWeight, @DefaultValue("30m") Duration idleTimeout) {
        Cache {
            if (maxWeight.toBytes() < 1 || !idleTimeout.isPositive()) {
                throw new IllegalArgumentException("Paged result cache limits must be positive");
            }
        }
    }
}

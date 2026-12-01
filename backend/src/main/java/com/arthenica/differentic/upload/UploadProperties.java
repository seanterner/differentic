package com.arthenica.differentic.upload;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/** Upload and parsed-document cache settings. */
@ConfigurationProperties("differentic.upload")
public record UploadProperties(@DefaultValue("5MB") DataSize maxFileSize, @DefaultValue Cache cache) {

    /**
     * @param idleTimeout an entry expires this long after its owning session last used it
     * @param maxWeight cap on the total estimated retained size of cached documents
     */
    public record Cache(@DefaultValue("30m") Duration idleTimeout, @DefaultValue("256MB") DataSize maxWeight) {}
}

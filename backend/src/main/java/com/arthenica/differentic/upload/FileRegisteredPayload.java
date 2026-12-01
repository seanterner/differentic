package com.arthenica.differentic.upload;

import com.arthenica.differentic.trace.TracePayload;

/**
 * Payload of {@code file_registered}: the client-supplied file name as received and the lowercase
 * hex SHA-256 of the uploaded bytes.
 */
public record FileRegisteredPayload(String name, String contentHash) implements TracePayload {}

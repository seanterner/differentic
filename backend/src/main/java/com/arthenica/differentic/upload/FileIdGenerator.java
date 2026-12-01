package com.arthenica.differentic.upload;

import java.security.SecureRandom;
import java.util.Base64;

/** Issues opaque file IDs: 128 random bits as unpadded base64url (22 characters). */
public class FileIdGenerator {

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final SecureRandom random = new SecureRandom();

    public String next() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }
}

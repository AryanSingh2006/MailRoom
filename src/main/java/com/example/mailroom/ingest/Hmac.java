package com.example.mailroom.ingest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.NoSuchAlgorithmException;

final class Hmac {

    private Hmac(){}

    static byte[] sha256(String secret, byte[] data){
        try {
            Mac mac = Mac.getInstance("HmacSHA256"); //Mac object that can calculate the HMAC using he SHA256 hash function
            // Convert my secret into bytes, tell Java that these bytes are my HmacSHA256 key, and set that key inside Mac.
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }
}

package com.example.mailroom.ingest;

import com.example.mailroom.provider.Provider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.util.HexFormat;

@Component
class GithubAdapter implements ProviderAdapter {
    private static final String HEADER = "X-Hub-Signature-256";
    private static final String DELIVERY_HEADER = "X-GitHub-Delivery";   // GitHub's unique ID for this delivery
    private static final String EVENT_HEADER = "X-GitHub-Event";         // e.g. "push", "ping"
    private static final String PREFIX = "sha256=";

    @Override
    public Provider provider() {
        // Telling Mailroom that this verifier is for GitHub
        return Provider.GITHUB;
    }

    @Override
    public boolean verify(byte[] body, HttpHeaders headers, String secret) {
        // Getting the signature that GitHub sent in the request header
        String received = headers.getFirst(HEADER);

        //checking if the GitHub didn't send the signature or the PREFIX is missing, then the signature is invalid
        if(received == null || !received.startsWith(PREFIX)) {
            return false;
        }
        byte[] given;
        try{
            // Removing the "sha256=" prefix and converting GitHub's hex signature into bytes
            // so I can compare it with the HMAC signature that I calculate myself
            given = HexFormat.of().parseHex(received.substring(PREFIX.length()));
        }catch (IllegalArgumentException e) {
            return false;
        }
        // Calculating my own HMAC signature using the secret and the exact request body
        byte[] expected = Hmac.sha256(secret, body);
        // If both match, the request is valid
        return MessageDigest.isEqual(given,expected);
    }

    @Override
    public String eventId(HttpHeaders headers) {
        return headers.getFirst(DELIVERY_HEADER);
    }

    @Override
    public String eventType(HttpHeaders headers) {
        return headers.getFirst(EVENT_HEADER);
    }
}

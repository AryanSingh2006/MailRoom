package com.example.mailroom.ingest;

import com.example.mailroom.provider.Provider;
import org.springframework.http.HttpHeaders;

public interface ProviderAdapter {
    Provider provider();
    boolean verify(byte[] body, HttpHeaders headers, String secret);
    String eventId(HttpHeaders headers);
    String eventType(HttpHeaders headers);
}

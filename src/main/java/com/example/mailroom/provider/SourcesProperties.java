package com.example.mailroom.provider;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

@ConfigurationProperties(prefix = "mailroom")
public record SourcesProperties(Map<String, Source> sources) {
    public record Source(Provider provider, String secret){}
}

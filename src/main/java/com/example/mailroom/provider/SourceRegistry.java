package com.example.mailroom.provider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;

@Component
public class SourceRegistry {

    //creates a logger for the class SourceRegistry, use to print logs in the console.
    private static final Logger log = LoggerFactory.getLogger(SourceRegistry.class);
    private final Map<String, SourcesProperties.Source> sources;

    public SourceRegistry(SourcesProperties props) {
        this.sources = props.sources() == null
                ? Map.of() : props.sources();   //if the props.sources() is null use the empty immutable map, if not use the configured source map.

        //Looping through all the configured providers and the checking if provider or the secret is missing.
        sources.forEach((id, s) -> {
            if (s.provider() == null || s.secret() == null || s.secret().isBlank()) {
                throw new IllegalStateException("Source '" + id + "' needs a provider and a secret"); // fail at startup, not on the first webhook
            }
        });

        log.info("Loaded sources: {}", sources.keySet());   // IDs only, never secrets
    }

    //Finds the webhook source by its ID and then returns it/
    public Optional<SourcesProperties.Source> find(String sourceId) {
        return Optional.ofNullable(sources.get(sourceId));  // empty -> 404
    }
}

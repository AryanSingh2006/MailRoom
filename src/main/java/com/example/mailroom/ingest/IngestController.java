package com.example.mailroom.ingest;

import com.example.mailroom.events.EventService;
import com.example.mailroom.provider.Provider;
import com.example.mailroom.provider.SourceRegistry;
import com.example.mailroom.provider.SourcesProperties;
import lombok.AllArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

@AllArgsConstructor
@RestController
public class IngestController {

    private final SourceRegistry sourceRegistry;
    private final ProviderAdapters providerAdapters;
    private final EventService eventService;


    @PostMapping("/ingest/{sourceId}")
    ResponseEntity<Void> receive(@PathVariable String sourceId,
                                 @RequestBody byte[] body,
                                 @RequestHeader HttpHeaders headers,
                                 @RequestHeader Map<String, String> headerMap){

        //gives the box with source in it and the box name is "found"
        Optional<SourcesProperties.Source> found = sourceRegistry.find(sourceId);
        if (found.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        //Getting the actual source out of the box "found"
        SourcesProperties.Source source = found.get();

        //First we are getting the source of the provider and then the provider.
        Provider provider = source.provider();

        //We are passing the provider in the parameter and getting the provider adapter for that particular provider
        ProviderAdapter adapter = providerAdapters.forProvider(provider);

        //Verifying and checking if the signature is correct or not
        boolean signatureValid = adapter.verify(body, headers, source.secret());
        if (!signatureValid){
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        //Do we have an ID and a type?
        String eventType = adapter.eventType(headers);
        String eventId = adapter.eventId(headers);

        if(eventType == null || eventType.isBlank()){
            return ResponseEntity.badRequest().build();
        }

        if(eventId == null || eventId.isBlank()){
            return ResponseEntity.badRequest().build();
        }

        String textBody = new String(body, StandardCharsets.UTF_8);

        try {
            eventService.store(sourceId,eventId, eventType, textBody, headerMap);
        } catch (DataAccessException | TransactionException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        return ResponseEntity.ok().build();
    }
}

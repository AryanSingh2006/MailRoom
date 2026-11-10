package com.example.mailroom.events;

import lombok.AllArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;

@Service
@AllArgsConstructor
public class EventService {

    private static final String DEDUPE_CONSTRAINT = "events_source_provider_event_uk";
    private final EventRepository eventRepository;

    public SaveResult store(String sourceId, String providerEventId, String eventType, String body, Map<String,String> headers){
        Event event = new Event(sourceId,providerEventId,eventType,body,headers, Instant.now());
        try {
            //flush = don't wait
            eventRepository.saveAndFlush(event);
            return SaveResult.STORED;
        }catch (DataIntegrityViolationException e) {
            // Was it the duplicate rule?
            if (isDuplicate(e)) {
                return SaveResult.DUPLICATE;
            }
            throw e;
        }
    }

    // Analogy: e is the envelope saying "REJECTED"; the letter inside names the rule.
    private boolean isDuplicate(DataIntegrityViolationException e) {
        // Step 1: open the envelope and take out the letter inside.
        Throwable cause = e.getCause();

        // Step 2: is the letter about a broken rule? If not, it can't be our duplicate.
        if (!(cause instanceof ConstraintViolationException)) {
            return false;
        }

        // Step 3: we just proved it IS a rule letter, so tell Java to read it as one (a cast).
        ConstraintViolationException violation = (ConstraintViolationException) cause;

        // Step 4: read which rule failed, e.g. "events_source_provider_event_uk".
        String failedConstraint = violation.getConstraintName();

        // Step 5: true only if it was our duplicate rule.
        return DEDUPE_CONSTRAINT.equals(failedConstraint);
    }
}

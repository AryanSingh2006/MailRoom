package com.example.mailroom.events;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;

@Entity
@Table(name = "events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Event {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private String sourceId;

    @Column(nullable = false, updatable = false)
    private String providerEventId;

    @Column(nullable = false, updatable = false)
    private String eventType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EventState state;

    @Column(nullable = false)
    private String body;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private Map<String,String> headers;

    @Column(nullable = false, updatable = false)
    private Instant receivedAt;

    public Event(String sourceId, String providerEventId, String eventType, String body, Map<String, String> headers, Instant receivedAt) {
        this.sourceId = sourceId;
        this.providerEventId = providerEventId;
        this.eventType = eventType;
        this.body = body;
        this.headers = headers;
        this.receivedAt = Instant.now();
        this.state = EventState.WAITING;
    }
}
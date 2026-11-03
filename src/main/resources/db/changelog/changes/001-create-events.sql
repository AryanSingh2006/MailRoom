--liquibase formatted sql

--changeset aryan:001-create-events
CREATE TABLE events (
    id                bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source_id         text        NOT NULL,
    provider_event_id text        NOT NULL,
    event_type        text        NOT NULL,
    state             text        NOT NULL,
    body              text        NOT NULL, -- D28: raw text, exactly as received
    headers           jsonb       NOT NULL, -- D29
    received_at       timestamptz NOT NULL,
    CONSTRAINT events_state_check
        CHECK (state IN ('WAITING', 'CLAIMED', 'DELIVERED', 'DEAD')), -- D31
    CONSTRAINT events_source_provider_event_uk
        UNIQUE (source_id, provider_event_id) -- D4 + D26: duplicate guard

);

CREATE INDEX events_received_at_id_idx
    ON events (received_at DESC, id DESC); -- D33: newest-first pages
--rollback DROP TABLE events;

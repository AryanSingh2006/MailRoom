# MailRoom
Mailroom is an inbound webhook gateway that solves reliable webhook delivery. It verifies each webhook’s HMAC signature, deduplicates on the provider’s event ID, and persists the event in PostgreSQL before acknowledging with a 200. Background workers then claim events from a Postgres table used as a queue and forward them to the destination, with leases, retries with exponential backoff, and a dead-letter state for events that keep failing. The guarantee is at-least-once delivery, so the destination is expected to be idempotent.
# Workflow
![Workflow](workflow.png)
# State Flow
![State Flow Diagram](state_flow.png)

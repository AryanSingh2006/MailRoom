# Mailroom: Decisions

Phase 2 (workflow) and Phase 3 (Stage 1 data model). Each entry: the decision, why, the alternatives rejected and why, and what would make us revisit it.

---

## D1: Verify the signature before the duplicate check
- **Why:** Until the signature passes, the request comes from a stranger. Fakes should be rejected cheaply, in memory, without touching the database or learning which event IDs exist.
- **Rejected:** Duplicate lookup first. It saves one signature computation on duplicates, but every fake request costs a database query, and a fake carrying a real event ID would get "200, already have it".
- **Revisit if:** Realistically never.

## D2: A duplicate event gets 200 and is not saved again
- **Why:** To the provider, a status code answers one question: "do I need to send this again?" We already hold the event, so the honest answer is 200.
- **Rejected:** 409 Conflict. Providers treat any non-2xx as a failure and keep retrying, and may eventually disable the webhook.
- **Revisit if:** A provider documents a special code for duplicates.

## D3: A bad or missing signature gets 401 and nothing is stored
- **Why:** The request is not authenticated.
- **Rejected:** 400 (suggests the request is malformed). 403 (suggests the sender is known but not allowed).
- **Revisit if:** A provider's docs require a specific code.

## D4: Duplicates are prevented by a unique constraint on the provider's event ID
- **Why:** "Look, then save" is a check-then-act race. Two identical events arriving at the same moment both see "not there" and both save. The database must refuse the second save.
- **Rejected:** Handling one request at a time (slow, and breaks with two app copies). A lock in Java code (only works inside one app copy). Serializable transactions (they work, but need extra retry logic).
- **Revisit if:** We ever dedupe on something that is not a single stored value.
- **Refined by D26:** the key is (source, provider event ID), not the provider event ID alone.

## D5: If the save fails, reply 503 and store nothing
- **Why:** The provider retries later, so the event survives our outage. We never say 200 for something we did not store.
- **Rejected:** Replying 200 and keeping the event in memory (lost on restart, and a lie to the provider). 500 (works, but hides that the fault is temporary).
- **Revisit if:** A provider treats 503 differently from other 5xx codes.

## D6: A claim is a lease: owner plus expiry time
- **Why:** A worker that dies after claiming must not hold the event forever. An expired lease makes the event claimable again.
- **Rejected:** Owner only (events stuck forever). A database lock held during the HTTP send (ties up a connection for seconds). Heartbeats (extra machinery for the same result).
- **Revisit if:** Delivery times vary so much that a fixed expiry is hard to choose.

## D7: Claiming is atomic, and other workers skip locked rows
- **Why:** Two workers must never claim the same event. Find-and-mark happens as one database step, with no gap between them.
- **Rejected:** Look, then mark (a race). Lock and make other workers wait (wastes workers). A conditional mark with a check afterwards (works, but workers keep colliding on the same row).
- **Revisit if:** The queue moves out of Postgres (out of scope).

## D8: The retry time ("do not try before") is stored on the event row
- **Why:** A scheduled retry must survive worker crashes and restarts. Any worker can pick it up later.
- **Rejected:** A worker that sleeps and then resends, or an in-memory timer. Both are lost on a crash, and a sleeping worker does no other work.
- **Revisit if:** Never, while Postgres is the queue.

## D9: Backoff: the wait grows after each failure
- **Why:** A short blip recovers fast, and a long outage is not hammered every few seconds.
- **Rejected:** Retrying immediately (hits a server that is still down). A fixed wait (either too slow for blips or too aggressive for outages).
- **Revisit if:** A destination needs a specific schedule. Exact numbers are decided in Stage 2.

## D10: Every delivery attempt is its own log record, never changed afterwards
- **Why:** Gives the full history of each event for debugging and for the inspector.
- **Rejected:** Only a counter and the last error on the event (overwrites earlier failures).
- **Revisit if:** Log volume becomes a storage problem.

## D11: After the last allowed attempt, the event becomes dead
- **Why:** Dead does not mean deleted. The event stays stored with its full history. Workers stop trying, and a human sees it and replays it once the cause is fixed.
- **Rejected:** Retrying forever (hides the outage and never ends). Deleting the event (loses a payment event).
- **Revisit if:** Dead events pile up and need automatic re-queueing.

## D12: Only failures that could succeed later are retried
- **Why:** The same body gives the same 4xx, so retrying it is pointless.
  - Retried: 5xx, timeout, no connection, 408, 429.
  - Dead immediately: any other 4xx.
- **Rejected:** Retrying every non-2xx the same way (wastes the whole schedule on hopeless events).
- **Revisit if:** Destinations often return 4xx for temporary reasons.

## D13: Replay sets a dead event back to waiting; it does not send directly
- **Why:** There is one delivery path for everything, so leases, retries, backoff and logging all apply to replayed events. Replay gives the event fresh attempts, sets its retry time to now, and keeps the old history.
- **Rejected:** The replay request sending to the destination itself (a second delivery path that skips the lease, and the user's button hangs on a slow destination). Keeping the old attempt count (the event would go dead again immediately).
- **Revisit if:** Users need "send once now and show me the result" for debugging.

## D14: The HTTP call to the destination has a timeout shorter than the lease
- **Why:** The lease clock cannot tell a dead worker from one that is waiting. The timeout makes sure a living worker always finishes before its lease expires, so a second worker never sends the same event while the first is still waiting.
- **Rejected:** No timeout (often the default; a hung destination keeps a worker busy forever). A very long lease (events from crashed workers wait needlessly). Lease renewal while waiting (extra machinery).
- **Revisit if:** Some destination really needs minutes to respond.

## D15: Decide writes the state only if the worker still owns the event
- **Why:** A worker whose lease expired must not overwrite the current owner's result ("last writer wins"). A worker that has lost ownership still logs its attempt, but leaves the state alone.
- **Rejected:** Writing without checking (wrong states, extra sends, delivered events shown as dead). Letting any 2xx always set delivered (saves one resend, but adds a special case to a rare path).
- **Revisit if:** Stale workers become common.

## D16: One events module owns the event and attempt tables and every state change
- **Why:** State rules (owner-only writes, replay only from allowed states, delivered never goes back) must live in one place. Ingest, worker and inspector ask the events module; they never write those tables directly.
- **Rejected:** Each station writing directly (rules copied into three places drift apart, causing illegal states and double sends). Splitting tables by station (all three change the same row's state).
- **Revisit if:** Realistically never, in a monolith.

## D17: Sources (provider type, secret, destination URL) live in env config for V1
- **Why:** One user and a few sources that rarely change. No settings screen or endpoints to build, and secrets stay out of the database.
- **Rejected:** A sources table managed from the dashboard (extra screens and endpoints, plus protection for secrets stored in the database).
- **Revisit if:** Sources change often, or there is more than one user.

## D18: Replay is allowed only on dead and delivered events
- **Why:** Retries failures, and recovers when the destination loses data. Replaying a waiting or claimed event would double-send an event already in progress, so that is refused with a conflict error.
- **Rejected:** Dead only (no recovery from data loss at the destination). Any state (double sends).
- **Revisit if:** Users replay delivered events by accident; add a confirmation step.

## D19: The ingest endpoint is `POST /ingest/{sourceId}`
- **Why:** Mailroom must pick the right secret and event ID location before trusting anything in the request. The path is known up front.
- **Rejected:** One endpoint per provider type (cannot tell two accounts of the same provider apart). Source inside the body (circular: the body cannot be trusted until it is verified). Custom header (providers do not allow custom headers).
- **Revisit if:** Realistically never.

## D20: An unknown source gets 404, with no signature check and nothing stored
- **Why:** There is no secret to check against. A fast, cheap rejection that also exposes typos in the provider's webhook URL.
- **Rejected:** 401 (hides which sources exist, but source IDs are not secrets). 400 (suggests the request was malformed).
- **Revisit if:** Source IDs need to be secret (multi-user).

## D21: `GET /api/events` returns a page of event summaries, newest first
- **Why:** Each row has received time, source, event type, provider event ID and state. Attempt count is added in Stage 2. Small and fast, with exactly what you need to spot a problem.
- **Rejected:** Returning full events with bodies (large, and unreadable 20 at a time).
- **Revisit if:** Users always need another field at a glance.

## D22: Page-number pagination (`?page=0&size=20`, size capped at 100)
- **Why:** 50,000 rows would freeze the browser. Simple, and supported directly by Spring Data.
- **Rejected:** Cursor pagination (stable while new events arrive, but harder to build; the occasional duplicate row is acceptable for one user).
- **Revisit if:** Deep pages get slow, or duplicate rows become annoying.

## D23: `GET /api/events/{id}` returns one event in full: summary fields, raw body and received headers
- **Why:** Debugging "what did the provider actually send?" The path uses Mailroom's own ID, because provider event IDs are only unique within one source.
- **Rejected:** Storing only the body (loses metadata some providers send only in headers). The provider's ID in the path (not unique across sources).
- **Revisit if:** Headers take meaningful storage space.

## D24: Dashboard login uses a server session cookie (Spring Security), for a single user defined in env
- **Why:** `POST /api/login` checks the username and the hashed password from config, then sets an HttpOnly session cookie. `POST /api/logout` ends the session. All of `/api/**` requires it; `/ingest/**` never does, because providers cannot log in and their signature is their proof.
- **Rejected:** JWT (stateless benefits are not needed for one app; token storage and logout problems). HTTP Basic (password on every request, no logout). A users table with signup (out of scope).
- **Revisit if:** React is hosted on a different domain from the API, or more than one user is needed.

---

# Phase 3: Stage 1 data model

## D25: The Stage 1 events table has no lease or retry columns; ingest inserts every event as `waiting`
- **Why:** No Stage 1 code reads lease owner, lease expiry, retry time or attempt count. Inserting as `waiting` means Stage 2 workers will pick up every event Stage 1 stored.
- **Rejected:** Adding all columns now (unused columns go stale before any code relies on them, and cannot be defended).
- **Revisit if:** Never. Stage 2 adds them with a migration.

## D26: The duplicate key is (source, provider event ID), not provider event ID alone
- **Why:** Provider IDs are unique only within one account. Two GitHub sources can both send ID `123`.
- **Rejected:** Provider ID alone. The second source's real event looks like a duplicate, gets 200 (D2), and is never resent: silent loss.
- **Revisit if:** Never.

## D27: The signature is not stored in its own column
- **Why:** It is checked before the insert (D1). After that no code reads it, and it is already kept inside the stored headers.
- **Rejected:** A signature column (duplicate data, no reader).
- **Revisit if:** Stored events ever need to be re-verified.

## D28: The body is stored as text, exactly as received
- **Why:** D23 answers "what did the provider actually send?" `jsonb` rewrites the body: it drops whitespace, reorders keys and keeps only the last of any duplicate key. It also rejects anything that is not JSON, so a form-encoded webhook would fail the insert, get 503 (D5) on every retry, and the provider would eventually disable the webhook.
- **Rejected:** `jsonb` (queryable fields, but changes the evidence and rejects non-JSON). `bytea` (exact bytes, but unreadable in psql and needs decoding for the inspector).
- **Revisit if:** We need to query inside bodies. Then add a separate parsed copy, and keep the raw text.

## D29: Headers are stored as `jsonb` (header name to value)
- **Why:** They are only displayed and looked up by name. Key order does not matter for headers.
- **Rejected:** One text blob (hard to show a single header). A separate headers table (extra table for display-only data).
- **Revisit if:** Repeated header names matter. Then store each value as a list.

## D30: Every Stage 1 column is NOT NULL
- **Why:** Every accepted webhook has all of them. An empty body is an empty string, not NULL. A NULL source or provider event ID would also break D26: in a Postgres unique constraint, two NULLs are never equal, so duplicates with a NULL key would both be saved.
- **Rejected:** A nullable body or event type ("nothing" and "empty" become two different things to handle everywhere).
- **Revisit if:** A provider sends events with no type. Then only `event_type` becomes nullable.

## D31: `state` may only hold `waiting`, `claimed`, `delivered` or `dead` (check constraint)
- **Why:** A typo such as `WAITING` would be stored without complaint and the row would never match the claim rule: an event stuck forever, with no error.
- **Rejected:** Free text (typos stored silently). A Postgres enum type (works, but changing its values needs `ALTER TYPE`; a check constraint is simpler to change).
- **Revisit if:** States change often enough that a lookup table is easier.

## D32: `id` is a `bigint` generated by the database
- **Why:** Small, fast to index, ordered. It only appears behind login (D24).
- **Rejected:** UUID (hard to guess and can be made in Java before the insert, but larger, and neither benefit is needed with one logged-in user).
- **Revisit if:** IDs are exposed publicly, or must be created outside the database.

## D33: An index on `received_at` (newest first), with `id` as tiebreaker
- **Why:** D21 sorts by received time. Without an index, Postgres reads every row and sorts them all on each page load: fine at 100 rows, slow at 50,000. Two events can share a timestamp, so `id` keeps the order stable between pages.
- **Rejected:** No index (slow at scale). An index on `state` (no Stage 1 query filters by state). A separate dedupe index (the D26 unique constraint already creates one).
- **Revisit if:** The inspector filters by source or state. Then add a combined index.

---

## Event states
- **waiting:** a worker may claim it once its retry time has passed.
- **claimed:** a worker holds a lease. If the lease has expired, the event is claimable again. It does not go back to waiting.
- **delivered:** finished.
- **dead:** workers have given up. Only a human replay moves it back to waiting.

## Claim rule (Stage 2)
A worker may claim a row if: it is `waiting` and its retry time has passed, **or** it is `claimed` and its lease expiry has passed.

## Stage 1 `events` table

| column | holds | type | rules | needed by |
|---|---|---|---|---|
| `id` | Mailroom's own ID | bigint, DB-generated | primary key | D23, D32 |
| `source_id` | configured source | text | not null | D19, D21, D26 |
| `provider_event_id` | provider's event ID | text | not null | D4, D21, D26 |
| `event_type` | e.g. `push`, `payment.captured` | text | not null | D21 |
| `state` | lifecycle state | text | not null, one of four (D31) | D21, D25 |
| `body` | raw body as received | text | not null | D23, D28 |
| `headers` | received headers | jsonb | not null | D23, D29 |
| `received_at` | when Mailroom received it | timestamptz | not null | D21, D33 |

- Unique: (`source_id`, `provider_event_id`), D26.
- Index: (`received_at` newest first, `id`), D33.
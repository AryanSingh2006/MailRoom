# Mailroom: Decisions

Phase 2 (workflow), Phase 3 (Stage 1 data model) and the Stage 1 build. Each entry: the decision, why, the alternatives rejected and why, and what would make us revisit it.

State names are stored in uppercase (D34): `WAITING`, `CLAIMED`, `DELIVERED`, `DEAD`. Lowercase in older prose below means the same states.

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

## D25: The Stage 1 events table has no lease or retry columns; ingest inserts every event as `WAITING`
- **Why:** No Stage 1 code reads lease owner, lease expiry, retry time or attempt count. Inserting as `WAITING` means Stage 2 workers will pick up every event Stage 1 stored.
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

## D31: `state` may only hold `WAITING`, `CLAIMED`, `DELIVERED` or `DEAD` (check constraint)
- **Why:** Postgres text comparison is case-sensitive. A wrong value such as `waiting` or `pending` would be stored without complaint (NOT NULL only stops empty values) and the row would never match the claim rule: an event stuck forever, with no error. The constraint makes the bad insert fail loudly on the first test.
- **Rejected:** Free text (wrong values stored silently). A Postgres enum type (works, but changing its values needs `ALTER TYPE`; a check constraint is simpler to change).
- **Revisit if:** States change often enough that a lookup table is easier.

## D32: `id` is a `bigint` generated by the database
- **Why:** Small, fast to index, ordered. It only appears behind login (D24).
- **Rejected:** UUID (hard to guess and can be made in Java before the insert, but larger, and neither benefit is needed with one logged-in user; random v4 UUIDs also slow index inserts).
- **Revisit if:** IDs are exposed publicly, or must be created outside the database. Then use UUID v7 (`uuidv7()` in Postgres 18).

## D33: An index on `received_at` (newest first), with `id` as tiebreaker
- **Why:** D21 sorts by received time. Without an index, Postgres reads every row and sorts them all on each page load: fine at 100 rows, slow at 50,000. Two events can share a timestamp, so `id` keeps the order stable between pages.
- **Rejected:** No index (slow at scale). An index on `state` (no Stage 1 query filters by state). A separate dedupe index (the D26 unique constraint already creates one).
- **Revisit if:** The inspector filters by source or state. Then add a combined index.

## D34: State is a Java enum, stored by name, in uppercase everywhere
- **Why:** The enum makes typos impossible in Java code. Storing by name (`EnumType.STRING`) writes `WAITING` and so on, which matches D31 and every SQL query exactly, with nothing to translate. The enum guards the Java path; D31 guards every other writer (psql, migrations, scripts). Both are kept.
- **Rejected:** `EnumType.ORDINAL` (stores 0 to 3; reordering the enum silently changes the meaning of every stored row). Lowercase in the database plus a JPA converter (one extra class to write and test, which can drift from the enum, for no gain). The enum alone without D31 (does not stop writes from outside Java).
- **Revisit if:** Never, in practice.

---

# Stage 1 build

## D35: Postgres runs locally in Docker, defined in `compose.yaml` in the repo
- **Why:** The same Postgres on the laptop, in CI and in deployment. One command starts it (`docker compose up -d`), and it can be wiped and recreated in seconds. The setup is written down in the repo, not remembered.
- **How it works:** A named volume keeps the data when the container is removed (`docker compose down`); only `down -v` deletes it. Port mapping `5432:5432` lets Spring on the laptop reach `localhost:5432`. User, password and database come from env vars, which Postgres reads only on first start with an empty volume. `restart: unless-stopped`.
- **Rejected:** Postgres installed directly on Windows (version drifts from CI and deployment, hard to reset). One long `docker run` command (saved nowhere, retyped wrong). The Docker Hub example file (no port mapping, so the laptop app cannot connect; no named volume; an adminer UI that takes port 8080, which is Spring's port).
- **Revisit if:** Spring Boot also runs in a container. Then it connects to `db:5432` (the service name), because `localhost` inside a container means that container. Credentials move out of the file before deployment.

## D36: The image is pinned to a major version (`postgres:18`), and the volume is mounted at `/var/lib/postgresql`
- **Why:** With no tag, Docker uses `latest`, which jumps to the next major version on its own. Postgres then refuses to start on the old data files in the volume. A major-version pin still gets minor bug and security fixes (18.6 to 18.7).
- **Volume path:** From Postgres 18, the image keeps its data under `/var/lib/postgresql`. Versions 17 and older use `/var/lib/postgresql/data`. Mounting the wrong path can lose data silently, with no error.
- **Rejected:** `latest` (breaks on a random day). An exact pin such as `18.6` (misses fixes).
- **Revisit if:** We upgrade to 19. That needs a dump and restore, not just a tag change, and the volume path must be checked again.

## D37: `spring.jpa.open-in-view=false`
- **Why:** When it is on (Spring Boot's default), a request holds its database connection from the first query until the response is fully written. Connections come from a small shared pool, which Stage 2 workers will share with ingest. When it is off, the connection goes back as soon as the database work in the service ends. It also makes lazy-loading mistakes fail loudly (`LazyInitializationException`) instead of firing hidden queries from the controller.
- **Rejected:** Leaving the default (startup warning, connections held longer than needed, hidden queries).
- **Revisit if:** Realistically never, for a JSON API.

## D38: Schema changes are Liquibase changesets written in formatted SQL, run automatically on app startup
- **Why:** Mailroom's schema lives in three places (laptop, CI, deployment) and changes over time (D25: Stage 2 adds columns). Liquibase records each applied changeset in `DATABASECHANGELOG`, so every database gets exactly the missing changes with no human involved. An empty CI database gets the whole schema on first start. `DATABASECHANGELOGLOCK` stops two app copies from migrating at once. Formatted SQL keeps D31 and D33 as SQL we wrote and can defend.
- **Rules:** One file per change (`001-...`, `002-...`), each added to the master changelog in order. A changeset that has run anywhere other than your own laptop is never edited; fix it with a new changeset. Editing it changes its checksum, and Liquibase refuses to start. Never rename or move a file that has run: the path is part of the changeset's identity.
- **Rejected:** `ddl-auto` create/update (cannot create D31 or D33, keeps no history). A hand-run SQL script (no record of which database got which change). Flyway (solves the same problem equally well with plain SQL; Liquibase chosen as the tiebreaker because it is what I'll meet at work and want to understand). Liquibase XML/YAML change types (the SQL is generated for you and hidden; the free edition has no check-constraint change type).
- **Revisit if:** Never in V1. Mailroom only runs on Postgres.

## D39: The ingest controller takes the body as `@RequestBody byte[]`, verifies the HMAC on those bytes, and only then decodes them to text
- **Why:** The HMAC is computed over the exact bytes the provider sent (D1). Any parsing or re-encoding changes bytes (whitespace, key order, dropped fields, re-escaped characters) and breaks the check. After verification, the bytes are decoded to text for storage (D28).
- **Also:** A request body is a stream that can be read only once. Nothing (for example a logging filter) may read the `/ingest/**` body before the controller, or the controller gets an empty body and every real webhook fails with 401.
- **Rejected:** `@RequestBody SomeObject` (parsed and re-serialized, so the bytes differ). `@RequestBody String` (decoded to text before our code runs). Reading `HttpServletRequest.getInputStream()` by hand (works, but more code for the same bytes).
- **Revisit if:** We need body logging. Then use a caching request wrapper, and exclude `/ingest/**` or make the filter run after the bytes are cached.

## D40: Code is organised by feature (one package per module), not by layer
- **Why:** D16 says only the events module touches the events table. A package-private repository makes the compiler enforce that, which only works if the entity, repository and service share one package. Packages so far: `events`, `sources`; later `ingest`, `delivery`, `inspector`.
- **Rejected:** Layer packages (controller/service/repository). Familiar, but every class must be public, so any module can write any table directly.
- **Revisit if:** A module grows too big for one package. Split it into sub-packages and keep a single public service as its entry point.

## D41: `spring.jpa.hibernate.ddl-auto=validate`
- **Why:** Hibernate checks at startup that every entity field matches a real column. A mismatch (for example a field `sourceID`, which maps to `source_i_d`) stops the app and names the column, instead of failing on the first real webhook.
- **Rejected:** No check (bugs surface late). `update`/`create` (Hibernate would change the schema behind Liquibase's back, D38).
- **Revisit if:** Never.

## D42: Sources are bound with `@ConfigurationProperties`; secrets come from env vars; the app refuses to start if a source is incomplete
- **Why:** D17 puts sources in config. Binding to a record gives typed access (`provider` is an enum, so a typo fails at startup). `SourceRegistry` checks every source once, so a missing secret becomes a clear boot failure instead of every webhook failing with 401. Only source IDs are logged, never secrets. The destination URL is not added yet: no Stage 1 code reads it (same reasoning as D25).
- **Rejected:** `@Value` per key (doesn't fit a variable number of sources). Secrets written in `application.properties` (they end up in git).
- **Revisit if:** Sources move to the database (multi-user).

## D43: The `Event` entity has getters but no setters, and one constructor that always sets `WAITING`
- **Why:** The body and headers are evidence (D23, D28) and must never change. State changes have rules (D15, D16, D18) and will be named methods inside the events module. With setters, any code could change a field, and Hibernate's dirty checking would silently write it to the database at the end of the transaction. All columns except `state` are `updatable = false`. The no-arg constructor is `protected` (JPA needs it; our code must not use it).
- **Rejected:** Lombok `@Setter` and `@AllArgsConstructor` (any caller could pass any `id` or `state`, skipping D25).
- **Revisit if:** Never.

---

## Event states
- **WAITING:** a worker may claim it once its retry time has passed.
- **CLAIMED:** a worker holds a lease. If the lease has expired, the event is claimable again. It does not go back to WAITING.
- **DELIVERED:** finished.
- **DEAD:** workers have given up. Only a human replay moves it back to WAITING.

## Claim rule (Stage 2)
A worker may claim a row if: it is `WAITING` and its retry time has passed, **or** it is `CLAIMED` and its lease expiry has passed.

## Stage 1 `events` table

| column | holds | type | rules | needed by |
|---|---|---|---|---|
| `id` | Mailroom's own ID | bigint, DB-generated | primary key | D23, D32 |
| `source_id` | configured source | text | not null | D19, D21, D26 |
| `provider_event_id` | provider's event ID | text | not null | D4, D21, D26 |
| `event_type` | e.g. `push`, `payment.captured` | text | not null | D21 |
| `state` | lifecycle state | text | not null, one of four uppercase values (D31, D34) | D21, D25 |
| `body` | raw body as received | text | not null | D23, D28 |
| `headers` | received headers | jsonb | not null | D23, D29 |
| `received_at` | when Mailroom received it | timestamptz | not null | D21, D33 |

- Unique: (`source_id`, `provider_event_id`), D26.
- Index: (`received_at` newest first, `id`), D33.
- Created by Liquibase changeset `001-create-events` (D38).
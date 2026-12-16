# Messaging Service Extraction — Design

**Status:** proposed 2026-12-08. Requirement `NFR-52`, scheduled in the new
**Wave 4.6**, directly after Wave 4.5 (see [Scheduling](#scheduling)). Nothing
here is built yet.

**Not sourced from `task.pdf`.** Added deliberately. Wave 4.5 enforces module
boundaries inside one deployable and stops there (`ARCHITECTURE.md` §13.1). This
takes one step further: one module runs as a separately deployed container, and
the two sides exchange events over a message broker in both directions. The
point is to practise what a split actually costs (a broker, at-least-once
delivery, idempotent consumers, contracts between deployables, tracing across
processes) on one small module, rather than splitting everything at once
(`FUTURE_RELEASES.md`, "Complete the migration to microservices").

---

## 1. Goal and scope

**Goal:** the `message` module's delivery side (the channel senders) runs as its
own Spring Boot application in its own container. The core application asks it
to send a message by publishing an event to a queue, and it reports the outcome
by publishing an event to a second queue. Both directions are asynchronous
(**"two-way" event notification**).

**Why `message`:**
- **It's already event-driven at its edge.** `auth.VerificationEmailListener`
  reacts to `CustomerRegisteredEvent`/`VerificationEmailRequestedEvent` and calls
  `MessageService`, which is the only call that crosses the new boundary.
- **It's two-way by nature.** A request goes out, and a delivery outcome
  (sent or failed) comes back, which core already audits
  (`EMAIL_VERIFICATION_SENT`/`SEND_FAILED`, `NFR-34`).
- **It needs nothing from the database.** The senders hold no state, so the new
  service needs no database of its own. "A database per service" stays out of
  scope.
- **The alternative, payment, isn't built yet.** `PaymentController` stays
  `@Hidden` until `FR-12` (Wave 6). Extracting it now would mean extracting
  stubs.

**In scope:**
- The new `messaging-service` deployable.
- Two queues (plus dead-letter queues) on SQS, with ElasticMQ standing in for
  SQS locally and in tests.
- Core's outbound path via Spring Modulith's event externalization, and its
  inbound result listener.
- The `message_requests` correlation table in core.
- Container images for both deployables, Compose wiring, CI for both, and a
  round-trip smoke test.

**Out of scope (still `FUTURE_RELEASES.md`):**
- Extracting any other module.
- A database per service.
- An API gateway or service discovery.
- Payment webhooks.
- Automatic retry of failed sends (the tabled verification-email reliability
  ideas). This NFR makes them easier but doesn't build them.

---

## 2. Shape

```mermaid
flowchart LR
    subgraph core["subscribe-master (core app container)"]
        A["auth<br/>VerificationEmailListener"] -->|"MessageService.send()"| M["message (API side)<br/>records message_requests,<br/>publishes MessageRequested"]
        M --> R[("event_publication<br/>(Modulith registry, NFR-28)")]
        L["message<br/>result listener"] -->|"MessageDeliveryCompleted<br/>(in-process event)"| A2["auth<br/>audits SENT / SEND_FAILED"]
    end

    R -->|"externalized"| Q1[["SQS: message-requested"]]
    Q1 --> S["messaging-service container<br/>dispatcher + ChannelSenders<br/>(EmailSender, later SmsSender)"]
    S -->|"SMTP"| MP["Mailpit (local) / SMTP provider"]
    S -->|"MessageDeliveryResult"| Q2[["SQS: message-delivery-result"]]
    Q2 --> L

    Q1 -.->|"after 3 receives"| D1[["message-requested-dlq"]]
    Q2 -.->|"after 3 receives"| D2[["message-delivery-result-dlq"]]
```

```mermaid
sequenceDiagram
    participant Auth as auth (core)
    participant Msg as message (core)
    participant DB as Postgres
    participant Q1 as message-requested
    participant Svc as messaging-service
    participant Q2 as message-delivery-result

    Auth->>Msg: send(OutboundMessage, context)
    Msg->>DB: insert message_requests (PENDING) + event_publication, one transaction
    Msg-->>Auth: requestId (returns at once)
    Msg->>Q1: externalize MessageRequested (after commit, retried by the registry)
    Q1->>Svc: receive
    Svc->>Svc: dispatch to ChannelSender (SMTP)
    Svc->>Q2: MessageDeliveryResult (SENT or FAILED)
    Svc->>Q1: acknowledge (delete) only after the result is sent
    Q2->>Msg: receive
    Msg->>DB: UPDATE message_requests SET status = … WHERE id = ? AND status = 'pending'
    Msg->>Auth: MessageDeliveryCompleted (only if the update changed a row)
    Auth->>DB: audit EMAIL_VERIFICATION_SENT / SEND_FAILED
```

### Registration's verification email, end to end

What changes for `FR-30` (and `FR-40`'s resend, which uses the same listener).
Before this NFR, the SMTP send and its audit row both ran on the request thread
inside `VerificationEmailListener`, and the response waited for them. After it:

```mermaid
sequenceDiagram
    autonumber
    actor C as Customer
    participant API as AuthController / AuthService (core)
    participant V as VerificationEmailListener (auth)
    participant MS as MessageService (message, core)
    participant DB as Postgres
    participant Q1 as SQS message-requested
    participant S as messaging-service
    participant SMTP as SMTP (Mailpit locally)
    participant Q2 as SQS message-delivery-result
    participant RL as Result listener (message, core)
    participant A as Outcome auditor (auth)

    C->>API: POST /api/v1/auth/register
    API->>DB: insert customer + hashed token, audit REGISTERED, publish CustomerRegisteredEvent
    Note over API,DB: commit
    API->>V: CustomerRegisteredEvent (AFTER_COMMIT)
    V->>MS: send(OutboundMessage with link, context: EMAIL_VERIFICATION, customerId, ip)
    MS->>DB: insert message_requests (pending) + event_publication
    MS-->>V: requestId
    API-->>C: 201 Created (no SMTP wait)
    DB-->>Q1: registry externalizes MessageRequested
    Q1->>S: deliver
    S->>SMTP: send email
    alt delivered
        S->>Q2: MessageDeliveryResult SENT
    else permanent rejection
        S->>Q2: MessageDeliveryResult FAILED (rejected_recipient)
    else transient failure
        S--xQ1: no ack, so redelivered (DLQ after 3 receives, row stays pending)
    end
    S->>Q1: ack (delete) after the result is published
    Q2->>RL: deliver
    RL->>DB: UPDATE message_requests … WHERE status = 'pending'
    RL->>A: MessageDeliveryCompleted (first delivery only)
    A->>DB: audit EMAIL_VERIFICATION_SENT or EMAIL_VERIFICATION_SEND_FAILED
    C->>API: GET /api/v1/auth/verify-email?token=… (unchanged)
```

What stays the same for the customer: a 201 (a 202 for a resend), one email
with the same text and link, and `FR-40`'s resend as the recovery path. What
changes: the response no longer waits for SMTP, and the send's audit row
appears seconds later rather than before the response.

---

## 3. Deployables and build layout

- **Core stays where it is.** The root `pom.xml` and `src/` don't move. Wave 4.5's
  "single Maven artifact" scope stays true for core.
- **`messaging-service/` is a sibling Maven project** in the same repository, with
  its own `pom.xml`, built with the root's Maven wrapper (`./mvnw -f
  messaging-service/pom.xml verify`). It uses the same Java and Spring Boot
  versions as core.
  - **Rejected: turning the root into a multi-module aggregator.** It would move
    every file under `src/` and touch the coverage gate, Spotless ratchet, CI and
    IntelliJ setup for no gain. That's a bigger change than this NFR needs.
- **`messaging-service` takes over from core:**
  - `message.internal` (`DefaultMessageService`'s dispatching, `ChannelSender`);
  - `message.email` (`EmailSender`, `EmailProperties`), with their tests;
  - the `spring.mail.*` and `app.mail.*` configuration, plus the SMTP credentials
    in Vault (`ARCHITECTURE.md` §9). Core no longer needs a mail server.
- **Core keeps the `message` module's public API:** `MessageService`,
  `MessageChannel`, `OutboundMessage`. Callers don't change how they reach it,
  only what they get back (§5).
- **The contract** between the two is JSON, not a shared Java library. Each side
  has its own records. The canonical examples live in `contracts/messaging/`
  (one file per message type and version), and **both** projects have a contract
  test that deserializes every example and serializes its own record back to an
  equal document. A change to either side that breaks the other fails a build.
  - **Rejected: a shared `messaging-contract` jar.** It couples the two builds'
    release cycles, which is the coupling the split is meant to remove.
- **Images:** both are built with `spring-boot:build-image` (Cloud Native
  Buildpacks), not hand-written Dockerfiles. This also supplies `NFR-21`'s "an
  image for the application" prerequisite.

---

## 4. Queues and message contract

| Queue | Direction | Dead-letter queue | Consumer |
|---|---|---|---|
| `message-requested` | core → messaging-service | `message-requested-dlq` | messaging-service |
| `message-delivery-result` | messaging-service → core | `message-delivery-result-dlq` | core (`message` module) |

- **Standard queues, not FIFO.** Ordering between messages doesn't matter here,
  and FIFO's deduplication only covers a 5-minute window, so consumers have to
  be idempotent anyway.
- **Redrive after 3 receives** (`maxReceiveCount = 3`) into each DLQ. DLQ
  retention is 14 days, so a poisoned message can be inspected and replayed by
  hand.
- **Visibility timeout** is set above the slowest expected send (start at 60 s,
  with the SMTP timeout well under it), so a message isn't redelivered while it's
  still being processed.

**`MessageRequested` (schema version 1):**

| Field | Notes |
|---|---|
| `schemaVersion` | `1`. Consumers reject versions they don't know (→ DLQ). |
| `requestId` | UUID, also `message_requests.id`. The correlation id for the round trip. |
| `channel` | `EMAIL` now, `SMS` with `FR-37`. |
| `recipient` | Email address or E.164 number. PII: never logged (§9). |
| `subject` | Required for email. |
| `body` | Plain text. **May contain a raw token** (§9). |
| `requestedAt` | ISO-8601 UTC. |

**`MessageDeliveryResult` (schema version 1):**

| Field | Notes |
|---|---|
| `schemaVersion` | `1` |
| `requestId` | Echoed from the request. |
| `outcome` | `SENT` or `FAILED`. |
| `failureCategory` | When `FAILED`: `REJECTED_RECIPIENT`, `PROVIDER_UNAVAILABLE`, `INVALID_REQUEST` or `UNKNOWN`. A fixed set; never the raw SMTP message, which can echo the address. |
| `completedAt` | ISO-8601 UTC. |

The result deliberately carries **no recipient and no body.** Core already knows
what it asked for, through `requestId`.

---

## 5. Core, outbound: `MessageService.send`

- **`send` no longer delivers anything.** In one transaction it inserts a
  `message_requests` row (`pending`) and publishes `MessageRequested`, annotated
  `@Externalized("message-requested")`. Spring Modulith's event publication
  registry (adopted under `NFR-28`) stores the event in the same transaction, and
  externalization sends it to SQS after commit. A broker outage therefore delays
  the message but doesn't lose it, because the registry resubmits incomplete
  publications. This is the transactional outbox, using a table core already has
  by then.
- **Signature:** `UUID send(OutboundMessage message, MessageContext context)`.
  `MessageContext` holds `purpose` (e.g. `EMAIL_VERIFICATION`), the `customerId`
  it concerns and the requester's IP, which are needed to audit the outcome
  later. It returns the `requestId`.
- **`MessageDeliveryException` stops reaching callers.** A delivery failure now
  arrives later, as a result event (§7). `IllegalStateException` for "no sender
  for this channel" moves to the messaging service and becomes a `FAILED`
  result with `INVALID_REQUEST`.
- **`VerificationEmailListener` still runs after commit** (`FR-30`'s rule that
  an email is only sent for a saved token still holds). It now calls `send` and
  returns. It no longer audits anything itself. Registration and resend
  response times stop including the SMTP round trip. The listener's Javadoc
  already names this move as the fix; until then `FR-30`'s SMTP timeouts
  (#180) cap the round trip at about 5s per connect, read or write.

---

## 6. Messaging service

- **Stateless.** No database, no registry. One `@SqsListener` on
  `message-requested`.
- **Flow per message:**
  1. Validate the schema version and fields. An invalid message can't succeed on
     retry, so it's acknowledged with a `FAILED` / `INVALID_REQUEST` result where
     a `requestId` exists, or left to reach the DLQ where it doesn't.
  2. Dispatch to the `ChannelSender` for the channel. This is
     `DefaultMessageService`'s current logic, moved.
  3. Publish `MessageDeliveryResult` with `SqsTemplate`.
  4. Return normally, so Spring Cloud AWS deletes the request message
     (acknowledge on success). **Acknowledgement comes only after the result is
     sent.** If publishing the result fails, the listener throws and the request
     is redelivered.
- **Transient vs permanent failure:**
  - A permanent rejection (bad address) → `FAILED` result, acknowledged. Not
    retried.
  - A transient failure (SMTP unreachable) → throw, so SQS redelivers. After 3
    receives the request lands in the DLQ, and core's row stays `pending` (see
    §8).
- **Secrets:** reads its SMTP credentials from Vault the same way core does
  (`NFR-20`), with the same `optional:vault://` (dev) / `vault://` (prod) split.
- **Actuator:** `health`, `info` and `prometheus`, following `NFR-36`'s
  conventions, on its own management port.

---

## 7. Core, inbound: the result listener

- One `@SqsListener` on `message-delivery-result`, inside the core `message`
  module.
- **Idempotent by a conditional update:**
  `UPDATE message_requests SET status = :outcome, failure_category = …,
  completed_at = … WHERE id = :requestId AND status = 'pending'`.
  - One row changed → first delivery: publish the in-process
    `MessageDeliveryCompleted(requestId, purpose, customerId, requesterIp,
    outcome, failureCategory)` event.
  - Zero rows changed → a duplicate, or an unknown id: log at DEBUG (unknown ids
    at WARN), acknowledge, do nothing else.
- **`auth` audits from that event**, keeping `NFR-34`'s actions:
  `EMAIL_VERIFICATION_SENT` on `SENT`, `EMAIL_VERIFICATION_SEND_FAILED` on
  `FAILED`. `auth` never sees SQS. It reacts to a module event, as `NFR-28`
  prescribes.
- **Meaning change, recorded:** `EMAIL_VERIFICATION_SENT` used to be written in
  the same thread as the send. It's now written when the outcome arrives,
  usually within seconds. A customer row with `registered` but no outcome yet is
  normal for a moment, not a fault. `COMMON_QUERIES.md` §4's check gets a grace
  period.

---

## 8. Delivery guarantees and failure modes

Delivery is **at-least-once** in both directions. That's why both consumers have
to be idempotent and why the design accepts the duplicates listed below.

| What fails | What happens | Visible as |
|---|---|---|
| SQS down when core publishes | The registry keeps the publication incomplete and resubmits it (on restart, or on a schedule; see §11 open question 2). | `event_publication` rows with no `completion_date` |
| messaging-service down | Requests wait in `message-requested` and are processed when it returns. | Queue depth |
| SMTP down (transient) | Redelivered up to 3 times, then DLQ. Core's row stays `pending`. | DLQ depth; `pending` rows older than a few minutes |
| messaging-service crashes **after sending the email, before publishing the result** | The request is redelivered and **the email is sent twice.** Accepted: rare, harmless for a verification link, and fixing it needs the service to keep its own state. | Two emails; one result |
| Result published twice | The conditional update ignores the second one. | Nothing |
| core down when the result arrives | The result waits in its queue. | Queue depth |
| Malformed result | Redriven to `message-delivery-result-dlq`. | DLQ depth |

**No automatic "stuck `pending`" sweeper in this NFR.** A scheduled job to mark
old `pending` rows as `failed` needs ShedLock (`FR-21`, Wave 7). Until then, the
`COMMON_QUERIES.md` §5 query and the DLQ depth are the signal. It's recorded in
`FUTURE_RELEASES.md` under verification email reliability.

---

## 9. Sensitive data in flight

`NFR-28` already warns that the publication registry stores events as JSON, and
that `CustomerRegisteredEvent` carries a raw verification token. Externalizing
messages goes further: a verification (later, 2FA or reset) message's **body
contains the raw token or code**, and it now sits in `event_publication` and in
SQS until consumed.

**Accepted, with mitigations:**
- The renderer has to have the token, and a token is short-lived and
  single-use. The alternative, having messaging-service call core to mint the
  token at send time, puts a synchronous call back into core, which is what the
  split removes.
  - `FUTURE_RELEASES.md`'s "queue only the customer id, issue a fresh token at
    send time" rule was about *retrying* a failed send, and still applies there.
- `spring.modulith.events.completion-mode=delete`, so completed publications
  (and their payloads) are removed, not kept.
- SQS server-side encryption (SSE-SQS) is on in AWS (`NFR-21`), and the request
  queue's retention is short (1 day). Successfully processed messages are deleted
  on acknowledgement anyway.
- `message_requests` stores **neither recipient nor body.**
- Neither side ever logs a body or an unmasked recipient. `OutboundMessage`'s
  masking `toString()` carries over to messaging-service's record (`NFR-23`).
- The DLQs hold bodies for up to 14 days. Replaying or purging them is an
  ops task, covered in `ARCHITECTURE.md` §11.

---

## 10. Schema (core, `message` module)

One new table, in the `message` module's schema once `NFR-29` partitions them.
The migration number is chosen at pickup.

```sql
CREATE TABLE message_requests (
    id                UUID PRIMARY KEY,          -- the requestId; set by the application
    purpose           TEXT NOT NULL CHECK (purpose IN ('email_verification')),
    channel           TEXT NOT NULL CHECK (channel IN ('email')),
    customer_id       UUID,                      -- no FK: crosses a module boundary (NFR-29)
    requester_ip      INET,                      -- carried through to the outcome's audit row
    status            TEXT NOT NULL DEFAULT 'pending'
                      CHECK (status IN ('pending', 'sent', 'failed')),
    failure_category  TEXT CHECK (failure_category IN (
                          'rejected_recipient', 'provider_unavailable',
                          'invalid_request', 'unknown')),
    requested_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at      TIMESTAMPTZ,
    CHECK ((status = 'pending') = (completed_at IS NULL)),
    CHECK ((status = 'failed') = (failure_category IS NOT NULL))
);

CREATE INDEX idx_message_requests_pending ON message_requests (requested_at)
    WHERE status = 'pending';
CREATE INDEX idx_message_requests_customer ON message_requests (customer_id);
```

- Lowercase values, per the schema's casing convention (`COMMON_QUERIES.md`).
- `purpose` and `channel` widen with later requirements (`FR-33` 2FA, `FR-37`
  SMS, `FR-47`–`FR-49` password reset, `FR-45` invitations), each in its own
  migration, as `audit_logs_action_check` has been.
- **Mutable row, but no `updated_at`:** a row changes exactly once (`pending` →
  outcome), and `completed_at` records when.
- **Retention:** rows are small and hold no content. A cleanup job can come later
  with the other ShedLock jobs. Not in this NFR.
- **Not `notification_log`.** That table is subscription-scoped, with a daily
  dedup index (`ARCHITECTURE.md` §6.4). Request correlation is a different
  concern.
- `event_publication` is created by `NFR-28`, not here.

---

## 11. Local development and configuration

**ElasticMQ** (`softwaremill/elasticmq-native`) is the local and test SQS. It
speaks the SQS API, starts in about a second, needs no account, and reads its
queues from a config file:

```hocon
# compose/elasticmq/elasticmq.conf
include classpath("application.conf")

queues {
  message-requested {
    defaultVisibilityTimeout = 60 seconds
    deadLettersQueue { name = "message-requested-dlq", maxReceiveCount = 3 }
  }
  message-requested-dlq { }
  message-delivery-result {
    defaultVisibilityTimeout = 30 seconds
    deadLettersQueue { name = "message-delivery-result-dlq", maxReceiveCount = 3 }
  }
  message-delivery-result-dlq { }
}
```

**`compose.yaml` gains:**
- `elasticmq`: ports `9324` (SQS API) and `9325` (web UI showing queue depths),
  with the config above mounted.
- `messaging-service`: its built image, depending on `elasticmq`, `vault` and
  `mailpit`, under a `containers` profile so plain `docker compose up` still
  starts infrastructure only.
- The commented-out `app` service becomes real, using core's built image under
  the same profile. This replaces the "arrives with `NFR-21`" note.
- Either app can also run from the IDE against the same stack.

**Spring Cloud AWS** (SQS starter) is the client on both sides, with Spring
Modulith's `spring-modulith-events-aws-sqs` for core's externalization. Locally
and in tests, `spring.cloud.aws.sqs.endpoint=http://localhost:9324` with dummy
static credentials and region. In AWS the endpoint override is dropped and the
instance role supplies credentials (`NFR-21`). The application code doesn't
change between the two.

---

## 12. Testing

- **Unit tests:** core's `MessageService` (row and event in one transaction),
  the result listener (first delivery publishes; duplicate and unknown don't),
  and `VerificationEmailListener` (now only calls `send`). On the
  messaging-service side: dispatcher, failure classification, and
  acknowledgement only after the result is sent. The moved `EmailSender` tests
  move with it.
- **Core ITs** add an ElasticMQ Testcontainer (`GenericContainer` on the same
  image as Compose) beside Postgres and Vault. They don't start
  messaging-service. A test helper plays its part: it reads
  `message-requested`, asserts the payload, and publishes a result. Registration
  and resend ITs then assert the audit row once the result is consumed
  (Awaitility, not sleeps).
- **messaging-service ITs:** ElasticMQ plus Mailpit (or GreenMail) Testcontainers.
  A request in → an email captured and a result on the result queue. A transient
  SMTP failure → redelivered, then DLQ after 3 receives.
- **Contract tests** on both sides against `contracts/messaging/*.json` (§3).
- **Round-trip smoke test** (`scripts/smoke/messaging_round_trip.sh`): build both
  images, `docker compose --profile containers up`, register a customer, then
  check that Mailpit received the email and that `message_requests` and
  `audit_logs` show the outcome. Run by a CI job (§13) and runnable by hand.
- **Coverage gate (`NFR-11`):** messaging-service gets its own JaCoCo check at
  the same thresholds (line .90, branch .80). Core's gate is unchanged.
- **Spotless (`NFR-06`)** applies to messaging-service with the same ratchet.

---

## 13. CI and CD

**`ci.yaml`** (CI, `NFR-19`):
- The existing `build-and-test` job is unchanged apart from its new ElasticMQ
  Testcontainer (Docker is already on the runner).
- A new `messaging-service` job runs `./mvnw -B -f messaging-service/pom.xml
  verify` and uploads its coverage report, in parallel with `build-and-test`.
- A new `round-trip` job, needing both, builds both images and runs the smoke
  test.

**CD (`NFR-21`, Wave 6)** inherits more work. That's recorded on `NFR-21` and
in `ARCHITECTURE.md` §15:
- Two containers to deploy, two health checks, two images to push.
- Real SQS queues and DLQs with SSE, created by the IaC requirement (`NFR-53`,
  drafted after this one).
- An instance role allowing only the queue actions each side needs.
- **Memory:** the chosen `t4g.small` (2 GB) now runs two JVMs. Cap both heaps
  (e.g. `-XX:MaxRAMPercentage`, with container memory limits), or size up the
  instance. Decide when sizing `NFR-21`, not here.

---

## 14. Observability

- **Tracing across the hop (`NFR-42`, Wave 4):** Spring Cloud AWS SQS supports
  Micrometer Observation, which carries the trace context as message attributes.
  One registration then shows as one trace in Tempo: core's request → externalize
  → messaging-service → SMTP → result → core's listener. Verify at pickup that
  externalization through Modulith keeps the context. This is the reason
  `NFR-42` must already be in place.
- **Metrics** (once `NFR-39`, Wave 10, defines the conventions):
  `subscribemaster.message.requests` (purpose, outcome) in core;
  `messaging.sends` (channel, outcome) and send latency in messaging-service.
  Queue and DLQ depth come from SQS (CloudWatch) or the ElasticMQ UI locally.
- **Logging:** both sides log `requestId` (and the trace id, through `NFR-42`)
  and never the body or an unmasked recipient.

---

## 15. Effects on later requirements

- **`FR-33` (2FA email OTP), `FR-37` (SMS), `FR-38` (phone verification),
  `FR-47`–`FR-49` (password reset), `FR-45` (staff invitations):** send through
  `MessageService` as planned. Each adds a `purpose` (and `FR-37` the `sms`
  channel) to `message_requests`, and audits from the outcome event where it
  audits sends at all. Login and reset flows already respond before delivery, so
  nothing user-facing changes.
- **`FR-37` `SmsSender`, `FR-20`/`FR-39` channel routing and email fallback**
  are built in **messaging-service**, beside `EmailSender`. Twilio credentials
  go to its Vault path.
- **Wave 8 notifications (`FR-29`/`FR-20`)** use the same request path.
  `notification_log` still records subscription-scoped sends (`ARCHITECTURE.md`
  §6.4).
- **`NFR-21`:** see §13.
- **Payment webhooks (future):** when they're scheduled, this NFR's pattern
  (externalized events, idempotent consumers, DLQs) is the template.
  `design-docs/payment_retry_and_dunning.md` records the trigger.

---

## 16. Open questions (settle at pickup)

1. The Spring Cloud AWS and Spring Modulith versions for Spring Boot 4, and
   whether `spring-modulith-events-aws-sqs` supports the chosen client version.
2. How incomplete publications are resubmitted: on restart only
   (`spring.modulith.events.republish-outstanding-events-on-restart`), or also
   on a schedule. A scheduled resubmit on more than one instance wants ShedLock
   (Wave 7).
3. Whether `requester_ip` is worth keeping (it preserves today's audit content)
   or the outcome's audit row records no IP, as a system-observed event.
4. Mailpit or GreenMail for messaging-service's ITs.

---

## Suggested steps

One branch, one commit and push per step (the project's multi-step rule):

1. ElasticMQ in Compose and as a Testcontainer; Spring Cloud AWS dependency;
   queue configuration.
2. `message_requests` migration; core outbound (`send` → row + externalized
   event); `VerificationEmailListener` stops auditing.
3. `messaging-service` project: moved senders and tests, listener, result
   publishing, Vault, Actuator, image.
4. Core result listener, `MessageDeliveryCompleted`, `auth` auditing from it;
   registration and resend ITs.
5. Contract fixtures and tests on both sides; CI jobs; round-trip smoke test;
   Compose `containers` profile.

---

## Scheduling

- **Wave 4.6, Messaging service extraction (new, about 24h):**
  1. `NFR-52` (L)

  Why here:
  - It needs everything Wave 4.5 builds: enforced boundaries (`NFR-26`,
    `NFR-27`), the event convention and publication registry (`NFR-28`), the
    after-commit audit pattern (`NFR-45`) and the `message` module's own schema
    (`NFR-29`).
  - It needs `NFR-42`'s tracing (Wave 4) to follow a request across the hop.
  - It must come **before Wave 5.5**, so `FR-33`'s OTP and `FR-37`'s
    `SmsSender` are built on the new path rather than moved later.
  - It can't join Wave 4.5: that wave is already at 72h, and an L would take it
    to 96h, over the 80h cap. Its scope note also excludes extracting a
    service.
  - 24h is under the 60h target. That's deliberate: like Wave 4, it's a single
    focused step between two larger waves, and padding it would only delay
    Wave 5.
- **L is a floor, not a ceiling** (backlog sizing). If step 3 or step 5 runs
  long, that's the expected cost of the first extraction, not an estimation
  miss.

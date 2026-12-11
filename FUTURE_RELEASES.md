# Future Releases — Ideas Napkin

A parking lot for features, and extensions of existing ones, that are **outside
the project's current scope** (everything scheduled in `IMPLEMENTATION_BACKLOG.md`).
These are rough notes, not requirements: no IDs, no sizes, no waves.

**How to use it**
- Add an idea as a short bullet: what it is, why it might matter, and where it
  came from. A date helps.
- Note prerequisites when they're obvious, so the order of things isn't lost.
- When an idea is picked up, give it an `FR`/`NFR` ID in
  `subscribe_master_requirements.md`, schedule it in the backlog, and strike it
  through here with a pointer to the ID (don't delete it — the history of *why*
  is useful).
- *Source* tags: **(you)** = your idea; **(repo)** = already deferred somewhere
  in this repo, with the file; **(suggested)** = suggested in review, keep or
  drop as you see fit.

---

## Architecture

- **Complete the migration to microservices** — **(you)**
  - Split the Wave 4.5 modules into independently deployable services.
  - Already prepared for in places:
    - JWTs are RS256 so verifying services only need the public key
      (`ARCHITECTURE.md` §9).
    - Wave 4.5 enforces module boundaries and partitions the schema
      (`NFR-26`–`NFR-29`).
    - `NFR-42` adds tracing across calls.
  - Would need: a database per service, a message broker, an API gateway,
    service discovery/config, contract tests between services, and a deployment
    platform (`NFR-21`).
  - **First step picked up 2026-12-08 as `NFR-52`** (Wave 4.6): the `message`
    module's delivery side becomes `messaging-service`, its own container,
    talking to core over SQS in both directions, with JSON contract tests. It
    brings the broker and contract tests; a database per service, a gateway and
    service discovery are still open. See
    `design-docs/messaging_service_extraction.md`.
- ~~**Message broker + transactional outbox (RabbitMQ or Kafka)**~~ — **(repo:
  `payment_retry_and_dunning.md`)** — **picked up 2026-12-08** as `NFR-52`
  (Wave 4.6), with **SQS** as the broker (ElasticMQ locally) and Spring
  Modulith's event publication registry as the outbox, because the first module
  is split out there. The notes below are kept as the history of *why*.
  - Deliberately rejected while the app is one deployable; it only becomes
    necessary once modules are split apart.
  - Goes with the microservices item, not before it.
  - SQS rather than RabbitMQ or Kafka: the chosen host is AWS
    (`NFR-21`), SQS needs no broker to run, and the workload is plain
    request/reply queues, not an event log to replay.
- **Secondary, always-in-sync database for failover** — **(you)**
  - Removes the database as a single point of failure.
  - Effects already noted in `design-docs/actuator_observability.md`:
    - synchronous replication slows every write, so batching matters more;
    - archive files need their own durable storage;
    - ShedLock keeps working after a failover.
- **API gateway with global rate limiting** — **(suggested)**
  - Generalizes the per-account limit `FR-40` adds into one place in front of
    every endpoint.
  - Natural partner to the microservices item.

## Payments

- **Stripe webhooks plus a payment completion page (3D Secure)** — **(repo:
  `payment_retry_and_dunning.md`)**
  - Webhooks alone only fix how outcomes are *recorded*. Letting a customer
    actually complete a challenged payment needs a page they're sent to.
- **Scheduled Stripe reconciliation job** — **(repo: `ARCHITECTURE.md` §4.1,
  §11)**
  - Compare `payment_history` against Stripe on a schedule and resolve
    differences in Stripe's favour, rather than waiting for customers to
    report them.
- **Choice of exchange-rate provider at install** — **(you, 2026-10-23)**
  - Today rates come from one source, cbu.uz (`FR-14`). Offer a list of
    geographically spread providers (e.g. central banks and commercial rate
    APIs for different regions) for the buyer to pick from when they install
    their deployment.
  - Optionally let them plug in their own provider that isn't on the list.
  - **Per deployment, not per customer:** like white-label branding, it's set
    once in configuration.
  - Rough notes on what it would touch:
    - `FR-14`'s client becomes one implementation behind a provider interface,
      with one adapter per listed provider.
    - A "bring your own" option needs a configurable adapter: URL, response
      mapping, and an API key held in Vault (`NFR-20`).
    - `FR-16`'s circuit breaker and fallback, and `FR-17`'s rate-date display,
      must work for every provider.
    - Providers differ in base currency, update frequency and currency
      coverage, so the cache (`FR-15`) and conversions need to handle that.
- **Reactivating a cancelled subscription** — **(repo:
  `subscription_status_transitions.md`)**
  - Today cancellation is final by design: coming back means a new
    subscription. A real reactivation flow (keeping history on one row) would
    be a new feature.

## Messaging and notifications

- **Verification email reliability** — **(repo: tabled 2026-10-19, see
  `NFR-34`)**
  - Ideas set aside:
    - automatic retry of failed sends;
    - a staff "resend" button;
    - `FR-32` auditing the expired accounts it deletes, and judging expiry by
      the newest token;
    - dashboard metrics for send-failure and dropped-account rates (partly
      covered by `NFR-40`).
  - Decisions already made so they aren't re-argued:
    - No broker. *(Superseded 2026-12-08: `NFR-52` brings SQS for message
      delivery. Transient SMTP failures are then redelivered by the queue, but
      deliberate retry of a `failed` or dead-lettered send is still not built.)*
    - If retry is built, first compare Spring Modulith's event publication
      registry with JobRunr. *(After `NFR-52`, the registry is already in use,
      so the comparison starts from it.)*
    - Queue only the customer id, and issue a fresh token at send time.
      *(Applies to retry. `NFR-52`'s first send carries the rendered body,
      token included; see its design doc §9.)*
  - **New with `NFR-52`:** a ShedLock job that marks `message_requests` rows
    still `pending` after a cut-off as `failed` (and audits it), plus a staff
    or ops action to replay a dead-lettered request. Needs `FR-21` (Wave 7).
- **SMS follow-ups** — **(repo: `contact_preferences_and_sms.md`)**
  - Twilio delivery-status webhooks (today we know "sent", not "delivered").
  - Handling STOP / opt-out replies.
  - SMS consent wording and a compliance review before any real launch.
- **White-label branding and HTML email** — **(repo:
  `white_label_branding_and_multipart_email.md`)**
  - A buyer's deployment shows *their* brand; email moves from plain text to
    text + HTML.
  - Drafted but not yet a requirement. The draft suggests Wave 8, so this may be
    pulled into current scope rather than a future release.
- **Push notifications as a third channel** — **(suggested)**
  - Another `ChannelSender` beside email and SMS, if a mobile app ever exists.

## Observability and operations

- **Move application logs to a log aggregator (e.g. Loki)** — **(repo:
  `ARCHITECTURE.md` §6.2)**
  - `NFR-43` keeps `app_logs` as an optional table with archiving; once volume
    grows, logs belong in a dedicated tool instead.
- **Auto-reset for runtime log levels** — **(repo:
  `actuator_observability.md`, open decision 7)**
  - A logger raised to DEBUG resets itself after a set time instead of staying
    there until someone notices.
- **Single sign-on for staff (OIDC, e.g. Keycloak or Okta)** — **(repo:
  `staff_users.password_hash` is nullable "for future SSO-only accounts")**
  - Also gives each operator their own identity, which matters once more than
    one person runs the system.
  - **Large:** it replaces how `FR-06` issues staff tokens (today the app signs
    its own, with permissions loaded from the database). Map the identity
    provider's user id to `staff_users.id` so `audit_logs` stays consistent.
  - Pays off in several places at once: Spring Boot Admin (option 4 below),
    microservices (one login for every service), and SSO-only staff accounts.
- **Staff change their own password while logged in** — **(you, 2026-11-17)**
  - The one staff password flow not yet scheduled. `FR-46` (Wave 5.7) already
    covers invitations, forgotten passwords and an admin-triggered reset behind
    `manage_staff`; this adds the logged-in change, the staff counterpart of
    the customer's `FR-47` (see `design-docs/password_change_and_reset.md`).
  - Should require the current password, as `FR-47` does.
  - Would become unnecessary for SSO-only staff accounts if the single sign-on
    item above is done first.
- **Spring Boot Admin (SBA) as the operations console** — **(you + suggested,
  2026-10-23)**
  - **What it is:** an open-source admin server (by codecentric), a separate
    small Spring Boot app with a web UI over Actuator:
    - health, info, metrics, log levels (view and change), environment,
      threads, scheduled tasks, Flyway history, caches, Actuator audit events,
      JMX (via Jolokia);
    - finds instances by a client library or by Spring Cloud discovery
      (Eureka, Consul, Zookeeper, Kubernetes);
    - sends status-change alerts (email, Slack, Teams, PagerDuty, Opsgenie,
      Telegram, Discord…);
    - its login uses any Spring Security method;
    - custom screens are possible but written in Vue/JavaScript.
  - **Not for business actions:** catalog, refunds and staff/role management
    stay in the staff API.
  - **Decided for now: option 1.** Keep `FR-41` (status) and `FR-42` (log
    levels, audited, saved) as custom staff API endpoints. Low regret: if SBA is
    adopted later, `FR-42`'s audit-and-save logic is what SBA's audit hook would
    call, so only `FR-41` (~4h) is discarded.
  - **The critical gap:** SBA calls the app as *itself*, and has its own
    logins. Out of the box, `audit_logs` can't record which staff member changed
    a log level, and changes reset on restart and may reach only one instance.

  | | 1. Current plan (chosen) | 2. SBA read-only | 3. SBA + staff token passed through | 4. SBA + single sign-on |
  |---|---|---|---|---|
  | What you get | `FR-41`/`FR-42` as staff API endpoints | SBA replaces `FR-41`; `FR-42` stays custom | SBA UI for status and log changes, audited as the staff member | As 3, staff log in through a shared identity provider |
  | Effort | ~16h (planned) | ~+8h net | ~+8 to +20h net | +36h or more |
  | Pros | Smallest; nothing wasted later | Off-the-shelf UI and alerts; no identity work | Off-the-shelf UI; custom code only closes the gap; audit stays consistent | Most standard; single sign-on pays off elsewhere |
  | Cons | No UI (Swagger/curl) | Another app to run; view in SBA, change via API; more endpoints exposed | Most moving parts; needs `FR-06` + `FR-05` | Reworks `FR-06`; too big for SBA alone |
  | Risk | Low | Low | Medium (spike first) | High today |

  - **How option 3 would work:**
    1. A small SBA login provider calls `FR-06`'s staff login and keeps the
       staff token.
    2. SBA forwards *that* token when the user acts.
    3. The management port checks it with the existing RS256 public key.
    4. An audit hook on Actuator's `loggers` writes `actor_type = staff` with
       old → new levels, and saves the change through `FR-42`'s logic.
  - **What a spike for option 3 must prove:**
    - a separate service credential for SBA's own background polling;
    - 15-minute token expiry versus a longer SBA session (needs `FR-05`
      refresh);
    - forwarding the current user's token in SBA's reactive request
      pipeline;
    - an SBA version that supports Spring Boot 4.
  - **Also needed for any SBA option:** expose more read-only Actuator
    endpoints to SBA than `NFR-36`'s `health`/`info`, with
    `show-values: never` on `env`/`configprops`.
  - **Revisit when any of these is true:**
    - the app is deployed (`NFR-21`) and actually operated;
    - there's more than one instance or more than one operator;
    - staff single sign-on is adopted (option 4's cost is then mostly paid);
    - a UI for operations becomes wanted.
- **Load testing** — **(repo: `load_testing_open_questions.md`)**
  - Still open questions rather than a requirement. `NFR-39`/`NFR-40` provide
    the visibility it was waiting on.
- **Alert delivery (email, chat, paging)** — **(suggested)**
  - `NFR-32` creates Grafana alert rules; deciding where alerts actually go,
    and who gets woken up, is a separate step.
- **Tamper-evident audit log** — **(suggested)**
  - Chain each `audit_logs` row to the previous one with a hash, so a deleted or
    edited row is detectable.
  - Goes beyond today's integrity check in `ARCHITECTURE.md` §11.

## Product

- **A user interface (web and/or mobile)** — **(suggested)**
  - The project is API-only. Several docs already note what a UI would need,
    e.g. a confirmation step before cancelling a subscription
    (`subscription_status_transitions.md`).
- ~~**AI assistant for customers**~~ — **(you + suggested, 2026-11-17)** —
  **picked up 2026-12-03** as `FR-50`–`FR-54` and `NFR-49`–`NFR-51` (Wave 5.8,
  plus `FR-51` in Wave 8 and `FR-54` in Wave 9). See
  `design-docs/ai_assistant.md`. The notes below are kept as the history of
  *why*. App help, opt-in subscription and spending tools, guardrails and
  evals are now in scope. The items under "AI assistant: not yet picked up"
  below are not.
  - **No current requirement needs AI.** Everything the app does today is
    deterministic, so this is an optional extra, not a gap.
  - **Prerequisite:** the UI item above. The assistant is a chat component in
    that UI. *(Not a prerequisite after all: the backend is built and tested
    through the API, as everything else here is.)*
  - **Shape:** the UI calls an endpoint on our backend (e.g.
    `POST /api/assistant`), and only the backend calls the AI provider. This
    keeps the provider key off the client, applies `FR-06` security and
    per-customer scoping, and makes swapping providers a server-only change.
    Replies are streamed to the UI (SSE).
  - **Where it could help:**
    - *Categorizing subscriptions:* turn free-text names or bank-statement
      descriptors (e.g. "NFLX*1234") into a provider and category. This is the
      strongest case, because rules alone get messy here.
    - *Spending questions in plain language:* e.g. "How much did I spend on
      streaming last quarter?" The model picks an existing, fixed query and its
      parameters. It doesn't write SQL.
    - *Spotting savings:* unused, overlapping or duplicate subscriptions, and
      upcoming price rises. Try plain heuristics first, and use AI only to
      explain the results.
    - *Help and FAQ:* answers about how the app works, such as renewals,
      reminders and currency conversion.
  - **Concerns (mixing AI with payment data):**
    - *Sending customer data to a third party.* Spending history and
      subscription lists are personal financial data. This needs a provider
      with no training on our data and a known retention period, a data
      processing agreement, and a check of the region where data is processed.
      It also needs a clear opt-in for customers, and an entry in the export
      and deletion item below.
    - *Send as little as possible.* No card data ever goes to the model, and
      Stripe already keeps it out of our system, so PCI scope must not grow.
      Send aggregates and provider names rather than raw `payment_history`
      rows, and no emails, names or Stripe ids.
    - *Read-only.* The assistant must never start payments, refunds,
      cancellations or plan changes. At most it links to the normal endpoint,
      and the customer confirms the action there.
    - *Made-up numbers.* All amounts and currency conversions are computed by
      our code (`FR-14`–`FR-17`). The model only words the answer, and figures
      it shows are taken from tool results, never generated by the model.
    - *Prompt injection.* Subscription names, notes and anything else a
      customer typed are untrusted input. Tools must be scoped server-side to
      the logged-in customer, so a crafted prompt can't reach another
      customer's data.
    - *Cost and abuse.* Rate-limit per account (extend `FR-40`) and set token
      caps. Keep the provider key in Vault (`NFR-20`).
    - *Auditing and observability.* Record assistant calls (customer, tools
      used, tokens) in logs or metrics. Decide whether prompt or response text
      is stored at all, because it may contain personal data.
    - *Testing.* Responses vary between runs, so test the tools and how
      results are scoped exactly. Test the model's wording loosely, or with a
      stubbed provider in integration tests.
- **AI assistant: not yet picked up** — **(you + suggested, 2026-12-03)**
  - *Chat widget in the UI.* Needs the UI item above; ready-made React chat
    components cover most of it, against `FR-50`'s streaming endpoint.
  - *Categorizing subscriptions* from free-text names or bank-statement
    descriptors. Needs a source of descriptors, which the app doesn't have.
  - *Spotting savings* (unused, overlapping or duplicate subscriptions, price
    rises). Plain heuristics first; the assistant would only explain them.
  - *Actions with confirmation,* such as "pause Netflix". The assistant would
    only prepare the request, and the customer would confirm it through the
    normal endpoint. This deliberately breaks today's "no write tools" rule, so
    it needs its own design.
  - *A staff-facing assistant,* for example over audit logs. It needs its own
    permission and data rules. Staff reading customers' conversations stays
    out of scope.
  - *Retrieval (RAG)* over help content with pgvector, once the help content
    outgrows the system prompt.
- **AI assistant: model upkeep, updates and extension (intent)** — **(you,
  2026-12-03)**
  - **Intent:** the model behind the assistant is expected to be updated,
    extended and maintained for as long as the assistant exists, not chosen
    once. `NFR-49` (provider-agnostic) and `NFR-51` (evals) exist so this is
    routine rather than risky.
  - **Choosing a hosted provider** (still open). Use the criteria in
    `ai_assistant.md` §3. AWS Bedrock is a candidate once the AWS hosting
    (`NFR-21`) is in place: IAM instead of an API key, data stays in the
    account, one bill. Deliberately not adopted for now.
  - **Updating the model** (new versions, or switching provider): change the
    configuration, run the eval suite (`-Passistant-evals`), and compare pass
    rate, latency, tokens per reply and cost against the last recorded
    baseline before switching. Record the result on a new issue.
  - **Provider deprecations:** providers retire model versions on a schedule.
    Pin an explicit model version in config, never an "always latest" alias,
    and check the provider's deprecation notices as part of routine upkeep.
  - **Prompt and help-content changes** are versioned in the repository and
    treated like code changes: each one re-runs the evals, and the pass rate is
    recorded.
  - **Extending:** each new tool follows the backlog's "New AI assistant tool"
    checklist and adds eval cases. The ideas under "not yet picked up" above
    are the likely next extensions.
  - **Cost review:** compare `assistant_usage` token totals against the
    provider's spending limit regularly, and revisit the `NFR-50` budgets if
    real usage patterns differ from the defaults.
  - **Possible later work:** a small recurring requirement (for example a
    quarterly "assistant model review") if this turns out to need regular
    attention rather than happening as needed.
- **Customer data export and account deletion** — **(suggested)**
  - Let a customer download their data and close their account, with
    financial records kept as the law requires (`payment_history` is
    intentionally never deleted).

## Small parked questions

- **Provider catalog** — **(repo: `provider_catalog_management.md`)**
  - ~~Can a deactivated provider be reactivated, or must a new one be
    created?~~ Settled in `FR-35`: no reactivation; create a new provider with
    the same name, which the partial unique index allows.
  - ~~Should renaming a provider re-check that the name is unique among active
    providers?~~ Settled in `FR-35`: yes, `409 PROVIDER_NAME_TAKEN`.
  - **Freeze the provider seed** — **(you, 2026-12-10)**
    - `R__seed_subscription_provider_catalog.sql` is a repeatable migration,
      so Flyway re-runs it whenever the file changes. Since `FR-35` lets staff
      rename and deactivate providers, a later edit to the seed would insert a
      renamed or deactivated seeded provider again under its original name.
    - Not needed yet: the project is in development, with no real staff
      editing the catalog, so nothing can be undone.
    - **Do it before** staff manage the catalog on an environment whose data
      is kept (`NFR-21` staging, or the temporary prod), or before the seed is
      next edited, whichever comes first.
    - Options: move the seed rows into a versioned migration and delete the
      `R__` file, or keep it with a "frozen, do not edit" header.

---

*Started 2026-10-23. Add to it freely — rough notes are the point.*

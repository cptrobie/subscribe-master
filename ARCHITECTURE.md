# ARCHITECTURE.md — Subscribe Master

**Audience:** mid-level backend engineers joining this project, plus support/ops/audit staff who need to know what to watch once this is running in production.

**Purpose:** this document explains the *why* behind the database design — not just what tables exist, but the reasoning that shaped them, what you need to keep in mind while building on top of them, and what to monitor once the system is live. It assumes familiarity with relational databases, JPA/Hibernate-style ORMs, and standard backend patterns — it does not re-explain what a foreign key or an index is.

Companion document: `subscribe_master_requirements.md` (the full FR/NFR list with schema-coverage status).

---

## 1. System overview and boundaries

Subscribe Master consolidates a customer's paid subscriptions (Netflix, Spotify, etc.), tracks spending in a customer-chosen base currency, and pays those subscriptions on the customer's behalf via Stripe. Two boundaries shape a lot of the schema and are worth internalizing early:

- **This system is not the merchant of record for the tracked subscriptions.** It doesn't issue invoices or calculate tax — the customer enters one tax-inclusive total per subscription, and that's what gets charged. Don't build tax-calculation logic on top of this schema; there's nowhere for it to live, and it wasn't asked for.
- **There is no platform fee.** The system doesn't monetize itself. If that ever changes, it's a new domain (fee schedules, revenue tables) layered on top — not a modification to the existing payment tables.

---

## 2. Authentication & authorization

### 2.1 Customers and staff are separate tables, not one `users` table with a role flag

`customers` and `staff_users` are two distinct tables, each with their own sessions, password reset flow, and (for customers) social login. This was a deliberate choice over a single `users` table with a `USER`/`ADMIN` discriminator, because the two populations have fundamentally different auth flows: customers self-register and can use Google/Facebook/X login; staff are invite-provisioned and never touch social login. Splitting the tables means a bug in a customer-facing endpoint can't physically expose staff data — there's no shared table for a missing `WHERE` clause to leak across.

**For developers:** don't be tempted to unify these later "for simplicity." If you need a person to be both a customer and staff member, that's an unsolved case in the current design — there's no link between the two tables. Raise it explicitly rather than improvising a workaround (e.g. don't reuse a customer's UUID as a staff UUID).

**For ops/support:** account lookups differ by population. A "can't log in" ticket needs you to know *which* table to check — a customer complaint means `customers` (login itself issues a stateless JWT, nothing to look up for that specifically; `customer_refresh_tokens` is the only stateful piece worth checking, and only if the issue is refresh-related), a staff complaint means `staff_users`/`staff_sessions`. They will never be in the same table.

### 2.2 Staff authorization is RBAC (roles → permissions), not a hardcoded role check

`staff_users.role_id → roles → role_permissions → permissions` means permission checks should be data-driven (`does this role have the 'process_refunds' permission?`), not `if (role == "ADMIN")` conditionals scattered through the codebase. Four roles are seeded: `admin`, `support_agent`, `billing_admin`, `auditor` — each with a distinct, non-overlapping set of permissions by design (e.g. `support_agent` can edit customer records but never touch refunds; `billing_admin` can issue refunds but never edit customer profile data).

**For developers:** when adding a new staff-facing feature, ask "what permission gates this?" before writing the endpoint. If the right permission doesn't exist yet, add a row to `permissions` and wire it into the relevant role(s) — don't check `role.name` directly in application code, since that defeats the entire point of the permission layer. Since `FR-06`, the check is `@PreAuthorize("hasAuthority('process_refunds')")` on the endpoint: the staff security chain loads the caller's permission names from the database on every request, so a `role_permissions` change or a deactivation applies on the next request, with no new token. See `design-docs/staff_authorization_design.md`.

**For ops/audit:** if a staff member reports they can't do something they think they should be able to, the fix is a `role_permissions` row change, not a code deploy. Audit review of *who has what access* is a query against `role_permissions` joined to `staff_users`, and should be a routine periodic check, not just an incident-response tool.

### 2.3 Token lifecycle: three distinct token tables, all hash-stored

`customer_password_reset_tokens`, `customer_email_verification_tokens`, and `customer_refresh_tokens` (plus staff equivalents for sessions and password reset) all follow the same pattern:

 store a **hash** of the token, never the raw value, the same way passwords are hashed. `password_reset_tokens`/`email_verification_tokens` are single-use (`used_at` marks consumption); `refresh_tokens` are reusable until `revoked_at` or `expires_at` — that distinction is deliberate, not an oversight, so don't "fix" refresh tokens to look like the single-use tables.

**For developers:** never log a raw token, even at debug level. If you need to look up a token record, you're hashing the incoming token with the same algorithm the app uses to generate them and querying by the hash — not searching for a raw value anywhere.

**For ops/support:** "user says their reset link doesn't work" is answered by checking `used_at`/`expires_at` on the relevant token row, not by asking the customer to read the token back to you over the phone (you can't reverse the hash to verify it anyway).

### 2.4 Email verification and the `message` module

Registration (`FR-30`) introduces a `message` module rather than a throwaway email helper written just for verification emails. Its public API is three types in the `message` package itself:

- `MessageService` — the one interface callers inject: `send(OutboundMessage)`.
- `MessageChannel` — the delivery channel (`EMAIL` today; `SMS` arrives with `FR-37`).
- `OutboundMessage` — what to send: channel, recipient, subject, plain-text body.

Everything else is internal: `DefaultMessageService` dispatches each message to the `ChannelSender` registered for its channel, and `EmailSender` (backed by Spring's `JavaMailSender`) is the email `ChannelSender`. This is `FR-20`'s Strategy pattern in miniature, built up front so callers never change: `FR-37` adds an `SmsSender` as another `ChannelSender`, and `FR-20`/`FR-39`'s channel routing and email fallback live in `DefaultMessageService`. *(This originally read "callers use `EmailSender` directly, `FR-20` wraps it later" — changed during `FR-30` so `auth` and every later caller depend on the interface from day one, rather than being migrated off `EmailSender` in Wave 5.5.)*

**Dependencies point into `message`, never out of it.** The caller chooses the channel and supplies the recipient (email address or phone number); `message` never looks up a customer. Verification tokens, 2FA codes and phone-verification codes are identity state owned by `auth`, which calls `message` only to deliver them — so `auth → message`, with no cycle back.

**Nothing brand- or environment-specific is hardcoded.** Sender address/name (`app.mail.*`), product name (`app.branding.*`) and the verification link's base URL (`app.email-verification.link-base-url`) all come from configuration, so a buyer can white-label a deployment without code changes. The link base URL in particular must never be derived from the incoming request's `Host` header — that header is client-controlled (host-header injection). Emails are plain text for now; see `design-docs/white_label_branding_and_multipart_email.md` for the branding scope and the later multipart (text + HTML) refactor, which stays entirely inside `message/email`.

**For developers:** don't build a second sending mechanism for anything that needs to email or text a customer (payment reminders, 2FA codes, phone verification) — inject `MessageService`, never a sender directly. Anything that sends a code or notification honors the customer's `preferred_contact_method` by passing the matching `MessageChannel` — see `design-docs/contact_preferences_and_sms.md`. Email verification itself (`FR-30`) is unaffected by that preference: it always uses `EMAIL`. Never log an `OutboundMessage`'s body — for verification it contains the raw token.

**From Wave 4.6 (`NFR-52`), delivery runs in a separate service.** The public API above stays in core, but `send` queues the message instead of delivering it: it records a `message_requests` row and publishes an event that goes to SQS, and `messaging-service`, which now holds `DefaultMessageService`'s dispatching, `ChannelSender` and `EmailSender`, sends it and reports the outcome back. Callers get a request id at once and learn the outcome from a later event, never an exception. See §15.

**Why `FR-32` (unverified account cleanup) is scheduled in Wave 8, not here in Wave 1, despite being part of the same feature:** it needs a scheduled job, and `FR-21` (ShedLock, the mechanism that makes a scheduled job safe to run on more than one instance) isn't built until Wave 7 (moved there from Wave 8 on 2026-11-12, ahead of `FR-29`'s schedulers). Building the cleanup job now would mean either leaving it unprotected against duplicate execution temporarily, or building ShedLock early just to support one job — both worse than deferring the job itself alongside its actual dependency.

---

## 3. Subscription domain

### 3.1 Soft delete: `deleted_at`, not row removal

`customer_subscriptions.deleted_at` and `customer_payment_methods.deleted_at` mean "hidden from the customer's active view," not "gone." This exists specifically so `payment_history` never has a dangling foreign key — a customer removing a subscription must never risk losing the payment record trail attached to it.

**For developers:** every query that lists "active" subscriptions or payment methods must filter `WHERE deleted_at IS NULL` explicitly — there's no database-level mechanism (like a view) enforcing this for you in the current schema. Forgetting this filter is the single easiest way to leak "deleted" data back into the UI. Partial indexes (`idx_customer_subscriptions_active`, `idx_customer_payment_methods_active`) already assume this filter is applied — use them, don't work around them.

**For ops/support:** a customer asking "why can I still see a charge from a subscription I deleted" is expected behavior, not a bug — that's the soft delete doing its job. Reversing an accidental soft-delete is a targeted `UPDATE ... SET deleted_at = NULL`, not a restore-from-backup operation.

### 3.2 Provider catalog with a custom fallback

`subscription_providers` is the catalog (Netflix, Spotify, etc.); `customer_subscriptions.provider_id` is nullable with `custom_name` as the fallback for anything not in the catalog. A `CHECK` constraint (`chk_subscription_has_name`) enforces that one of the two is always populated.

**For developers:** never assume `provider_id` is non-null when building subscription display logic — always branch on "is this a catalog subscription or a custom one," and resolve the display name accordingly (`subscription_providers.name` vs. `custom_name`).

**For developers, provider lookups:** since `FR-35`, a provider can be deactivated (`subscription_providers.deleted_at`, the same soft delete as §3.1) but is never removed. Only *creating* a subscription requires an active provider: `SubscriptionService.create()` uses `findByIdAndDeletedAtIsNull`, so a deactivated provider gets the same 404 as one that never existed. Everything that works on an existing subscription (get, list, update, pause, resume, cancel) resolves the name with plain `findById`, so a subscription keeps showing its provider's name after the provider is deactivated. Don't switch those lookups to the active-only one: a customer would lose access to their own subscription.

**For ops:** if a customer requests a provider be added to the catalog (e.g. a newly popular streaming service), staff with `create_providers` add it through the staff API (`/api/v1/staff/providers`, `FR-35`), not a migration and not a schema change. Withdrawing one is a deactivation (`deactivate_providers`), never a delete. `R__seed_subscription_provider_catalog.sql` only provides the starting catalog. Provider names are unique among *active* providers only (partial unique index, `V14`), so a deactivated provider's name can be reused.

### 3.3 Category is on both the catalog and the subscription itself

`subscription_providers.category` and `customer_subscriptions.category` are independent columns. This was added specifically because a custom (non-catalog) subscription has no `provider_id` to inherit a category from.

**DECIDED:** creating a catalog subscription auto-populates `customer_subscriptions.category` from the provider's category at creation time, as a one-time snapshot — not a live link. If a provider's category changes later (or the provider is deactivated), subscriptions already referencing it keep their original `category` value; only subscriptions created after the change pick up the new value. Same pattern as `payment_history.exchange_rate_applied` freezing the rate used at payment time rather than tracking it live. Decided and implemented as part of `FR-35` (staff provider-catalog management) — see `design-docs/provider_catalog_management.md` for the full reasoning. `SubscriptionService.create()` passes the provider's `category` into the `CustomerSubscription` constructor; there is no setter, so nothing can change it afterwards. A custom subscription has no provider to copy from, so its `category` is `null`.

**For developers:** the schema still doesn't enforce this direction — it's an application-level decision, so `create()` is the only thing that performs the copy; nothing about the columns themselves guarantees it. Don't "refresh" a subscription's category from its provider anywhere else, and don't read the category through `provider_id` for display: the snapshot on the subscription is the value of record.

---

## 4. Payments & billing

### 4.1 Stripe owns the money movement; this schema owns the record of it

`customer_payment_methods.stripe_payment_method_id`, `payment_attempts.stripe_payment_intent_id`, and `refunds.stripe_refund_id` are all reconciliation references back to Stripe — Stripe is the source of truth for whether money actually moved. This schema never stores raw card numbers; only Stripe's tokens and display-safe metadata (brand, last 4 digits, expiry).

**For developers:** never build logic that treats `payment_history.status = 'succeeded'` as authoritative without it having been set *from* a Stripe webhook or API response. If you're ever tempted to mark a payment succeeded optimistically before Stripe confirms it, don't — that's exactly the kind of write that optimistic locking (§5) exists to protect against being silently wrong.

**For ops:** discrepancies between what this database says and what Stripe's dashboard says should always be resolved in Stripe's favor, then reconciled here — never the other way around. Build reconciliation jobs (comparing `payment_history`/`payment_attempts`/`refunds` against Stripe's records) into your operational tooling early; don't wait for a customer complaint to discover drift.

### 4.2 Payment history is an immutable snapshot, not a live reference

This is probably the single most important pattern in the schema, and it shows up three times:

- **Price changes:** `payment_history.amount` is independent of `customer_subscriptions.amount`. Changing a subscription's price only affects *future* payments; past `payment_history` rows keep whatever was actually charged.
- **Currency conversion:** `payment_history.exchange_rate_applied` and `base_currency_amount` are snapshotted at payment time, independent of the live `exchange_rates` cache. A payment from six months ago will always show the rate that applied then, even if the cache has since refreshed or been pruned.
- **Tax-inclusive amounts:** since tax is baked into the customer-entered `amount` (no separate tax calculation), that snapshot is also the full, final amount — nothing needs to be recomputed later.

**For developers:** if you ever find yourself joining `payment_history` back to `customer_subscriptions.amount` or `exchange_rates` to "get the real number," stop — you're about to reintroduce the exact bug this design prevents. The snapshot columns *are* the real number, permanently.

**For audit:** this is precisely what makes `payment_history` reliable for financial audit and reporting — every row is self-contained and doesn't drift as other tables change around it.

### 4.3 Retry: `payment_history` (the obligation) vs. `payment_attempts` (each try)

A failed charge gets up to 3 tries, each recorded as its own row in `payment_attempts` (own Stripe intent ID, own failure reason), while `payment_history.attempt_count` and `.status` reflect the cumulative/final state. **The retry schedule itself (how long to wait between attempts) is not in the schema** — that's application/scheduler logic.

**For developers:** when building the retry job, write the *timing* rule (e.g. "retry after 2 days") in code/config, not the database — but every attempt, successful or not, must still get a `payment_attempts` row. Don't skip writing a row for a failed attempt just because "the final one succeeded anyway" — the failure history has value for fraud/dunning analysis.

**For ops:** a subscription stuck at `attempt_count = 3` with `status = 'failed'` and no resolution is exactly the kind of thing that needs an alert — that's a customer who's about to have their subscription lapse involuntarily. Build a monitoring query for this pattern before launch, not after the first complaint.

### 4.4 Partial refunds have their own table, with a mandatory reason

`refunds.amount` doesn't have to equal the original payment, and `reason` is `NOT NULL` — every refund must be explainable. This exists specifically to support prorated refunds on mid-cycle subscription cancellations.

**For developers:** the proration *calculation itself* (how much to refund for a partial period) is not in the schema — it's a business rule you'll implement in application code. The table just stores whatever that calculation produces. Get the proration rule reviewed and signed off before writing the code; the schema won't catch a wrong formula.

**For audit:** `refunds.reason` being free text (not a fixed enum) means it can drift into inconsistent values over time (`"prorated"` vs. `"prorated_cancellation"` vs. `"Prorated Cancellation"`) if application code isn't disciplined about it. Consider enforcing a fixed set of reason codes at the application layer even though the schema allows free text.

### 4.5 Currency: cache for display, snapshot for history

`exchange_rates` is a refreshable cache (rates get inserted periodically); it is never the source of truth for a historical payment — see §4.2. It's fine, and expected, for this table to be pruned or to have gaps.

**For ops:** don't treat a missing/old `exchange_rates` row as an incident on its own — check whether the rate-fetching job is actually running before assuming data loss. It's expected that only recent rates are kept around.

---

## 5. Data integrity & concurrency

### 5.1 Optimistic locking on `customer_subscriptions` and `payment_history`

Both tables have a `version` column. Every update must check-and-increment the version (`UPDATE ... SET version = version + 1 WHERE id = ? AND version = ?`), and the application must treat a zero-row-affected result as a conflict, never a silent no-op. A customer- or staff-initiated request is answered with `409 CONCURRENT_MODIFICATION` so the client can re-read and decide whether to retry; the server does not retry on their behalf, because silently re-applying a user's change over a concurrent one could overwrite what the other request did. Non-interactive writers (the retry scheduler, Stripe webhooks) are not built yet, and whether they retry is decided when they are (Waves 6 to 8). This exists because both tables are written to from multiple independent paths (customer/staff edits, the retry scheduler, Stripe webhooks) — without it, whichever write lands last silently overwrites the other with no error raised.

**For developers:** if you're using JPA/Hibernate, this is `@Version` and mostly automatic — but conflicts still need deliberate handling: `GlobalExceptionHandler` maps `ObjectOptimisticLockingFailureException` to `409 CONCURRENT_MODIFICATION`, so request-scoped code lets it propagate. Never catch and swallow it, and never let it surface as a 500. If you're writing raw SQL anywhere against these two tables, you must include the version check manually; it's not enforced by a database trigger.

**For ops:** a spike in optimistic-lock conflict/retry rate on these two tables is a genuine signal — it usually means either a scheduler is running more often than expected (possible ShedLock misconfiguration, see §6.3) or a webhook is being delivered/processed more than once. Treat repeated conflicts on the *same* row as worth investigating, not just noise to retry through.

---

## 6. Observability: three logging concerns, kept deliberately separate

`audit_logs`, `app_logs`, and `trace_spans` look similar (all "logging") but answer different questions, and mixing them up is a design mistake worth actively avoiding:

| Table | Answers | Volume | Retention expectation |
|---|---|---|---|
| `audit_logs` | *Who did what?* (compliance/security) | Low-moderate | Long — this is the compliance record |
| `app_logs` | *What did the system report?* (errors/warnings) | High | Short |
| `trace_spans` | *Why was this request slow / where did it fail?* | Very high | Very short, or externalized entirely |

### 6.1 `audit_logs`: actor-attributed, polymorphic

`actor_type` + `actor_id` can point to a `customer`, a `staff_user`, or — since `V9` — a **system actor** (`retry_scheduler` today; `actuator_observability.md` plans `log_archiver` on the same pattern). There's no real foreign key here (Postgres can't FK to "one of several tables"), so **this integrity is enforced entirely at the application layer.** System actors don't have a table at all: each has a reserved, fixed UUID in `support/SystemActors.java` (`retry_scheduler` = `00000000-0000-0000-0000-000000000001`), so their rows are attributable without inventing a `staff_users` entry for a background job.

**For developers:** every write to `audit_logs` must set `actor_type` correctly and populate `actor_id` from the right table. There is nothing in the database preventing an `actor_id` that doesn't actually exist in either table — get this wrong and you'll have orphaned, unverifiable audit entries, which defeats the entire purpose of an audit log.

**For audit:** because there's no FK, periodic validation queries (does every `audit_logs.actor_id` with `actor_type` `customer` or `staff` actually resolve to a real row? system-actor rows are checked instead against the reserved ids in `SystemActors`) are worth running on a schedule — this is the one place in the schema where referential integrity is a process, not a database guarantee.

**`details` — what changed (`V12`, `NFR-41`).** The columns above say who did what to which resource, but not *what changed*: `resource_id` is a UUID, and there was nowhere to record, say, a logger's old and new level. `details` is a nullable `jsonb` column for that, mapped as `Map<String, Object>` on `AuditLog` and written through the `recordEvent` overload that takes it. Rows with nothing to add leave it `NULL`, which is every row written before `V12` and every caller of the original overload.

**For developers:** keep `details` a small JSON object holding only what a reviewer needs. For a change, that's `{"from": …, "to": …}` plus a key naming the thing changed, e.g. `{"logger": "com.acuity", "from": "INFO", "to": "DEBUG"}`. `"from"` may be `null` for a first-time set, so build the map with `HashMap`, not `Map.of`, which rejects nulls. **Never put secrets or personal data in it**: `NFR-23`'s rule for logs applies here too. It isn't a dumping ground for whole request bodies or entity snapshots.

### 6.2 `app_logs` and `trace_spans`: expect them to outgrow the primary database

Both are flagged, deliberately, as candidates for living in dedicated external tooling (a log aggregator like Datadog/CloudWatch for `app_logs`; a tracing backend like Jaeger/Zipkin/Tempo for `trace_spans`) rather than the primary database in a real production deployment. They're modeled here to satisfy the requirement at the schema level, not as a strong recommendation to actually run high-volume logging through your transactional Postgres instance.

**For developers:** don't build features that depend on `app_logs`/`trace_spans` being complete or long-retained in this database — if/when these move to external tooling, that dependency breaks.

**For ops:** monitor table growth on these two specifically. If either is growing unexpectedly fast, that's your signal to prioritize migrating them out rather than just adding more disk. (Decision taken 2026-10-23: see §6.5 and `NFR-42`/`NFR-43`.)

### 6.3 `notification_log`: prevents duplicate customer-facing messages

A partial unique index (`uq_notification_log_daily_dedup`) enforces "don't send the same reminder type to the same subscription twice in one day" at the database level, not just in application logic.

**For developers:** if a notification *should* legitimately be sent twice in one day (an edge case you didn't anticipate), the insert will fail — don't catch and silently swallow that failure; treat it as the dedup working as intended, and reconsider whether you actually meant to send it again.

**For ops/support:** "customer says they got the same reminder email twice" is worth investigating as a real bug (this constraint should prevent it) rather than dismissing as expected noise.

### 6.4 Choosing where a new event belongs

When adding a new feature that generates some kind of loggable event, three questions decide where it goes:

- **Is it tied to a specific subscription, and does it recur on a schedule?** → `notification_log`. This is why it's a poor fit for anything account-level (registration, security settings) — its dedup index and FK are both built around `subscription_id`, not `customer_id`.
- **Is it a security- or compliance-relevant action worth a permanent, queryable record, regardless of subscription?** → `audit_logs`. Email verification sends and 2FA setting changes both landed here for exactly this reason — customer-scoped, security-relevant, no subscription involved.
- **Otherwise** → plain application logging (`NFR-23`) via SLF4J, at an appropriate level, following the same never-log-secrets rule already established for Vault (§9). This is for developers reading logs, not something the application queries about its own history.

### 6.5 Grafana as the dashboard/alerting layer over existing tables, not a fourth logging concern

`NFR-32` adds Grafana, but deliberately doesn't add a fourth table or a fourth "kind" of logging alongside the three above — it's a visualization/alerting layer over data these tables *already* collect. §11's ops/support/audit monitoring guide names 12 conditions worth watching (stuck payment retries, optimistic-lock spikes, stale `shedlock` rows, Vault seal state, `audit_logs` integrity checks, and the rest); every one of them reads from `audit_logs`, `trace_spans`, `payment_history`, `shedlock`, or a Vault health check — tables and checks this document already specifies. Grafana's built-in PostgreSQL data source queries them directly, turning §11 from a checklist a human runs SQL against into actual dashboards and alert rules.

**Deliberately not bundled with this:** migrating `app_logs`/`trace_spans` to external tooling (Loki/Tempo, per §6.2's existing trade-off) is a separate, later decision, gated on the volume trigger §12 already describes — `NFR-32` queries them in place, in Postgres, exactly as they're modeled today. Adding Grafana doesn't change when that migration becomes necessary; it just means the migration, whenever it happens, swaps Grafana's data source rather than introducing dashboards for the first time. **Superseded 2026-10-23:** that migration is now scheduled rather than volume-triggered — `NFR-42` replaces `trace_spans` with Tempo, `NFR-43` makes `app_logs` an optional buffered destination, and `NFR-39` adds Prometheus as a separate metrics store. Grafana itself now arrives with `NFR-42` (Tempo source only); `NFR-32` adds the PostgreSQL and Prometheus sources on top. See `design-docs/actuator_observability.md`.

**For ops:** once `NFR-32` lands, §11's conditions should be read as "which dashboard/alert to check," not "which query to write by hand" — if you find yourself manually querying Postgres for something on that list, that's a sign the corresponding dashboard/alert is missing or broken, not that this document expects manual querying as normal practice.

### 6.6 Actuator: a separate management port for probes and scrapers, not for people

`NFR-36` adds Spring Boot Actuator on its own port, **8081** (`management.server.port` in `application.yaml`), apart from the API on 8080. Only two endpoints are exposed, `health` and `info`, both anonymous; JMX exposure is off. `NFR-39` will add `prometheus`. Full design: `design-docs/actuator_observability.md`.

| Request | Result |
|---|---|
| `GET :8081/actuator/health` | 200, `status` only (`show-details: never`): `{"groups":["liveness","readiness"],"status":"UP"}` |
| `GET :8081/actuator/info` | 200, build identity (`NFR-38`): `build` (artifact, group, name, version, build time) and `git` (branch, short commit id, commit time) |
| Any other path on 8081, exposed or not, with or without a token | 403, no challenge, no session cookie |
| `GET :8080/actuator/*` | Never served: 401 without a token, 404 `ROUTE_NOT_FOUND` with a customer token, 401 `invalid_token` with a staff token; no session cookie in any case (#187) |

**The security chain.** `SecurityConfig` has three chains. The actuator chain is `@Order(0)` and matches every request the management server serves, whatever the path, so it owns port 8081 outright and the JWT chains never see a management-port request. It permits `health` and `info`, denies everything else, has no OAuth2 resource server (a bearer token is ignored there, not checked) and is stateless. Matching with `EndpointRequest.toAnyEndpoint()` alone was tried and isn't enough: it matches only *exposed* endpoints, so `/actuator/env` fell through to the customer chain and was answered as a JWT request, with a session cookie. On 8080, `/actuator/*` isn't under `/api/v1/staff/**`, so the customer chain handles it; it accepts only `customer-api` tokens, which is why a staff token gets 401 there, not 404.

**Build identity (`NFR-38`).** `info` says which build an instance is running, so anyone can confirm the commit an environment actually runs. `spring-boot-maven-plugin`'s `build-info` goal writes `META-INF/build-info.properties` (the `build` section); `git-commit-id-maven-plugin` writes `git.properties` (the `git` section). `git.properties` keeps only four keys (`includeOnlyProperties` in the pom): the plugin's full set includes committer emails and the remote URL, which would ship in the jar (`NFR-23`), and `verbose=false` keeps that set out of the build and CI log too. A build without `.git`, such as a future Docker build, still passes `verify`: the git plugin doesn't fail (`failOnNoGitDirectory=false`), the `no-git` profile turns on by itself and skips Spotless (whose `ratchetFrom origin/main` needs git), and `ActuatorIT` skips its git checks. That build's `info` carries no git identity.

**People don't use the management port.** It serves the load balancer's health probe and, from `NFR-39`, the metrics scraper. Everything a person does with operational data, such as viewing component status or changing a log level, goes through the staff API (`FR-41`, `FR-42`), under `FR-06`'s permissions, so every change is attributed to a named staff member in `audit_logs` (§6.1). That's why no staff or customer token opens anything on 8081, and why `loggers`, `env`, `configprops`, `beans`, `heapdump`, `threaddump` and `metrics` are not exposed.

**Mail is not part of health.** `management.health.mail.enabled: false` until `NFR-37` configures the readiness group. A mail outage must never take an instance out of service, because `FR-30` deliberately works without mail.

**For developers:** exposing a new endpoint takes two deliberate changes: add it to `management.endpoints.web.exposure.include`, and add a matching rule to the actuator chain, which otherwise denies it. `ActuatorIT` lists the endpoints that must stay unexposed, and its secrets test checks no exposed body contains a test secret (`NFR-23`). Run the app locally and check with `curl -i localhost:8081/actuator/health`. The two build-identity files are generated by Maven, so an IDE build that doesn't delegate to Maven leaves them stale or missing (#189); with them missing, `ActuatorIT` can't start, because it injects Boot's `BuildProperties` and `GitProperties`. Rebuild with Maven first.

**For ops:** in staging and prod, the load balancer's health check targets `:8081/actuator/health`, and the security group admits 8081 only from the load balancer (and later the scraper), never from the internet (`NFR-21`). A 403 on 8081 is the chain working, not an outage.

---

## 7. Scheduling & operational safety

### 7.1 `shedlock`: prevents the daily job from running twice

If this application is ever horizontally scaled (multiple instances), the daily payment-due check must only run on one instance at a time. `shedlock` is the standard table the ShedLock library expects, and it has **no foreign keys to any business table** — it's a pure coordination primitive.

**For developers:** don't repurpose this table for anything else, and don't add foreign keys to it — it needs to stay generic so ShedLock's own library code can manage it without knowledge of the rest of the schema.

**For ops:** a stuck lock (a row in `shedlock` with `lock_until` in the past that never gets cleared) is a known failure mode of distributed locking if an instance crashes mid-job — build alerting for "lock held past its `lock_until` with no corresponding job completion," since ShedLock itself won't page you about this.

---

## 8. Migration strategy: Flyway, versioned and incremental

Schema changes are delivered as versioned Flyway migrations (`V1`, `V1.1`, `V2`–`V4`, `V6`–`V14` at the time of writing; `V5` is a skipped version number and is never reused, see `design-docs/payment_retry_and_dunning.md`) plus one repeatable migration (`R__seed_subscription_provider_catalog`), not a single monolithic script.

**For developers:** once a migration has actually run in any shared environment (staging or production), **never edit it** — write a new `V{n+1}` migration instead, even for a one-line fix. Editing an already-applied migration breaks Flyway's checksum validation and will fail deployments for anyone who already ran it. (Nothing has run in a shared environment yet — there is no hosting until `NFR-21` — which is why early fixes in this project's history were made by editing existing migrations. That luxury ended with `V10`: **anything merged to `main` is now treated as applied and frozen**, since any clone may have run it. `V11` was edited in place for `NFR-34` only because it had not yet left the branch it was written on — see `V11`'s header for the rule as applied.)

**For ops:** `flyway_schema_history` (created automatically by Flyway, not something we modeled) is your source of truth for what's actually been applied to a given environment — check it before assuming an environment is up to date, especially after a failed or interrupted deployment.

---

## 9. Secrets management: Vault, in every environment

Application secrets — database credentials, SMTP credentials, the Stripe API key, the cbu.uz API key, the JWT RSA signing key pair, and anything else sensitive — are retrieved from HashiCorp Vault at runtime, not read from `.env` files or hardcoded config. This applies uniformly across every environment, including local development, rather than having local dev diverge from how staging/prod actually retrieve secrets. That consistency is the whole point: a secrets-handling bug that only shows up in production because local dev never exercised the real path is exactly the kind of gap this choice is meant to close.

**On the JWT signing algorithm (RS256, asymmetric, not HS256/HMAC):** chosen specifically ahead of a planned future modulith migration to multiple independently-deployable builds. Under HMAC, every module that needs to *verify* a token would need the same shared secret that's *also* capable of signing forged tokens — a real trust/blast-radius problem once more than one deployable unit exists. Under RSA, only the public key needs distributing to verifying modules; the private signing key stays confined to whichever module actually issues tokens. See `AuthService`'s class Javadoc for the fuller history of the JWT pivot itself (this project originally used opaque, DB-backed session tokens before discovering `task.pdf`'s literal requirement).

**For developers:** never commit a Vault token, never read a secret from a `.env` file "just for local convenience," and never log a value that came from Vault. If a new secret is needed (a new third-party API key, for instance), the process is: add it to Vault for each environment, then wire the application to read it from there — not add it to a config file and plan to "migrate to Vault later." Local dev friction here is a feature, not a bug — it's what catches secrets-handling mistakes before they reach staging or production.

**For ops:** Vault's own operational state needs monitoring independently of the application:
- **Seal status** — a sealed Vault means the application can't retrieve any secrets and will fail to start or fail to refresh a credential mid-run. This should page immediately, not wait for a downstream symptom.
- **Token/lease expiry** — if the application authenticates via a method with a limited-lifetime token or lease (e.g. AppRole), track renewal failures separately from generic connection errors, since the failure mode looks identical to Vault being unreachable but the fix is different (renew/re-authenticate vs. Vault itself being down).
- **Audit log** — Vault's own audit logging (distinct from this application's `audit_logs` table) records every secret access; review it as part of standard security posture, not just incident response.

**SMTP credentials (`FR-30`) are a prod-only secret** (and from Wave 4.6, `NFR-52`, they belong to `messaging-service`, not core; it reads them from Vault the same way). Local dev sends through Mailpit (`compose.yaml`), which needs no authentication, so nothing is seeded for it locally. In prod, `spring.mail.username` and `spring.mail.password` live in Vault at `secret/subscribe-master`, alongside the datasource credentials; the non-secret mail settings (`MAIL_HOST`, `MAIL_FROM_ADDRESS`, `VERIFICATION_LINK_BASE_URL`) are environment variables in `application-prod.yaml` with no fallback default, so a missing one fails startup rather than sending mail from, or links to, the wrong place.

**AI model provider keys (`NFR-49`, planned Wave 5.8)** follow the same rule. Local development and every test use a deterministic stub model (or an optional local Ollama model), so no key is needed there. A hosted provider's key, once one is chosen, lives in Vault under that provider's Spring AI property name, and the provider's console gets a hard spending limit. See §14.

**Not modeled in the schema, deliberately:** as with `shedlock`, there's nothing to add to the database for this — secrets are never persisted in any table, by design. This is a pure infrastructure/configuration concern (see `subscribe_master_requirements.md`, NFR-20).

**A real gotcha worth knowing about: `spring.config.import: vault://` must live in each profile-specific YAML file, not the base `application.yaml`.** Splitting them — the import in the base file, the Vault connection properties (like `spring.cloud.vault.token`) in a profile-specific file — causes a genuine, hard-to-diagnose failure: `Cannot create authentication mechanism for TOKEN`, thrown even when the token property is correctly set. The root cause is a documented Spring Boot Config Data API ordering issue (see [spring-projects/spring-boot PR #49324](https://github.com/spring-projects/spring-boot/pull/49324)) — `spring.config.import` resolves as part of processing the document it's declared in, which can happen before a *different* file's profile-specific properties are merged into the environment. The fix: declare the import in `application-dev.yaml` and `application-prod.yaml` themselves, alongside each profile's own Vault connection config, so both resolve together in the same document, in the correct order. See the comments in those two files for the full explanation. This also introduced one intentional behavior difference between environments: dev uses `optional:vault://` (degrades gracefully if Vault is unreachable), while prod uses a bare `vault://` (fails startup outright — a missing Vault in production should be a loud, immediate failure, not a silent boot without real secrets that fails confusingly downstream).

---

## 10. Consolidated developer checklist

- [ ] Filter `deleted_at IS NULL` explicitly on every subscription/payment-method query — it's not automatic.
- [ ] Never join `payment_history` back to `customer_subscriptions.amount` or live `exchange_rates` to "recompute" a historical value — the snapshot columns are already final.
- [ ] Let `OptimisticLockException` (or equivalent) on `customer_subscriptions` and `payment_history` writes propagate to `GlobalExceptionHandler` (409); don't swallow it or let it 500. Background writers must handle it explicitly.
- [ ] Never log or persist a raw session/reset/verification/refresh token — only hashes.
- [ ] Send email/SMS only through `MessageService` (§2.4) — never inject `EmailSender`/`JavaMailSender` directly, and never log an `OutboundMessage`'s body.
- [ ] An event that crosses deployables (§15) has a versioned JSON contract in `contracts/messaging/`, an idempotent consumer, a dead-letter queue, and is acknowledged only after its effects are done. Never log its body.
- [ ] Never hardcode a product name, sender address or host in customer-facing text or links — read them from `app.branding.*`/`app.mail.*`/config, and never build a link from the request's `Host` header (§2.4).
- [ ] Gate staff features by permission (`role_permissions` lookup), never by hardcoded `role.name` checks.
- [ ] Write every payment attempt to `payment_attempts`, even failed ones — don't skip failure rows.
- [ ] Get the proration formula for partial refunds reviewed before implementing — the schema doesn't validate it.
- [ ] Don't build long-term features on `app_logs`/`trace_spans` persistence — they're expected to move to external tooling.
- [ ] Never edit an already-deployed Flyway migration — add a new one.
- [ ] When adding a new subscription provider, insert into `subscription_providers` — don't hardcode provider names in application code.
- [ ] Never commit a Vault token or read a secret from `.env` "just for local dev convenience" — local dev uses Vault the same way staging/prod do.
- [ ] AI assistant (§14): call models only through Spring AI's `ChatClient` (never a provider-specific class outside `assistant.internal.provider`), never log prompt or reply text at INFO or above, and give every tool the customer id from the security context, never from a model-filled argument. Tools are read-only.
- [ ] Any new POST endpoint with a real side effect a retry would repeat (creates data, sends an email, eventually charges a card) accepts an `Idempotency-Key` header and checks `idempotency_keys` (`V7`) before re-running that side effect — this is what distinguishes a genuine client retry from a truly new request, and it's what will prevent registration from sending a duplicate verification email (`NFR-33`) or `FR-12` (Wave 6) from double-charging a card on a network-drop-and-retry.

---

## 11. Consolidated ops/support/audit monitoring guide

- **Payment retries stuck at max attempts (`attempt_count = 3`, `status = 'failed'`):** alert-worthy — a customer's subscription is about to lapse involuntarily.
- **Discrepancies between this database and Stripe's dashboard:** resolve in Stripe's favor, then reconcile here; build a scheduled reconciliation job rather than relying on customer reports.
- **Spike in optimistic-lock conflicts on `customer_subscriptions`/`payment_history`:** investigate (it shows up as a rise in 409 `CONCURRENT_MODIFICATION` responses) — possible duplicate webhook delivery or a scheduler running more often than intended.
- **Rapid growth of `app_logs` or `trace_spans`:** expected to be high-volume, but sustained unexpected growth is your cue to prioritize moving them to external tooling.
- **`shedlock` row with `lock_until` in the past and no completed job:** a crashed instance likely left a stale lock — needs manual clearing and investigation into why the instance died mid-job.
- **Duplicate customer-facing notifications reported:** should be prevented by `uq_notification_log_daily_dedup` — treat a genuine duplicate as a bug, not expected behavior.
- **`audit_logs` integrity:** periodically verify every `customer`/`staff` `actor_id` resolves to a real row in the table implied by `actor_type`, and that every system-actor row (`retry_scheduler`, …) carries its reserved `SystemActors` id — this isn't enforced by a foreign key, only by application discipline.
- **Role/permission access reviews:** query `role_permissions` joined to `staff_users` on a routine schedule (not just during incidents) as part of standard access governance.
- **Refund reason consistency:** `refunds.reason` is free text; watch for drift into inconsistent values over time if application code isn't disciplined about using a fixed set of reason strings.
- **Flyway deployment state:** check `flyway_schema_history` after any failed or interrupted deployment before assuming an environment is current.
- **Verification emails failing to send (`FR-30`):** registration still succeeds when the email can't be sent, so a mail outage is silent to customers until they notice no email arrived. Watch for `verification email failed for customer …` warnings from `VerificationEmailListener` (the cause chain carries the real SMTP error; a server that accepts the connection and never answers shows as `java.net.SocketTimeoutException: Read timed out` after about 5s, from the SMTP timeouts in `application.yaml`, and registration still succeeds), and for new customers with a `registered` but no `email_verification_sent` entry in `audit_logs` — see `COMMON_QUERIES.md` §4. From Wave 4.6 (§15) the SMTP warning is logged by `messaging-service`, and the audit row is written when the outcome reaches core, so allow a few minutes' grace before treating a missing entry as a failure.
- **Messaging queues (§15, once built):** any message in `message-requested-dlq` or `message-delivery-result-dlq` is a real failure; inspect it, fix the cause, then replay or purge it (the DLQs hold message bodies, which can contain tokens, for up to 14 days). Also watch `message_requests` rows still `pending` after a few minutes (`COMMON_QUERIES.md` §5) and the depth of the two main queues: a growing `message-requested` means `messaging-service` is down or slow, a growing `message-delivery-result` means core's listener is.
- **AI assistant (§14, once built):** watch `subscribemaster.assistant.requests` by outcome (a rise in `error`/`timeout` means the provider is struggling; the circuit breaker should already be serving 503 `ASSISTANT_UNAVAILABLE`), and daily token totals in `assistant_usage` against the provider's spending limit. If something goes wrong with the model's behavior, `app.assistant.enabled=false` turns the assistant off with a configuration change, no code change.
- **Vault sealed, or a token/lease renewal failing:** page immediately for a sealed Vault (the application can't retrieve secrets at all); track renewal failures separately from generic connectivity errors, since the fix differs from "Vault is unreachable."

---

## 12. Known trade-offs (not gaps — deliberate decisions worth knowing about)

- **RBAC (roles/permissions) instead of a simple `USER`/`ADMIN` flag.** More granular and extensible than what the original spec described, but it's a structural departure — worth flagging if this project is ever compared line-by-line against a simpler reference implementation.
- **Transactional boundaries are entirely application-level.** The schema supports data integrity through constraints (`ON DELETE RESTRICT` on financial records, `CHECK` constraints, optimistic locking), but `@Transactional` demarcation itself is code, not something the database enforces on its own. Get code review specifically focused on transaction boundaries around any multi-table write involving `payment_history`.
- **`app_logs`/`trace_spans` living in the primary database is a starting point, not an endorsement.** Both are explicitly flagged as likely candidates to externalize once volume becomes a real concern — build with that migration in mind rather than assuming they'll stay here indefinitely.
- **The AI assistant's chat history is held by the client until `FR-51` (Wave 8).** Wave 5.8's assistant is stateless on the server apart from usage rows; server-side conversations arrive with the retention job that keeps them bounded. Building storage first, without retention, would mean an unbounded table of personal data in between.
- **Messaging is at-least-once, so an email can occasionally be sent twice (§15).** `messaging-service` keeps no state, so a crash after sending but before reporting the outcome makes the queue redeliver the request. Accepted: rare, and harmless for verification links and one-time codes. Removing it would mean giving the service its own database.
- **No formal risk register or DAR (Decision Analysis and Resolution) artifact.** A CMMI-style assessment flagged this as a gap. Deliberately not adopted: this project already does the actual substance of DAR — real alternatives considered, real trade-offs weighed, real outcomes recorded — inline, next to the decision it explains (see, e.g., the 2FA mechanism choice in `login_2fa_sequence.md`, the citext-vs-normalization discussion in `RegistrationRequest`, or the URL-vs-header versioning choice behind `NFR-25`). A separate, formal, weighted-criteria document would duplicate that same information in a second place — precisely the anti-pattern this project has avoided elsewhere (see §6.4's reasoning for why `notification_log`/`audit_logs`/plain logging stay separate by purpose rather than merged). Formal DAR exists to protect multi-stakeholder organizational decisions from disagreement or turnover; a solo project has neither problem to solve.

---

## 13. Module boundary strategy (planned, Wave 4.5 — not yet started)

### 13.1 Package-per-domain, enforced by Spring Modulith — not a multi-module build, not microservices

The scope is package-level module boundaries within the existing single Maven artifact and single Postgres instance: each domain's top-level package (`auth`, `customer`, `auditlog`, `subscribe`, `idempotency`, `message`, `notifylog`, and whatever later waves add) becomes an enforced boundary — internals (repositories, entities) made package-private, cross-domain calls only through a deliberate API, verified automatically by Spring Modulith's `ApplicationModules.verify()` rather than left to convention. This deliberately stops short of a multi-module Maven build (separate `pom.xml` per domain) and stops well short of physical microservice extraction (separate deployables, separate databases, network calls between domains). Both are legitimate *next* steps if this project ever needed independent scaling or deployment of individual domains — neither is needed to get the actual benefit being sought here, which is compiler-enforced boundaries and a build-time check standing in for the code review a solo project doesn't get. *(Wave 4.6 then takes the extraction step for one module only, `message`, to practise it on a small, stateless piece: see §15.)*

### 13.2 Why Wave 4.5, not right after the first violation was found, and not at the end

The first real cross-domain violation (`AuthService` → `CustomerRepository`/`Customer`) exists as early as Wave 1. The instinct to fix it immediately was deliberately overridden — see `IMPLEMENTATION_BACKLOG.md`'s Wave 4.5 rationale for the three reasons in favor of waiting until Wave 4 completes rather than acting the moment the violation was spotted. The honest cost of that choice, estimated, when Wave 4.5 was planned during Wave 1, against the project's size then (2 of 12 planned domains built) versus its expected size at the end of Wave 4 (~4 domains):

- **Without touching the database:** package reorg, visibility restriction, Modulith tooling, and the event-based decoupling convention — roughly 12–20 hours at Wave 1's size; roughly the same order of magnitude at Wave 4.5's size, since the *number* of domains needing a facade grows linearly, not the difficulty of building any one facade.
- **Including the database:** schema-ownership decisions, retrofitting existing tables' foreign keys, and re-verifying the full Testcontainers-based test suite — roughly an *additional* 15–20 hours at Wave 1's size, growing faster than linearly the longer this is deferred, since later domains' tables accumulate more real foreign-key relationships to unwind (subscriptions → customers, payments → subscriptions, etc.) the longer they're built without the boundary in place.

Waiting past Wave 4.5 — e.g. until Wave 11's quality gate — was rejected for the reason implied above: by then all 12 domains exist, coupling has had the maximum possible time to accumulate, and the retrofit risk (how much working code has to be touched at once to fix it) is at its highest, not its lowest. Wave 4.5 is the point where "enough real coupling exists to make this a genuine exercise" and "not so much that fixing it is a project-wide rewrite" both hold at once.

### 13.3 The specific violation this wave starts from

`AuthService` (package `auth`) directly injects `CustomerRepository` and constructs/reads `Customer` (package `customer`) — a JPA repository and entity, both `customer`-owned internals, used directly by another domain's business logic. The fix is a facade: `customer` exposes an explicit lookup API (a service method returning whatever `auth` actually needs — not the entity itself), `CustomerRepository` and `Customer` become package-private, and `AuthService` is refactored to call the facade instead. This is the template the wave's `NFR-26` issue generalizes to whatever equivalent violations exist by the time Wave 4 completes.

### 13.4 Database scope: schema partitioning, not schema separation

`audit_logs.actor_id`/`resource_id` already have no real foreign key — deliberately, since they're polymorphic across `customer`/`staff` (§6.1) — and that's the existing precedent `NFR-29` generalizes: where a genuine module boundary is being crossed, the foreign key is replaced with an application-enforced reference instead of a database-enforced one. This does not mean every foreign key disappears — a subscription still has a real, DB-enforced foreign key to the customer that owns it if both stay within a boundary that's allowed to know about the other directly (to be decided as part of `NFR-26`'s design work, not assumed here). The point is a deliberate, reviewed decision per relationship, not a blanket rule.

---

## 14. AI assistant (planned, Wave 5.8 — not yet started)

Full design: `design-docs/ai_assistant.md`. Requirements `FR-50`–`FR-54`, `NFR-49`–`NFR-51`.

### 14.1 The backend is the only thing that talks to a model

A future UI (or `curl` today) calls `POST /api/v1/assistant/chat` on this application; only the `assistant` module calls a model provider. That keeps the provider key on the server, puts every assistant request behind the same customer security chain and per-customer scoping as any other endpoint (`FR-04`), and makes changing providers a server-only change. Replies stream back as server-sent events.

### 14.2 Provider-agnostic by construction (`NFR-49`)

Spring AI's `ChatClient`/`ChatModel` is the module's only model interface, and the provider is chosen by configuration. A deterministic stub is the default for `dev` and all tests, Ollama is an optional free local model, and a hosted provider is chosen later against recorded criteria (no training on API data, retention, processing region, tool support, price). No hosted provider, AWS Bedrock included, is committed to yet. A test fails the build if provider-specific classes leak outside `assistant.internal.provider`.

### 14.3 What the model can and can't reach

The safety of this design doesn't rest on the prompt. It rests on structure:
- **No write tools.** The assistant can't pause, cancel, pay or refund anything; at most it explains how.
- **Tools are bound to the caller.** The customer id comes from the security context, never from an argument the model fills in, so a prompt-injected model can still only read the calling customer's data.
- **Data sharing is opt-in (`FR-52`).** While it's off, data tools aren't registered for the request at all.
- **Minimized results.** No ids, emails, payment methods or Stripe references go to the model, so PCI scope doesn't grow.
- **Figures come from our code.** Totals and conversions are computed by existing services; the eval suite (`NFR-51`) checks that every number in a reply appears in a tool result.

### 14.4 Where assistant data lives

Following §6.4: per-request usage (provider, model, tokens, outcome; no content) goes to `assistant_usage`, which is also what rate limits and budgets count (`NFR-50`). Conversation content goes to `assistant_conversations`/`assistant_messages` (`FR-51`), deleted after a retention period. Only security-relevant changes go to `audit_logs`: the data-sharing opt-in, a customer deleting a conversation, and the retention job's runs (system actor `assistant_retention`). Prompt and reply text never go to application logs at INFO or above. Every table references `customer_id` without a database foreign key, per `NFR-29` (§13.4).

---

## 15. Messaging service extraction (planned, Wave 4.6 — not yet started)

Full design: `design-docs/messaging_service_extraction.md`. Requirement `NFR-52`.

### 15.1 One module, two deployables, two queues

The `message` module's delivery side (dispatcher, `ChannelSender`, `EmailSender`, later `SmsSender`) runs as `messaging-service`, its own Spring Boot application and container, built from the sibling Maven project `messaging-service/`. Core keeps `MessageService` as the module's API. The two talk only through SQS, in both directions: core publishes `MessageRequested` to `message-requested`, and `messaging-service` publishes `MessageDeliveryResult` to `message-delivery-result`. Each queue has a dead-letter queue. Locally and in tests, ElasticMQ stands in for SQS, speaking the same API, so no code differs between a laptop and AWS. Running both containers on the same host changes nothing here: the process boundary, not the machine, is what makes in-process Spring events stop working.

### 15.2 The outbox is the publication registry

Core never calls SQS inside a business transaction. `MessageService.send` writes a `message_requests` row and publishes an `@Externalized` event, and Spring Modulith's event publication registry (`NFR-28`) stores that event in the same transaction and sends it after commit, resubmitting if SQS was unreachable. So a request is either committed with its business change or not at all, and once committed it isn't lost.

### 15.3 Consumers are idempotent; delivery is at-least-once

Both queues can deliver a message more than once. Core's result listener only changes a `message_requests` row while it's `pending`, so a duplicate outcome is ignored. `messaging-service` has no state to deduplicate with, so a duplicate request can send a duplicate email (§12). `auth` audits the outcome from an in-process event the listener publishes, never from the queue directly, so domain modules stay unaware of SQS.

### 15.4 Where the data lives

`message_requests` (core, `message` module) holds the correlation and outcome, and never the recipient or body. Message bodies, which can contain raw tokens, exist only in `event_publication` until externalized (completed publications are deleted), in the queues until consumed (encrypted at rest in AWS), and in the DLQs when something fails. Neither side logs them.

**For developers:** see the checklist item in §10. New message purposes (2FA codes, SMS, password reset, staff invitations) widen `message_requests`' `purpose`/`channel` checks in their own migrations; new channel senders are built in `messaging-service`.

**For ops:** see §11's "Messaging queues" item.

# Staff-Managed Subscription Provider Catalog — Design Decisions

Captures the design decisions made for `FR-35` (staff management of the
`subscription_providers` catalog). Written ahead of implementation; the
questions it left open were settled on 2026-11-27 and are recorded under
"Scope" below; the decisions made during implementation (2026-12-09 and
2026-12-10, including optimistic locking) are recorded alongside them. **Not sourced
from `task.pdf`** — added deliberately, surfaced while auditing
`SubscriptionControllerCreateTest`'s fixture data for realism against
`ARCHITECTURE.md` §3.3's previously-undecided category-population question.
Depends entirely on `FR-06` — see `staff_authorization_design.md` for the
staff authentication/permission mechanism this feature is the first real
consumer of. Supersedes prior in-chat discussion — this is the single
source of truth going forward.

## Why this feature, and why now

Chosen deliberately as the first thing built on top of `FR-06`'s new
staff-permission infrastructure, ahead of Wave 2's other items (`NFR-36`,
`NFR-38`; `FR-33`/`FR-34` moved to Wave 5.5 in the 2026-10-23 rebalance,
and `FR-05` to Wave 5.7 on 2026-11-12) and well ahead of `FR-28` (partial refunds, Wave 7). Rationale:
this is catalog metadata, not money — a much safer place to find bugs in
brand-new permission-enforcement wiring than making financial refunds the
first real test of it. **Scheduling: built immediately after `FR-06`**, not
placed in a later wave.

## Scope: create, update, deactivate — no hard delete

- **Create** and **update**: name, category, `logo_url`, `website_url`.
- **Deactivate**, not delete: adds `subscription_providers.deleted_at`.
  Deliberately rejected a hard delete gated by a "have any subscriptions
  ever referenced this" check — soft delete is strictly safer (nothing is
  ever destroyed, no check can have a gap) and matches the pattern already
  used for `customer_subscriptions`/`customer_payment_methods`.
- **List** (added when the open questions were settled): staff can list
  the whole catalog, deactivated providers included, so they can see what
  exists before creating or renaming one. Needs its own `view_providers`
  permission (see "Access control").
- **Settled 2026-11-27** (these were open when this doc was written):
  - **Name clashes on create and rename:** both are checked against other
    *active* providers and rejected with `409 PROVIDER_NAME_TAKEN`. The
    service checks first for a clean error; the partial unique index (see
    "Schema changes") is the backstop if two requests race, and its
    violation is mapped to the same 409. Renaming a provider to its own
    current name isn't a clash.
  - **Endpoints:** under `/api/v1/staff/providers`, in the staff OpenAPI
    group: `GET` (list), `POST` (create), `PUT /{id}` (update, replacing
    all four fields; a field left out is cleared) and
    `POST /{id}/deactivate`. Updating a deactivated provider is `404`, as
    if it didn't exist; deactivating one again is
    `409 INVALID_STATE_TRANSITION`.
  - **Seed file:** `R__seed_subscription_provider_catalog.sql`'s
    `ON CONFLICT (name)` must name the partial index's predicate
    (`WHERE deleted_at IS NULL`), or Postgres finds no matching unique
    index once `V14` drops the plain `UNIQUE` and the seed fails on every
    fresh database. Fixed in `V14`'s commit.
- **Settled during implementation (2026-12-09):**
  - **One way to store "no value".** A blank or whitespace-only `category`,
    `logo_url` or `website_url` is stored as `NULL`, never as `""`, on both
    create and update. Otherwise "no category" could be stored two ways,
    and every reader (the subscription category snapshot, a future filter)
    would have to check for both. Names are stripped before the clash
    check, so `" Netflix "` clashes with `Netflix`.
  - **`PUT` is a full replace.** All four fields are taken from the
    request, so sending `null`, a blank value, or leaving a field out
    clears it. There is no partial update (`PATCH`): the form always sends
    the whole provider, and a full replace keeps "clear this field" simple.
  - **A no-change update is a no-op.** If the request matches the stored
    provider (after stripping and blank-to-null), nothing is saved and
    nothing is audited, and the provider is returned with a `200`. A name
    that differs only in surrounding spaces counts as no change.
- **Still out of scope, deliberately deferred:**
  - **Reactivation.** Not supported: no endpoint, and a deactivated
    provider can't be updated. To bring a provider back, staff create a new
    one with the same name, which the partial index allows once the old row
    is deactivated. Revisit only if a real need appears.
  - **The seed undoing staff edits.** Repeatable migrations re-run whenever
    their file changes. If the seed changes after staff have renamed or
    deactivated a seeded provider, it inserts that provider again under its
    original name. Freezing the seed (stop editing it, or move its rows into
    a versioned migration) is parked in `FUTURE_RELEASES.md` (2026-12-10):
    while the project is in development no real staff edit the catalog, so
    there is nothing to undo yet.

## Access control: four permissions, all assigned to `admin` for now

Per `FR-06`'s data-driven principle, this is **four separate permissions**
— `create_providers`, `update_providers`, `deactivate_providers`, and
`view_providers` for the list (added 2026-11-27) — not one combined
"manage" permission. The `permissions` table's own schema (`resource` +
`action` columns) is built for exactly this granularity, matching how
`ARCHITECTURE.md` already describes `billing_admin`/`support_agent` as
having distinct, non-overlapping permission sets rather than one blanket
flag. All four are seeded and assigned only to `admin` today (`V14`, with
its own explicit grant, since `V1.1`'s grant to `admin` ran once) — nothing
stops a later decision to also grant one of them to a different role
without any code change, which is the entire point of building it this way.

**Per-admin restriction considered and rejected.** Checked the actual schema
(`staff_users` → single `role_id` → `role_permissions` → `permissions`):
there is no granularity finer than role. Every staff member holding `admin`
gets identical permissions to every other admin. Building per-user
overrides would be a genuinely new RBAC capability, not justified for this
one feature — accepted as the correct scope boundary, not a gap.

## Schema changes

One migration (`V14`), four changes to `subscription_providers`:

1. **Add `updated_at TIMESTAMPTZ NOT NULL DEFAULT now()`.** The table was
   insert-only until now (seeded once, never edited), correctly excluded
   from `updated_at` under NFR-07's own stated logic ("append-only tables...
   only ever get `created_at`"). This feature makes the table genuinely
   mutable, which moves it out of that exception — per the standing
   convention, it needs `updated_at` too, not just `deleted_at`.
2. **Add `deleted_at TIMESTAMPTZ`** (nullable) — the soft-delete flag.
3. **Replace `name TEXT NOT NULL UNIQUE` with a partial unique index**:
   `UNIQUE (name) WHERE deleted_at IS NULL`. A plain `UNIQUE` constraint
   would permanently reserve a deactivated provider's name — "Netflix"
   could never be re-added if the original row was ever deactivated, even
   by mistake. The partial index frees the name once its row is
   deactivated, while still preventing two *active* providers from
   colliding.
4. **Add `version INTEGER NOT NULL DEFAULT 0`**, mapped with `@Version`
   (`NFR-04`), the same column `customer_subscriptions` got in `V4`. See
   "Concurrent changes" below for why a mutable catalog needs it.

## Concurrent changes: optimistic locking

Once staff can edit the catalog, two requests can act on the same provider
at once. Hibernate's default `UPDATE` writes back **every** column as the
request read it, not just the ones it changed, so without a version check
the later save silently wins:

| Race | Without `@Version` | With `@Version` |
|---|---|---|
| Two updates | The second overwrites the first, and its audit `details` record "from" values that were already out of date | The second gets `409 CONCURRENT_MODIFICATION` |
| An update overlapping a deactivate | The update writes back `deleted_at = NULL`, **reactivating** the provider, which contradicts "no reactivation", with a `PROVIDER_DEACTIVATED` audit row that's no longer true | The update gets `409`; the provider stays deactivated |
| Two deactivates | Both pass the "already deactivated" check, both return 200, and two `PROVIDER_DEACTIVATED` rows are audited | The second gets `409`; one audit row |

- **No new error handling.** The stale save throws
  `ObjectOptimisticLockingFailureException`, which `GlobalExceptionHandler`
  already maps to `409 CONCURRENT_MODIFICATION` for subscriptions. It isn't
  a `DataIntegrityViolationException`, so `update()`'s name-clash catch
  doesn't swallow it. Nothing is audited for the losing request, and the
  server doesn't retry it.
- **Server-side only.** The version isn't in `ProviderResponse`, and
  clients don't send it back (no `If-Match`). That catches requests that
  overlap in the database, not "two admins each had the edit form open for
  ten minutes". A client-visible version is a project-wide decision, since
  subscriptions have the same gap, so it's deferred rather than decided
  here for providers alone.
- **Tests.** `ProviderCatalogServiceTest` (the failure propagates
  unaudited), `StaffProviderControllerTest` (it becomes `409
  CONCURRENT_MODIFICATION`), and `StaffProviderApiIT` (the real race
  against Postgres, driven with an outer transaction and an independent
  one that commits a deactivate in between, as
  `CustomerSubscriptionOptimisticLockingIT` does).

## Category snapshot semantics — resolves `ARCHITECTURE.md` §3.3

This decision retroactively answers the question `ARCHITECTURE.md` §3.3
flagged as deliberately left open ("the *behavior* is an application
decision not yet made"): **yes, `create()` auto-populates
`customer_subscriptions.category` from the provider's category at creation
time — but only as a one-time snapshot, not a live link.**

- If a provider's category is later changed (or the provider is
  deactivated), **existing subscriptions that already reference it keep
  their original `category` value unchanged.**
- Only subscriptions **created after** the provider change pick up the new
  category.
- This matches a pattern already established elsewhere in this schema —
  `payment_history.exchange_rate_applied` freezes the rate used at payment
  time rather than tracking the live rate. Category-at-creation is the same
  idea applied to a different field.
- `ARCHITECTURE.md` §3.3 is updated alongside this doc to record the
  decision and stop describing it as open.

## Backend enforcement of deactivated providers

The (out-of-scope) customer-facing UI is expected to only list active
providers in its create dialog, but **the backend must not rely on that
alone.** `SubscriptionService.create()` must treat a deactivated
`providerId` (`deleted_at IS NOT NULL`) as `404`/`EntityNotFoundException`
— identical to a `providerId` that doesn't exist at all — defense in depth
against a stale page, a direct API call, or a race between page-load and
submission.

**`update()` does not need this check, and it's worth being explicit about
why not.** Investigating this exact question surfaced that a subscription's
`providerId` can never change after creation at all — no setter exists on
`CustomerSubscription`, and the column is `updatable = false` by design.
Wanting to "switch providers" on an existing subscription doesn't map to a
real operation this system should support — a Netflix subscription can't
become a Spotify subscription; the correct action is cancelling the
existing one and creating a new one against the desired provider. That's
simpler, not a limitation: `update()` never resolves a provider from client
input at all, so there is no "new provider" for it to validate.

(This same investigation surfaced a separate, pre-existing bug — `update()`
was resolving `providerName` from the client-supplied `request.providerId()`
instead of the subscription's real, stored `providerId` — and a related API
consistency gap, `subscriptionId` living in the request body instead of the
URL path like every sibling endpoint. Both were fixed in the Wave 3 merge (d09ccbd): `update()` now resolves the name from the stored `providerId`, and the id is a path variable on `PUT /api/v1/subscribe/{id}`.)

## Audit logging

Three new `AuditAction` values: `PROVIDER_CREATED`, `PROVIDER_UPDATED`,
`PROVIDER_DEACTIVATED` (not `PROVIDER_DELETED` — nothing is destroyed).
Per the pattern already established when subscription create/update audit
logging was added, this is a **two-part cost, not just a Java enum
change**: `audit_logs.action`'s CHECK constraint (`audit_logs_action_check`)
also needs a migration to widen it to include the three new values, or
every write will be rejected at the database level regardless of what the
application code does. Console (SLF4J) logging of who/what/when, matching
the existing service-layer pattern (`logger.info("Subscription {} created
for customer {}", ...)`), applies here the same way.

**What each entry records** (`audit_logs.details`, `NFR-41`), with the staff
user as actor, `subscription_provider` as the resource and the provider's
id as the resource id:

| Action | `details` |
|---|---|
| `PROVIDER_CREATED` | `{"name": ...}` |
| `PROVIDER_UPDATED` | Only the fields that changed, in the order name, category, `logoUrl`, `websiteUrl`, each as `{"from": ..., "to": ...}`. A field that had no value has `"from": null`. A no-change update writes no entry. |
| `PROVIDER_DEACTIVATED` | `null`. The action itself says what happened. |

Each entry is written in the same transaction as the change, so a rejected
or rolled-back request (a name clash, a stale `@Version`, a second
deactivate) leaves no audit row. `StaffProviderApiIT` checks this against
real Postgres, including that a `null` "from" survives the JSONB round
trip.

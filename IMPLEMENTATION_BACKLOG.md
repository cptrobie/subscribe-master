# Implementation Backlog & Prioritization

**Purpose:** a ready-to-open GitHub Issues backlog, one issue per FR/NFR from `subscribe_master_requirements.md`, sequenced into waves. This document captures *why* the sequencing is what it is, so the ordering itself is a documented decision, not an arbitrary list.

---

## How to use this

1. Open one GitHub Issue per row below, titled exactly as shown (`[FR-01] User registration endpoint`) — this keeps every issue traceable back to its requirement ID in `subscribe_master_requirements.md`.
2. Work waves roughly in order — later waves generally depend on earlier ones (see rationale per wave).
3. Within a wave, issues can usually be worked in parallel or in any order unless a note says otherwise.
4. Some issues will decompose into implementation subtasks once picked up (e.g. `FR-12` likely splits into "create Stripe payment intent," "handle webhook," "persist `payment_history` row") — use the issue's checklist feature for that; it doesn't need a new top-level requirement ID.
5. Apply a size label (`S`/`M`/`L`) to each issue when you open it, using the rubric below, **and exactly one `domain:*` label** (`NFR-30`) — the taxonomy and what each label covers are in `scripts/one_time/tag_issues_by_domain.sh`'s header. This applies to every new requirement, including ones added later through an `*_add.sh` script (pass both labels to `gh issue create --label`). Run `scripts/issue_hygiene/check_domain_labels.sh` afterwards; it lists any issue missing a domain label (or carrying two).
6. Copy the relevant work-type checklist(s) from **"Issue checklists by work type"** below into the issue as a task list, based on what kind of work it actually involves — not every checklist applies to every issue, and most issues will pull from more than one (e.g. a new endpoint usually touches both the "REST endpoint" and "service" checklists).
7. Create a branch off `main` named `<type>/<id>-<short-kebab-description>`, using the same type vocabulary as commit messages (`feature`, `fix`, `chore`, `docs`) plus the lowercase requirement ID — e.g. `feature/fr-01-user-registration`. The ID alone is enough for traceability; the wave number is deliberately left out of the branch name, since that mapping already lives in this document and would just be a second place to keep in sync if an issue ever moves waves.
8. Open a pull request against `main` when the work (and its checklist) is done, rather than pushing directly — this is what actually exercises `ci.yaml`'s `pull_request` trigger, giving you a CI result to check before merging rather than only discovering a break after it's already on `main`.
9. **Merge, don't squash**, when merging the PR. Several of today's Wave 0 commits carried detailed root-cause explanations worth preserving verbatim in history (see the `V4` migration fix, the Testcontainers/Vault debugging) — squashing would collapse that kind of detail into a single message, making it harder to re-trace later.

---

## Sizing labels (S / M / L)

For a solo project, a full story-point/planning-poker system is overhead with no one to calibrate against — but a rough size still helps with pacing and knowing what you're committing to before you start. This is time-boxed effort estimation, anchored to concrete criteria rather than gut feel:

| Label | Rough effort | Criteria (if any one applies, round up to the next size) |
|---|---|---|
| **S** — Small | Half a day or less | Touches one class/file, or a small addition to an existing one. No new external integration. No new database interaction beyond a simple query. |
| **M** — Medium | 1–2 days | Touches multiple layers (controller + service + repository). Moderate new business logic. May involve a new but well-understood integration pattern (e.g. a new endpoint following an existing convention). |
| **L** — Large | 3+ days / spans multiple sessions | New external integration from scratch (Stripe, cbu.uz, Vault). Complex business logic with several edge cases (retry/dunning, refund proration). Crosses many tables or services. Anything you can't clearly picture the full implementation of yet. |

**Two calibration rules:**
- **If you're unsure between two sizes, pick the larger one.** Underestimating causes more friction (a Small that becomes a two-day slog feels like failure; a Medium that takes half a day feels like a win) than overestimating does.
- **`(standing)` convention items get sized as "establish the convention," not "guarantee it forever."** E.g. `NFR-01` (layered architecture) is realistically an `S` to write down and start following — its actual cost is paid continuously across every future PR, which sizing can't capture and shouldn't try to.

The size labels below are a starting estimate made with full context of the schema and design decisions — expect to revise a few once you're actually inside the code and the real shape of the work becomes clearer. That's normal; update the label on the issue itself rather than here, since this document is the initial estimate, not a live tracker (same principle as the frozen-snapshot framing in `subscribe_master_requirements.md`).

---

## Two kinds of NFRs — tracked differently

Not all NFRs are "features" that get built once and marked done. Splitting them matters for how you actually track them:

- **Discrete, buildable items** — optimistic locking, exception handling, auditing, tracing, caching, CI/CD, Compose, migrations tooling. These get an issue and close normally.
- **Standing conventions, enforced continuously** — layered architecture (NFR-01), code style (NFR-06), Clean Code principles (NFR-10), constructor injection (NFR-14), no eager fetching (NFR-15), no native SQL (NFR-16). These aren't things you build once; they're a definition-of-done applied to *every* PR. Opening an issue for these is still useful (as a place to document the standard and link violations), but "closing" it doesn't mean "compliance is now guaranteed forever" — it means the standard is documented and enforced going forward (e.g. via PR review checklist or a linter/static analysis rule, not a one-time task).

The backlog below still lists one issue per NFR either way, but issues in the second category are marked **(standing)** so nobody expects them to behave like a normal feature ticket.

---

## Three kinds of work — and where each one "lives"

Sorted out concretely while closing out Wave 0's Swagger issue (`NFR-09`), which turned out to span two of these at once and made the distinction worth writing down properly:

| Category | What it means | Example | How it closes |
|---|---|---|---|
| **One-time setup** | Real, bounded work — add a dependency, write config, build a script | `NFR-09`'s dependency + base `OpenApiConfig` setup | Closes normally, once, when the work is actually done |
| **Standing convention** | A rule documented once, then enforced continuously per-PR via checklist — never "done" in the sense of finished, but "established" in the sense of written down and checkable | `NFR-01`, `NFR-14`, `NFR-15`, `NFR-16` (layered architecture, constructor injection, LAZY fetching, no native SQL) | Closes once the convention is *documented in checkable form* — not when compliance is "guaranteed forever," which no issue could actually prove anyway |
| **Recurring-in-substance work** | Something that will genuinely happen many times across the project, but doesn't get its own issue each time — instead, it's folded into a checklist applied to *every* relevant future issue | Swagger annotations on each new controller, going forward | Never "closes" as its own thing — verified per-PR via checklist, then audited once at the end (Wave 11's `NFR-09` verification pass, `#50`) |

---

## Issue checklists by work type

Most issues involve one or more of these categories. Pick whichever apply and paste that checklist into the issue when you start it — this is how the "standing convention" NFRs (§ above) actually get enforced per-PR, rather than only existing as an abstract policy nobody checks against.

**Always applies, every issue, no exceptions:**
- [ ] Code style follows the Google Java Style Guide (NFR-06) — enforced by `mvn spotless:check`, see note below
- [ ] Reads as Clean Code — clear naming, no dead code, no commented-out blocks left in (NFR-10)
- [ ] Touched an open cross-cutting NFR (e.g. a new `AuditAction` for NFR-17, a new controller for NFR-09, new tests for NFR-11)? Add a `Refs: NFR-xx` trailer to the commit, and once the PR merges, post a progress comment on that NFR's issue — see note below

**On NFR progress comments, specifically:** cross-cutting NFRs (`NFR-17`, `NFR-09`, `NFR-11`, `NFR-07`, `NFR-30`, and similar) stay open across many waves and are advanced in small slices by unrelated PRs. Without a note on the issue, those slices are only recoverable by digging through `git log` — which is exactly what happened with `NFR-17` (#45), where `V10` and two `V11` widenings went unrecorded for a month. So when a PR advances one, add a short comment to the NFR's issue after merging: one table row per change (`date | commit | PR | change`), opening with the date of the previous comment so the next one only needs to scan newer commits. No time entry goes on these comments; the hours stay on the issue that did the work. The `Refs: NFR-xx` trailer (one line per NFR, at the end of the commit message) is the backstop: `git log --grep='NFR-17'` finds every relevant commit even if a comment was missed.

**On `NFR-06` enforcement, specifically:** Spotless (Google Java Format) is wired into `verify`, scoped via `ratchetFrom origin/main` to only files that changed since the last merge — existing, untouched files stay exempt indefinitely, so adopting the tool didn't require a one-time reformatting pass across the whole codebase. Run `mvn spotless:apply` to auto-fix formatting on whatever you've changed before committing, or `mvn spotless:check` to just see violations without fixing them. **No manual tracking of "which files still need reformatting" is needed or maintained** — every file eventually gets touched for some other reason over the life of the project, and gets swept into compliance at that point as a natural byproduct, not a separate task.

**New REST endpoint / controller:**
- [ ] Path is prefixed with a version segment (`/api/v1/...`), not bare (NFR-25)
- [ ] **(POST with side effects a retry would repeat; login and state-machine transitions such as pause/cancel/resume are exempt, see NFR-24)** Accepts and honors an `Idempotency-Key` header — checks `idempotency_keys` before re-running any side effect, validates `request_hash` on key reuse, stores the outcome after a successful first run (NFR-24)
- [ ] Swagger/OpenAPI annotations present (NFR-09)
- [ ] Controller contains no business logic — delegates to a service, stays thin (NFR-01)
- [ ] Constructor injection only, no field injection (NFR-14)
- [ ] Errors bubble up to the global exception handler rather than being caught/formatted locally (NFR-02)
- [ ] Logging uses SLF4J at appropriate levels; no secrets/PII logged (NFR-23)
- [ ] Request/response uses DTOs — entities are never returned directly
- [ ] **(Staff-only endpoints)** Enforces the correct permission via a data-driven check (e.g. `hasAuthority(...)` against `role_permissions`), never a hardcoded role name (FR-06) — added once `FR-06` existed to enforce for a real staff-facing endpoint; see `staff_authorization_design.md`

**New JPA entity / mapping:**
- [ ] Every association explicitly marked `LAZY` (NFR-15)
- [ ] `created_at`/`updated_at` present if the row is mutable, matching the pattern already established across the schema (NFR-07)
- [ ] `@Version` mapped if this entity needs optimistic locking (already required on `customer_subscriptions`/`payment_history` — consider whether a new entity needs it too) (NFR-04)
- [ ] Entity lives in the correct package per layered architecture (NFR-01)

**New repository / query method:**
- [ ] Uses JPQL or the Specification API — no native SQL (NFR-16)
- [ ] Paginated (`Pageable`) if the result set could grow unbounded
- [ ] Constructor injection only (NFR-14)

**New service / business logic:**
- [ ] Business logic lives here, not leaked into the controller (NFR-01)
- [ ] Constructor injection only (NFR-14)
- [ ] Logging uses SLF4J at appropriate levels; no secrets/PII logged (NFR-23)
- [ ] Wrapped in `@Transactional` if it touches money or spans multiple table writes (NFR-03)
- [ ] Optimistic-lock conflicts on user-initiated writes are **not** retried server-side: let `ObjectOptimisticLockingFailureException` propagate to `GlobalExceptionHandler`, which returns 409 `CONCURRENT_MODIFICATION` (NFR-04, `ARCHITECTURE.md` §5.1). Only non-interactive writers (schedulers) decide whether to retry
- [ ] Writes an `audit_logs` entry if this is the kind of action that should be auditable (NFR-17)

**New scheduled job:**
- [ ] Uses ShedLock so it can't run concurrently across multiple instances (FR-21)
- [ ] Constructor injection only (NFR-14)
- [ ] Logging uses SLF4J at appropriate levels; no secrets/PII logged (NFR-23)
- [ ] Outcomes are logged appropriately — `notification_log` if it's a customer-facing notification

**New Flyway migration:**
- [ ] Placed in `src/main/resources/db/migration/`, correctly named (`Vx__description.sql`, or `R__` for repeatable)
- [ ] Status/enum casing follows the existing convention — lowercase, except `customer_subscriptions.status` (see `COMMON_QUERIES.md`)
- [ ] Any index expression using a function is checked for the `IMMUTABLE` requirement before assuming it'll apply cleanly (see `V4`'s history for exactly why)
- [ ] Actually run — via `flyway migrate` or `mvn verify` (Testcontainers) — not just reviewed by eye

**New external integration (Stripe, cbu.uz, additional Vault usage, etc.):**
- [ ] Secrets/credentials sourced from Vault — never hardcoded, never in `.env` (NFR-08/NFR-20)
- [ ] Resilience/fallback considered (Circuit Breaker pattern) if this is a live call in the request path, following the `FR-16` precedent
- [ ] Errors from the external service are translated, not leaked as raw stack traces to the client (NFR-02)

**New AI assistant tool (`FR-53`, `FR-54` and any later tool):**
- [ ] Read-only: calls an existing service through the owning module's published API and writes nothing (`FR-53`)
- [ ] The customer id comes from the security context, never from a tool argument the model fills in (`FR-04`, `NFR-50`)
- [ ] Returns a minimized DTO: no ids, emails, phone numbers, payment methods or Stripe references; lists capped (`NFR-50`)
- [ ] Every figure is computed by our code (conversions, totals); the model only words it
- [ ] Registered only when the customer's data-sharing opt-in is on (`FR-52`)
- [ ] At least one eval case added under `src/test/resources/assistant/evals/`, and the tool added to the `tool` tag's fixed set (`NFR-51`)

**New event crossing deployables (SQS queue, `NFR-52`):**
- [ ] The payload is a versioned JSON contract (`schemaVersion`) with an example in `contracts/messaging/`, and both sides' contract tests pass
- [ ] Published through Spring Modulith externalization (`@Externalized`, event publication registry) when core sends it, never with a direct client call inside the business transaction
- [ ] The consumer is idempotent: a second delivery of the same message changes nothing (e.g. a conditional update on a correlation row)
- [ ] Acknowledged only after its own effects (including any reply event) are done; a transient failure throws so the queue redelivers
- [ ] The queue has a dead-letter queue (`maxReceiveCount = 3`), declared in `compose/elasticmq/elasticmq.conf` and in the IaC
- [ ] No body, token or unmasked recipient is logged on either side (NFR-23)

**New test:**
- [ ] Follows the `SubscribeMasterApplicationIT` Testcontainers pattern if it needs a real Postgres/Vault (or, from `NFR-52`, ElasticMQ), rather than a hand-rolled setup
- [ ] Named `*Test`/`*Tests` for unit tests (runs via Surefire) or `*IT` for integration tests (runs via Failsafe) — this suffix is mechanically load-bearing, not just a style choice

---

## Time tracking process (estimate vs. actual)

This project is worked part-time, ad-hoc, whenever time permits — not on a fixed schedule. The process below is built around that constraint specifically: no live timer to remember to start, just a comment logged at the natural moment a session already ends.

**Alternatives considered, and why they weren't chosen:**
- **GitHub Projects custom fields** (native, free, zero migration) — would let "Estimated"/"Actual" live as number fields directly on each issue. Ruled out for two reasons: it isn't open source (a stated preference), and it still requires manual entry with no automatic summation — no real advantage over comments plus a script for that specific gap.
- **Super Productivity** (open source, installable desktop app, GitHub issue import) — genuinely well-built for estimate-vs-actual tracking, with a native UI for both. Ruled out for two concrete reasons: (1) its GitHub sync is one-directional — issues import in, but no time data writes back out, so the comparison would live in a second, separate system rather than on the issue itself; (2) actual time is captured via a live timer that "only works if the app is open" (confirmed via the project's own docs) — a real liability for ad-hoc work, since forgetting to hit start before a session means that time is simply lost, not just delayed.
- **A GitHub Projects board grouped by wave** was also considered and prototyped as a script, but ultimately not adopted — judged redundant once `project_time_report.sh` existed, since the report gives more precise information (real hours and variance percentages, not just card position) for less ongoing upkeep (no second system to keep in sync, no custom field to populate by hand).

Staying in `gh`/GitHub keeps the estimate, every session log, and the final total all visible directly on the issue itself — one record, not two — and logging *after* a session ends (rather than needing to remember to start a timer *before* it begins) fits ad-hoc availability better.

**Size → estimated hours mapping** (from the sizing rubric above): S = 4h, M = 12h (midpoint of the 1–2 day range), L = 24h (a floor, not a ceiling — Large is open-ended by definition).

1. **When starting an issue**, log its estimate explicitly (translating the size label into hours once):

```
gh issue comment <N> --body "Estimate: ~4h (size-S)"
```

2. **At the end of each work session** — logged retrospectively, right when you stop, not via a live timer:

```
gh issue comment <N> --body "Actual: ~45m — brief note on what got done"
```

Supports `m`, `h`, or combined (`1h 30m`) — see `scripts/time_tracking/sum_issue_time.sh` for the exact formats it parses.
3. **Before closing, to see this issue's running total** rather than summing sessions by hand:

```
./scripts/time_tracking/sum_issue_time.sh <N>
```

4. **For the whole-project picture** — every wave subtotaled, fully-closed waves collapsed to one line with variance, the current wave expanded to full per-issue detail:

```
./scripts/time_tracking/project_time_report.sh
```

5. **Close with the total copied in:**

```
gh issue close <N> --comment "Actual total: ~3h 30m across 5 sessions vs 4h estimated (size-S). Closing."
```

**A note on what "actual" measures here:** these are focused-effort hours, not calendar time. An S-sized (4h) issue might take one evening or might take three scattered sessions over a week and a half — that's availability, not an estimation miss. Don't compare hours against calendar days; compare hours against hours.

---

## Wave sizing

Every wave not yet complete targets **60–70h and is never over 80h**, using the size → hours mapping in "Time tracking process" above (S = 4h, M = 12h, L = 24h). A wave that would go over is split. New waves get a decimal number, as Wave 4.5 did, rather than renumbering, so existing `wave-N` labels and `project_time_report.sh` keep working.

Rebalanced on 2026-10-23, when Wave 8 would otherwise have reached 128h. Estimates after the rebalance:

| Wave | Hours | | Wave | Hours |
|---|---|---|---|---|
| 1 (complete) | 92 | | 6 | 72 |
| 2 (complete) | 80 | | 7 | 60 |
| 4 | 56 | | 8 | 76 |
| 4.5 | 72 | | 9 | 76 |
| 4.6 | 24 | | 10 | 64 |
| 5 | 56 | | 11 | 36 |
| 5.5 | 76 | | | |
| 5.7 | 68 | | | |
| 5.8 | 76 | | | |

A wave under 60h is fine when there's a reason:
- **Wave 4:** it's the last stop before 4.5, so padding it only delays the modulith wave.
- **Wave 4.6:** one focused step (`NFR-52`) between Wave 4.5 and Wave 5.5, which must not wait on anything else.
- **Wave 11:** it's verification, not build work.

Wave 4's figure includes `NFR-35` (S) and `NFR-47` (S). On 2026-11-12: `NFR-46` (S) was added to Wave 2 and `NFR-48` (M) to Wave 6 directly after `NFR-21` (taking it to 72h, above the 70h target but under the 80h cap), `FR-21` moved from Wave 8 to Wave 7 ahead of `FR-29`'s schedulers, and Wave 5.7 was inserted for staff administration (`FR-45`, `FR-46`), taking `FR-05` from Wave 2 and `FR-41` from Wave 7. That leaves Wave 2 at 60h, Wave 6 at 72h, Wave 7 at 60h, Wave 8 at 52h and Wave 5.7 at 52h. Wave 4.5's includes `NFR-45` (S), added 2026-11-07, which takes it to 72h: above the 70h target but under the 80h cap. The full reasoning for each move is in `design-docs/actuator_observability.md` ("Wave placement") and `design-docs/contact_preferences_and_sms.md` ("Scheduling"). `scripts/one_time/wave_rebalance_2026-10-23.sh` relabels the moved issues.

On 2026-11-17 the customer password requirements were added: `FR-47` (S) and `FR-48` (M) take Wave 5.7 from 52h to 68h, and `FR-49` (M) takes Wave 8 from 52h to 64h. Both waves had been under 60h with a recorded reason; now neither is. See `design-docs/password_change_and_reset.md` ("Scheduling").

On 2026-12-03 the AI assistant set was added (`FR-50`–`FR-54`, `NFR-49`–`NFR-51`, about 100h). Wave 5.8 was inserted for the foundation (76h: above the 70h target, under the 80h cap). `FR-51` (M) takes Wave 8 from 64h to 76h, and `FR-54` (M) takes Wave 9 from 64h to 76h; each depends on something only those waves provide (ShedLock's first use in Wave 7, and Wave 9's statistics). The table above shows the figures after this change. See `design-docs/ai_assistant.md` ("Scheduling").

On 2026-12-08 `NFR-52` (L, messaging service extraction) was added as the new Wave 4.6 (24h). It couldn't join Wave 4.5, which is at 72h (an L would take it to 96h, over the cap) and whose scope note excludes service extraction. See `design-docs/messaging_service_extraction.md` ("Scheduling").

## Wave status markers

Each wave's heading carries a marker reflecting its actual current state — updated as work genuinely happens, never aspirationally set in advance:

- **(no marker)** — Not started. The default; nothing beyond requirements/design documentation exists yet, even if that documentation is thorough.
- **🚧 In progress** — Real implementation work has begun (actual code, not just `FR`/`NFR` entries being written).
- **⏸️ Paused** — Was in progress; work has stopped for now without being complete. Given this project is worked ad-hoc and part-time (see "Time tracking process" above), pausing is expected and normal, not a sign of falling behind schedule — there is no schedule to fall behind. A paused wave differs from "not started" in that real work is already invested; a brief note on roughly where things left off is worth adding if it'll help on resumption, though not mandatory for every pause.
- **✅ Complete (verified via CI)** — Fully done and verified per this project's usual discipline (see Wave 0). Documentation existing for a wave's requirements is not sufficient for this marker on its own — only real, tested, working code earns it.

**When a wave is marked ✅, add a bold rollup line directly under its heading.** Copy the figures from that wave's `subtotal` line in `./scripts/time_tracking/project_time_report.sh` (shown once all its issues are closed), in this form:

```
**Rollup: estimated 100h · actual 87h 30m (12h 30m under, 13%)**
```

A short note under the line is worth adding when the numbers need context, such as time that wasn't logged.

Example of a paused wave with an optional resumption note:

```
## Wave 1 — Authentication core ⏸️ Paused
*(Paused as of [date] — [brief note on where things left off].)*
```

---

## Wave 0 — Project bootstrap ✅ Complete (verified via CI)

**Rollup: estimated 100h · actual 30m (99h 30m under, 100%)**
*(Only 30m was logged against Wave 0's issues, so this actual doesn't reflect the real effort — the time-tracking tooling itself (`NFR-22`) was built during this wave.)*

**Rationale:** nothing else can be built, tested, or deployed without this. Do this before writing feature code, not alongside it. This wave also absorbs the non-code setup tasks that used to sit in a separate "Environment & Third-Party Setup" bucket in the Overview graph — they're one-time bootstrap work with no real ordering dependency relative to the code-focused items below, so keeping them in a separate wave/node implied a sequencing that didn't actually exist.

**Code / tooling issues:**
- `[NFR-13] Set up Flyway and wire migrations into the build` — **[M]**
- `[NFR-12] Compose single-command startup` — **[S]**
- `[NFR-08] Environment-based configuration (dev/prod profiles, no hardcoded secrets)` — **[S]**
- `[NFR-20] Vault integration for secrets management (all environments, including local dev)` — **[L]**
- `[NFR-19] CI/CD pipeline for build, test, and deploy` — **[M]**
- `[NFR-22] Time tracking and reporting tooling (estimate vs. actual, per-issue and whole-project)` — **[M]**
- `[NFR-23] Application logging practice (levels, structure, no secrets/PII)` — **[S]** **(standing)**
- `[NFR-24] Idempotency on POST endpoints with side effects` — **[S]** **(standing)**
- `[NFR-25] URL path versioning on all REST endpoints` — **[S]** **(standing)**
- `[NFR-09] Set up API documentation (Swagger/OpenAPI)` — **[S]** — start this early so it grows with the API instead of being reconstructed at the end
- `[NFR-01] Establish layered architecture (Controller → Service → Repository → Entity)` — **[S]** **(standing)**
- `[NFR-14] Establish constructor-injection-only convention` — **[S]** **(standing)**
- `[NFR-15] Establish LAZY-fetching convention` — **[S]** **(standing)**
- `[NFR-16] Establish JPQL/Specification API convention (no native SQL)` — **[S]** **(standing)**

**Non-code bootstrap tasks** (not FR/NFR-numbered, but belong in this wave — worth their own checklist items or issues even without a requirement ID):
- Create the Stripe account and obtain API keys (store in Vault, not in code or `.env`)
- Obtain cbu.uz API access
- Provision hosting for each environment
- Provision Vault itself for each environment (dev, staging, prod) and configure the auth method (e.g. AppRole) the application will use
- Create the GitHub Issues for every item in this backlog, titled per the `[ID] Title` convention used throughout this document

---

## Wave 1 — Authentication core ✅ Complete (verified via CI)

**Rollup: estimated 92h · actual 79h 50m (12h 10m under, 13%)**
*(Started 10/SEP/2026 with FR-01. Paused for Wave 3 after the core auth work, then resumed for FR-30 onwards; closed 05/NOV/2026 when FR-40 merged in PR #139.)*

**Rationale:** every other feature is scoped to "the logged-in customer" or "the authorized staff member" — nothing downstream can be meaningfully built or tested without login working first.

- `[FR-01] User registration endpoint (/api/v1/auth/register)` — **[S]**
- `[FR-02] User login endpoint (/api/v1/auth/login)` — **[M]** — includes failed-login lockout (5 attempts/15min) and the `/api/v1` retrofit for `FR-01`/`FR-02` (`NFR-25`)
- `[FR-03] Password hashing (BCrypt)` — **[S]**
- `[FR-04] Per-user data isolation / authorization enforcement` — **[M]**
- `[FR-30] Email verification on registration (send verification link, confirm via endpoint)` — **[L]**
- `[FR-31] Login blocked until email verified` — **[S]**
- `[NFR-33] Idempotency-Key support on registration (first NFR-24 implementation, reusable)` — **[M]** — split out of `FR-30`; builds the reusable idempotency service `FR-12` (Wave 6) will also use. See `NFR-33`'s notes in `subscribe_master_requirements.md`.
- `[FR-40] Resend verification email, optionally to a corrected address (unverified accounts only)` — **[M]** — split out of `FR-30`; depends on `FR-30`; more pressing now that `FR-31` blocks unverified logins. Unauthenticated, so it requires the current email + password; invalidates earlier tokens, rate-limited per account. See `FR-40`'s notes in `subscribe_master_requirements.md`.
- `[NFR-34] Audit a failed verification email send at registration (EMAIL_VERIFICATION_SEND_FAILED)` — **[S]** — follow-on to `FR-30`: new `AuditAction`, a migration widening (`V11`) `audit_logs_action_check`, and the audit write in `VerificationEmailListener`'s failure path. Independent of `NFR-33` and `FR-40`. See `NFR-34`'s notes in `subscribe_master_requirements.md`.
- `[NFR-02] Global exception handling` — **[S]** — introduce as soon as the first real endpoints exist, not later

## Wave 2 — Staff authorization & platform baseline ✅ Complete (verified via CI)

**Rollup: estimated 80h · actual 44h 10m (35h 50m under, 45%)**
*(Started 08/NOV/2026 with NFR-41; closed 16/DEC/2026 when FR-30 merged in PR #197. The 80h is the sum of the eleven issues' size labels. The running total in the order line below reached only 72h, because `NFR-02` (#178) and the `Chore` (#181), both S, were added without updating it.)*

**Rationale:** depends on Wave 1 existing. Needed before Wave 9 (statistics), since admin-only statistics require role checks to exist first. Also carries the platform pieces that must exist before Wave 4.5: audit `details` (`NFR-41`) and the Actuator baseline (`NFR-36`/`NFR-38`). See `actuator_observability.md`.

**Rebalanced 2026-10-23** (see "Wave sizing"): two-factor authentication and the customer's contact preferences (`FR-36`, `FR-33`, `FR-34`) moved to Wave 5.5. `NFR-41`, `NFR-36` and `NFR-38` were added. Order within this wave: `NFR-41` → `FR-06` → `NFR-46` → `FR-35` → `NFR-02` (#178) → `NFR-02` (#179) → `Chore` (#181) → `NFR-36` → `FR-06` (#187) → `NFR-38` → `FR-30` (#180). About 72h. On 2026-11-12, `NFR-46` (S) was added and `FR-05` moved to Wave 5.7. On 2026-12-12, `NFR-02` (#179, S) was added, taking it from 60h to 64h. On 2026-12-15, `FR-06` (#187, S) was added, taking it to 68h. On 2026-12-16, `FR-30` (#180, S) was listed, taking it to 72h: it had carried the wave-2 label since it was opened on 2026-12-09 but was missing from this list and the order line.

- `[NFR-41] audit_logs.details column (what changed, old → new)` — **[S]** — no dependencies; **first in this wave**, so `FR-06`'s and `FR-35`'s audit rows record old → new values from the start, and `NFR-28` (Wave 4.5) designs audit events with `details` once. Amends `NFR-17`. See `actuator_observability.md`.
- `[FR-06] Role-based access control (staff roles/permissions)` — **[L]** *(revised from [M] — the original estimate covered "add role checks" in the abstract; the actual scope is staff login, staff JWT issuance, loading a staff user's permissions into the security context, and the Spring Security wiring to enforce them, none of which existed before it. See `staff_authorization_design.md` for the full design, including why this is a cross-cutting blocker beyond just this wave — `FR-28` (Wave 7) also depends on it.)*
- `[NFR-46] Separate OpenAPI docs for the customer and staff APIs (springdoc groups)` — **[S]** — depends on `FR-06`; right after it and before `FR-35`, so `FR-35`'s staff endpoints land in the staff group from the start. Two `GroupedOpenApi` beans, one Swagger UI page per audience, each with its own bearer scheme. Not a separate port and not the actuator port; see `NFR-46`'s notes in `subscribe_master_requirements.md`. Raised 2026-11-12 during `FR-06`.
- `[FR-35] Staff-managed subscription provider catalog (create/update/deactivate)` — **[M]** — **built right after `FR-06`** (with only `NFR-46`, the small docs split, in between), before the rest of this wave — deliberately chosen as the first real consumer of `FR-06`'s new permission infrastructure (low-stakes catalog metadata, not financial risk). **Not sourced from `task.pdf`.** See `provider_catalog_management.md` for the full design.
- `[NFR-02] Return 404 ROUTE_NOT_FOUND for non-existent endpoints; keep 400 MALFORMED_REQUEST for bad input to real ones` (#178) — **[S]** — after `FR-35` and before `NFR-36`, so `NFR-36`'s tests are written against the final behaviour: `/actuator/*` on the application port is 401 without a token and 404 with a customer token (a staff token gets 401 `invalid_token`; see `NFR-36`). Adds `ErrorCode.ROUTE_NOT_FOUND`. Added 2026-12-11.
- `[NFR-02] Return 405/415/406 for wrong method, content type or Accept instead of 500` (#179) — **[S]** — after #178 and before `NFR-36`; both change `GlobalExceptionHandler`, so they go one after the other. A wrong method, an unsupported `Content-Type` or an unsatisfiable `Accept` on a real endpoint returns 405 `METHOD_NOT_ALLOWED` (with `Allow`), 415 `UNSUPPORTED_MEDIA_TYPE` or 406 `NOT_ACCEPTABLE`, logged at WARN, instead of a 500 at ERROR. Re-enables the two `@Disabled` 415 tests `FR-35` left in `StaffProviderControllerTest`. Added 2026-12-12.
- `[Chore] Fix stale Javadoc, CI workflow and one-time script comments (comments only)` (#181) — **[S]** — no behaviour change: seven stale or wrong comments found while reviewing the codebase for the technical deck. Must land before `FR-30`'s SMTP timeouts (#180), which edits the same `VerificationEmailListener` Javadoc. Added 2026-12-13.
- `[NFR-36] Actuator baseline (management port, health + info only, separate security chain)` — **[M]** — no dependencies; after `FR-35`, so the actuator security chain is added beside `FR-06`'s staff chain in the same wave. Makes Spring Modulith's actuator endpoint available for Wave 4.5. See `actuator_observability.md`. Built on port 8081 with a third security chain that owns the whole management port (403 for everything but `health`/`info`, stateless, no resource server); `ActuatorIT` covers both ports and the no-secrets check. The acceptance wording was corrected on 2026-12-15: a staff token on the application port gets 401 `invalid_token`, not 404, because the customer chain refuses its audience. See `ARCHITECTURE.md` §6.6.
- `[FR-06] Make the staff and customer security chains stateless (no JSESSIONID on refused requests)` (#187) — **[S]** — right after `NFR-36`, which found it: the staff and customer chains created an HTTP session, and set a `JSESSIONID` cookie, on every refused request, because Spring Security saves a refused request for a login that never comes in this API. Both chains become `SessionCreationPolicy.STATELESS`, as `NFR-36`'s actuator chain already is; ITs assert no `Set-Cookie` on every refusal path. Added 2026-12-15.
- `[NFR-38] Build identity in /actuator/info` — **[S]** — depends on `NFR-36`. `info` on the management port shows `build` (version, build time) and `git` (branch, short commit id, commit time); `git.properties` is limited to those keys, so no committer emails or remote URL ship in the jar. A build without `.git` still passes `verify`: a `no-git` profile skips Spotless (its `ratchetFrom` needs git) and `ActuatorIT` skips its git checks. See `ARCHITECTURE.md` §6.6.
- `[FR-30] Set SMTP connection, read and write timeouts (JavaMail defaults are infinite)` (#180) — **[S]** — no dependencies; last in this wave. JavaMail's timeouts default to infinite and the verification email is sent on the request thread, so an SMTP server that accepted the connection and never answered hung registration and resend with no limit. `spring.mail.properties` in the base `application.yaml` sets connection, read and write timeouts of 5s; a stuck send now fails through the existing path (201, `EMAIL_VERIFICATION_SEND_FAILED` audited). Prod's own mail `properties` merge with the base map, checked by a test. Moving the send off the request thread is `NFR-52` (Wave 4.6). See `ARCHITECTURE.md` §11.

## Wave 3 — Subscription management core ✅ Complete (verified via CI)

**Rollup: estimated 32h · actual 42h 30m (10h 30m over, 33%)**
*(The 32h estimate is the report's, which uses each issue's own `Estimate:` comment where one exists; the size markers below add up to 40h because `FR-09` is **[M]** here but `size-S` (~4h) on its issue, #20.)*

**Rationale:** the core domain object everything else (payments, statistics, reports) hangs off of. Optimistic locking is introduced here specifically because this is the first mutable, multi-writer entity in the system.

- `[FR-07] Subscription CRUD (name, price, currency, start date, frequency)` — **[M]**
- `[FR-08] Automatic next-payment-date calculation` — **[S]**
- `[FR-09] Subscription status enum (ACTIVE/PAUSED/CANCELLED)` — **[M]** — includes transition validity and payment-date recalculation logic (task.pdf leaves this undesigned; see `subscription_status_transitions.md`)
- `[NFR-04] Optimistic locking on customer_subscriptions and payment_history` — **[M]**

## Wave 4 — Subscription management extensions & request tracing 🚧 In progress

**`NFR-42` is staged here, not by theme:** it has to land before Wave 4.5. Tracing lets you watch cross-module calls become events during `NFR-28`, and dropping `trace_spans` first keeps `NFR-29` from moving it into a domain schema only for it to be dropped. See `actuator_observability.md`.

- `[FR-10] Pagination & filtering (Specification API, status/currency/price range)` — **[M]**
- `[FR-11] Soft delete for subscriptions` — **[S]**
- `[FR-27] Category grouping` — **[S]**
- `[NFR-35] Idempotency-Key support on subscription create (POST /api/v1/subscribe)` — **[S]** — depends on `NFR-33` (Wave 1), whose reusable service it wires in; can be picked up as soon as that lands. Closes a gap from `FR-07` (Wave 3), where a retried create silently duplicates the subscription. See `NFR-35`'s notes in `subscribe_master_requirements.md`. **Done early:** picked up right after Wave 1 closed, before Wave 2 (decided 2026-11-05). It stays in Wave 4, and its hours count toward Wave 4's rollup.
- `[NFR-42] Request tracing via Micrometer Tracing + Tempo; drop trace_spans` — **[M]** — depends on `NFR-36` (Wave 2); re-implements `NFR-18`, whose issue closes when this merges; brings up a minimal Grafana with only the Tempo data source (`NFR-32` adds the rest later).
- `[NFR-47] No public API documentation in production` — **[S]** — turn springdoc off in `application-prod.yaml`, with a test that `/v3/api-docs` isn't served under the prod profile. Must land before any real deployment (`NFR-21`, Wave 6). Raised 2026-11-12 during `FR-06`; see `NFR-47`'s notes in `subscribe_master_requirements.md`.
- `[Chore] Issue housekeeping: tick acceptance criteria on closed issues, fix stale titles, mark NFR-18 as replaced by NFR-42` (#199) — **[S]** — no dependencies; GitHub issue text, titles and labels only, plus this line. Found by the 2026-12-16 project audit. `NFR-18` (#46) now carries `wave-4` with no size label, so it travels with `NFR-42` without being counted twice. Added 2026-12-16, taking Wave 4 from 40h to 44h.
- `[Chore] OpenAPI: version from the build, and one 409 per operation` (#195) — **[S]** — no dependencies; no API behaviour change, only the generated specs. `info.version` comes from Boot's `BuildProperties` (`NFR-38`), or `unknown` when there's no build info. Contact and license come from optional `app.branding.*` values, so a buyer sets their own; the hard-coded placeholders are gone. Pause, cancel and resume each document one 409 naming both of its causes, where the spec used to keep only one of two. See `design-docs/white_label_branding_and_multipart_email.md`. Added 2026-12-22, taking Wave 4 from 44h to 48h.
- `[Chore] OpenAPI: one 400 on subscription update, naming every cause` (#201) — **[S]** — after #195, which fixed the same defect for the 409s and found this one. `PUT /api/v1/subscribe/{id}` declares two 400s, so the customer spec keeps only one; they become one naming `VALIDATION_FAILED`, `MALFORMED_REQUEST` and `INVALID_SUBSCRIPTION_IDENTITY`. No API behaviour change.
- `[Chore] OpenAPI: spec titles from app.branding.product-name` (#202) — **[S]** — after #195, whose `BrandingProperties` parameter it reuses. The two spec titles still hard-code the product name, so a rebranded deployment would publish API docs under the old one. See `design-docs/white_label_branding_and_multipart_email.md`. Added 2026-12-23 with #201, the two taking Wave 4 from 48h to 56h.

## Wave 4.5 — Module boundary hardening (modulith)

*(Setup: the `wave-4.5` label already exists — created 2026-09-20 via `scripts/one_time/wave_4.5_nfr_add.sh`'s label-creation step, run ad hoc before the script itself was written down; the script is the accurate record of that action. All six NFR issues below (#80–85) now exist.)*

**Rationale:** deliberately not done sooner. When this was planned, three domains were expected by the end of Wave 2 (`auth`, `customer`, the RBAC/staff pieces of authorization) — enough to name one real violation (`AuthService` reaching directly into `CustomerRepository`/`Customer`), but not enough to learn the lesson a module-boundary exercise is actually for. By the end of Wave 4, Subscription Management (core + extensions) exists alongside them — a fourth domain with its own real interactions (subscriptions reference customers; authorization gates actions across both) — genuinely representative of the kind of cross-domain friction this exercise is meant to teach, not a toy example manufactured to justify doing it. This trade-off is accepted deliberately: this project's goal is depth of practice, not minimizing calendar time (see `README.md`). Three justifications, in order of weight:

1. **Enough real coupling to make the lesson genuine, not theoretical.** One cross-domain violation (Wave 1–2) teaches "add a facade." Four interacting domains (through Wave 4) teaches the actual judgment call a module boundary is for — deciding what's API versus internal when more than one plausible caller exists.
2. **Still early enough that the retrofit stays bounded.** ~4 domains' worth of coupling to unwind, not the 10+ the full roadmap eventually has.
3. **Every domain built after this wave gets the pattern for free.** Waves 5–11 (currency, payments, resilience, scheduling, reporting, observability) are built *with* enforced boundaries and domain-partitioned schema from their first migration, rather than accumulating the same debt this wave pays down for Waves 1–4.

Full reasoning, including the estimated cost of delaying further and the specific coupling violation this wave fixes, is in `ARCHITECTURE.md` §13.

**Scope note:** package-level module boundaries within the existing single Maven artifact and single Postgres instance — not a multi-module Maven build, not separate databases, not a microservice extraction. See `NFR-29`'s notes for the explicit database-scope boundary.

- `[NFR-26] Domain module boundaries (package encapsulation)` — **[M]**
- `[NFR-27] Module boundary enforcement tooling (Spring Modulith verification)` — **[M]** **(standing)**
- `[NFR-28] Event-driven cross-module communication convention` — **[M]** **(standing)**
- `[NFR-45] Audit rows for successful actions written after commit` — **[S]** — depends on `NFR-28`, whose domain events it records with `AFTER_COMMIT`; rejections (`REGISTRATION_REJECTED`, `ACCOUNT_LOCKED`) keep `REQUIRES_NEW`. Found during `NFR-35`: a concurrent duplicate with the same key, or an optimistic-lock conflict, currently leaves an audit row for a change that rolled back. See `NFR-45`'s notes in `subscribe_master_requirements.md`.
- `[NFR-29] Domain-partitioned database schema` — **[L]** **(standing)**
- `[NFR-30] Domain metadata (\`domain:*\` labels) on GitHub issues` — **[S]** — done early: closed 2026-10-20 (#84), ahead of the rest of this wave, so every issue has an owning domain from the start. Its hours still count toward Wave 4.5's rollup.
- `[NFR-31] ERD domain-partitioning update` — **[S]**

**Note for `NFR-26`'s boundary design:** decide which module owns log management (`app_logs`, `log_settings`, `logger_level_overrides`, the archive job): `auditlog` or a new module. Deciding it here means `NFR-43` onward is built in the right place. See `actuator_observability.md`.

## Wave 4.6 — Messaging service extraction

*(Inserted 2026-12-08. Needs a new `wave-4.6` label, created by `scripts/one_time/nfr-52_messaging_service_add.sh`; the issue uses the existing `domain:messaging` label.)*

**Rationale:** the first step past Wave 4.5's single deployable. The `message` module's delivery side becomes its own service in its own container, and the two sides exchange events over SQS in both directions (requests out, delivery outcomes back), with ElasticMQ standing in for SQS locally and in tests. One small, stateless module is extracted, so the cost of a split (broker, at-least-once delivery, idempotent consumers, contracts, tracing across processes) is practised without splitting everything. Placed here because:
- it comes **after Wave 4.5**: it needs enforced boundaries (`NFR-26`, `NFR-27`), the event convention and publication registry (`NFR-28`), after-commit auditing (`NFR-45`) and the `message` module's own schema (`NFR-29`);
- it comes **after Wave 4's `NFR-42`**, so a request can be traced across the hop;
- it comes **before Wave 5.5**, so `FR-33`'s OTP and `FR-37`'s `SmsSender` are built on the new path, not moved later;
- it comes **before Wave 6's `NFR-21`**, which then deploys two containers and real SQS (and gets its "image for the application" prerequisite from here).

About 24h, below the 60h target on purpose (see "Wave sizing"). See `design-docs/messaging_service_extraction.md`.

- `[NFR-52] Messaging service extraction: message delivery as a separate container, two-way events over SQS (ElasticMQ locally)` — **[L]** — depends on `NFR-26`–`NFR-29` and `NFR-45` (Wave 4.5) and `NFR-42` (Wave 4). Adds `message_requests` in core; `messaging-service/` as a sibling Maven project; queues `message-requested` and `message-delivery-result`, each with a DLQ; JSON contracts in `contracts/messaging/`; images by `spring-boot:build-image`; CI builds both and runs a round-trip smoke test. Five steps, one commit and push each (see the design doc). **Not sourced from `task.pdf`.**

## Wave 5 — Currency conversion & application log storage

**Rationale:** needed before payments can display/report meaningfully in the customer's base currency, but doesn't block subscription CRUD itself — can run in parallel with Wave 3/4 if you have the capacity. `NFR-43` and `NFR-37` were added in the 2026-10-23 rebalance. With them, errors are stored in a table and readiness probes exist before payments and deployment work arrive in Wave 6.

- `[FR-13] Base currency tracking per customer` — **[S]**
- `[FR-14] Real-time exchange rate integration (cbu.uz)` — **[M]**
- `[FR-15] Exchange rate caching` — **[S]**
- `[NFR-05] Exchange rate caching (performance angle — same implementation as FR-15, tracked separately since it's evaluated as its own criterion)` — **[S]**
- `[FR-17] Rate date transparency` — **[S]**
- `[FR-16] Resilience / fallback (Circuit Breaker) for the rate API` — **[M]**
- `[NFR-43] Application logs to console, or console + app_logs (buffered, non-blocking)` — **[M]** — no dependencies; built in the module `NFR-26` chose for log management. Amends `NFR-23`. See `actuator_observability.md`.
- `[NFR-37] Health model (liveness/readiness; Postgres + Vault, never mail)` — **[S]** — depends on `NFR-36` (Wave 2).

## Wave 5.5 — Two-factor authentication & contact preferences

*(Inserted 2026-10-23 by the wave rebalance. The `wave-5.5` label is created by `scripts/one_time/wave_rebalance_2026-10-23.sh`, which also moves these five issues here.)*

**Rationale:** these items moved here so no wave exceeds 80h (see "Wave sizing"):
- **From Wave 2:** two-factor authentication and contact preferences (`FR-36`, `FR-33`, `FR-34`).
- **From Wave 8:** SMS sending and phone verification (`FR-37`, `FR-38`), using the pull-forward option Wave 8's note previously described.

None of these are needed before Wave 4.5, which only waits on Wave 2's RBAC work. Building them after it puts them in the right modules from their first line. `FR-36` still comes before `FR-33`/`FR-34`, so all the `customers` schema changes happen in one pass. Order: `FR-36` → `FR-33` → `FR-34` → `FR-37` → `FR-38`. About 76h. See `contact_preferences_and_sms.md`.

- `[FR-36] Customer phone number and preferred contact method (email/text, default email), customer-updatable via API` — **[M]** — no dependencies. **First in this wave, before `FR-33`/`FR-34`:** `FR-34` also changes `customers` (`two_factor_enabled`), so making all the `customers` schema changes in one pass is cheaper than revisiting the table later. On its own it only lets a customer store a number and keep email selected — text becomes selectable once `FR-38` (later in this wave) verifies the number. Email verification (`FR-30`/`FR-31`) is unaffected. **Not sourced from `task.pdf`.** See `contact_preferences_and_sms.md` for the full design.
- `[FR-33] Two-factor authentication (email OTP)` — **[L]** — sends the OTP through `MessageService` (delivered by `FR-30`); see `login_2fa_sequence.md` for the full design. *(Ships email-only first, as originally designed. `FR-39` (Wave 8) later amends it to deliver the OTP on the customer's preferred channel.)*
- `[FR-34] 2FA toggle (per-customer enable/disable)` — **[S]** — depends on `FR-33`
- `[FR-37] SMS sending via Twilio (SmsSender)` — **[M]** — a `ChannelSender` implementation beside `EmailSender` in the `message` module, so `MessageService` routes to it with no caller changes; needs a Twilio account and Vault-held credentials. **Not sourced from `task.pdf`.** *(From `NFR-52`, Wave 4.6: built in `messaging-service`, where `ChannelSender` and `EmailSender` then live.)*
- `[FR-38] Phone verification (SMS code) required before text can become the preferred contact method` — **[L]** — depends on `FR-36` and `FR-37`. **Not sourced from `task.pdf`.**

## Wave 5.7 — Staff administration & token lifecycle

*(Inserted 2026-11-12. Needs a `wave-5.7` label; `FR-05` and `FR-41` move here from Waves 2 and 7.)*

**Rationale:** closes the gap found during `FR-06`. Once the bootstrap admin exists there's no way to add, deactivate or re-role staff, or reset a staff password, without hand-run SQL. Placed:
- **after Wave 4.5**, so these are built inside the module boundaries and use `NFR-45`'s after-commit audit pattern from the start;
- **before Wave 6**, the first real deployment (`NFR-21`), since a deployed system with one admin and no way to add staff isn't usable;
- **before Wave 7**, whose `FR-28` needs a `billing_admin` and whose diagnostics need `auditor` staff, neither of which can exist before `FR-45`.

To bring it into the 60–70h range, two items moved in: `FR-05` from Wave 2 (customer refresh tokens; no dependencies, and building it after Wave 4.5 puts it in the right module) and `FR-41` from Wave 7 (a staff endpoint, so it sits with the other staff work). Wave 2 drops to 60h and Wave 7 to 60h. Nothing in either wave depended on the moved items. Order: `FR-46` → `FR-45` → `FR-41`; `FR-05` can go anywhere, but before `FR-47`/`FR-48`, which revoke its refresh tokens. About 68h. See `design-docs/staff_account_administration.md`.

**Customer password change/reset (`FR-47`, `FR-48`), added 2026-11-17.** This is the token-lifecycle wave: `FR-48` is the customer counterpart of `FR-46`'s staff reset flow, and both need `FR-05`'s refresh tokens to revoke. Takes the wave from 52h to 68h. See `design-docs/password_change_and_reset.md`.

- `[FR-46] Staff password set and reset (invitation, forgot password, admin-triggered)` — **[M]** — depends on `FR-06` and `FR-30`; **first**, because `FR-45`'s invitations link to it. Uses the existing `staff_password_reset_tokens` table. Testable alone with the bootstrap admin. **Not sourced from `task.pdf`.**
- `[FR-45] Staff account administration (create by invitation, list, change role, deactivate/reactivate)` — **[L]** — depends on `FR-06`, `FR-46` and `NFR-45`; behind `manage_staff`. Includes the last-active-admin guard. **Not sourced from `task.pdf`.**
- `[FR-41] Staff system status endpoint (read-only, RBAC)` — **[S]** — depends on `NFR-36`, `NFR-38` and `FR-06` (Wave 2); uses the existing `view_system_health` permission. See `actuator_observability.md`.
- `[FR-05] Refresh token mechanism` — **[M]** — pairs with the short-lived (15min) JWT access tokens `JwtIssuer` already issues; `customer_refresh_tokens` (already scaffolded, including `ip_address`/`user_agent` for tracking usage context) is the intended home for this *(Moved from Wave 2 on 2026-11-12.)*
- `[FR-47] Customer changes their own password while logged in` — **[S]** — depends on `FR-05`. Requires the current password; revokes refresh tokens. **Not sourced from `task.pdf`.** See `password_change_and_reset.md`.
- `[FR-48] Customer forgot/reset password by email` — **[M]** — depends on `FR-05` and `FR-30`; uses `customer_password_reset_tokens` (`V1`). Completing a reset clears any lockout and verifies an unverified email. **Not sourced from `task.pdf`.** See `password_change_and_reset.md`.

## Wave 5.8 — AI assistant foundation

*(Inserted 2026-12-03. Needs a `wave-5.8` label and a new `domain:assistant` label; both are created by `scripts/one_time/fr-50_ai_assistant_add.sh`.)*

**Rationale:** a customer-facing AI chat assistant, built provider-agnostic from the start (no hosted provider, AWS Bedrock included, is committed to yet). Placed here because:
- it comes **after Wave 4.5**, so the new `assistant` module is built inside enforced module boundaries from its first line;
- it comes **after Wave 5**, whose currency conversion `FR-53`'s monthly cost estimate uses;
- it comes **before Wave 6's first cloud deployment** (`NFR-21`), so the deployed assistant already has its guardrails and kill switch;
- it needs nothing from payments.

The remaining assistant items depend on later waves: `FR-51` (conversation history) needs ShedLock for its retention job and sits in Wave 8; `FR-54` (spending-history tools) reuses Wave 9's statistics. Order: `NFR-49` → `FR-50` → `NFR-50` → `NFR-51` → `FR-52` → `FR-53`. About 76h: above the 70h target, under the 80h cap; keeping the opt-in and the first tools together lets the data-sharing rules be designed once. See `design-docs/ai_assistant.md`.

- `[NFR-49] Provider-agnostic AI model access (Spring AI abstraction, config-selected provider, stub for tests)` — **[M]** — no dependencies; **first**, so nothing is ever written against one provider's API. Default `dev`/test provider is a deterministic stub; Ollama is an optional local model; a hosted provider is chosen later by recorded criteria. **Not sourced from `task.pdf`.**
- `[FR-50] Customer AI assistant for app help (streamed chat endpoint)` — **[L]** — depends on `NFR-49`. `POST /api/v1/assistant/chat`, server-sent events, client-held history until `FR-51`; exempt from `NFR-24`. **Not sourced from `task.pdf`.**
- `[NFR-50] AI assistant guardrails (kill switch, rate limit, token budget, limits, timeout, data-minimization rules)` — **[M]** — depends on `FR-50`; adds `assistant_usage`. **Not sourced from `task.pdf`.**
- `[NFR-51] AI assistant evaluation suite and metrics` — **[M]** — depends on `FR-50`; evals run on demand (`-Passistant-evals`), never in `verify`; metrics exposed once `NFR-39` lands (Wave 10). **Not sourced from `task.pdf`.**
- `[FR-52] Customer opt-in for sharing their data with the assistant (off by default)` — **[S]** — depends on `FR-50`; adds `assistant_customer_settings`; audited. **Not sourced from `task.pdf`.**
- `[FR-53] Read-only assistant tools over the customer's subscriptions` — **[M]** — depends on `FR-50`, `FR-52` and Wave 5's conversion. Caller-scoped, minimized, read-only. **Not sourced from `task.pdf`.**

## Wave 6 — Payments core

**Rationale:** depends on Wave 3 (subscriptions must exist to attach payments to) and Wave 5 (currency conversion needed to populate `base_currency_amount`). `NFR-48` moved here from Wave 7 on 2026-11-12 to follow `NFR-21` directly. About 72h: above the 70h target but under the 80h cap. Nothing could move out to Wave 7 instead: `FR-12` and `NFR-03` are the payment flow Wave 7 builds on, and `NFR-48` needs `NFR-21`.

- `[FR-12] Payment history persistence, including after subscription cancellation` — **[L]** *(when this lands, remove the `com/acuity/subscribemaster/payment/**` exclude from `jacoco-check` in `pom.xml` (`NFR-11`) — and from the `pitest` profile's `excludedClasses` — in the same change that removes `PaymentController`'s `@Hidden`; the merged gate must still pass at 90% line / 80% branch with payment included.)*
- `[NFR-03] Transactional integrity on money-related operations` — **[M]**
- `[NFR-21] CD pipeline: automated deployment to staging/prod` — **[L]** *(blocked — do not start until a hosting platform is chosen; see `subscribe_master_requirements.md` for the full prerequisite list. Placed here because this wave completes the "Waves 0–6" milestone, the first point where deploying something actually means anything.)* *(From `NFR-52`, Wave 4.6: deploys two containers, both images already built by `spring-boot:build-image`, plus real SQS queues and DLQs; size the host for two JVMs.)*
- `[NFR-48] Staff API restricted at the network edge; real client IP in audit logs behind the proxy` — **[M]** — depends on `NFR-21`; **directly after it in this wave** (moved from Wave 7 on 2026-11-12), so the first real deployment never has the staff API open to the internet or an audit trail full of the proxy's address. Edge rules keep `/api/v1/staff/**` off the internet; `server.forward-headers-strategy`, trusting only the proxy, keeps audit `ip_address` correct. See `NFR-48`'s notes in `subscribe_master_requirements.md`.

## Wave 7 — Payment resilience & runtime diagnostics

**Rationale:** depends on Wave 6 existing — you need a working payment flow before you can retry or refund it. The staff log-level endpoint (`FR-42`) was added in the 2026-10-23 rebalance, because changing log levels at runtime is most useful while debugging payment retries. `FR-41` (staff system status) moved to Wave 5.7 on 2026-11-12, beside the other staff features. On the same date `NFR-48` moved to Wave 6, and `FR-21` (ShedLock) came here from Wave 8 because `FR-29`'s schedulers need it.

- `[FR-21] Scheduler concurrency safety (ShedLock)` — **[M]** — **first in this wave** (moved from Wave 8 on 2026-11-12): `FR-29`'s billing and retry schedulers use `@SchedulerLock` (see `payment_retry_and_dunning.md`), so ShedLock has to exist before them.
- `[FR-29] Payment retry / dunning (up to 3 attempts)` — **[L]**
- `[FR-28] Partial refund support` — **[M]** — also depends on `FR-06` (Wave 2): the refund endpoint checks `process_refunds`, the permission `billing_admin` holds per `ARCHITECTURE.md`'s role description; see `staff_authorization_design.md`
- `[FR-42] Staff log-level management (persisted, audited)` — **[M]** — depends on `FR-06` and `NFR-41` (Wave 2). Each change is audited with the staff member as actor and old/new levels in `details`.

## Wave 8 — Scheduling & notifications

**Rationale:** depends on Wave 3 (needs `next_payment_date` to check against) and benefits from Wave 6 existing (a real payment flow to warn about).

**Contact-preference set, last piece (`FR-39`).** `FR-36`–`FR-38` are built in Wave 5.5 (`FR-37`/`FR-38` moved there from this wave in the 2026-10-23 rebalance, which also moved `NFR-44`/`FR-44` to Wave 9 instead of here). `FR-21` (ShedLock) moved to Wave 7 on 2026-11-12, ahead of `FR-29`'s schedulers, so it's already in place here. Order within this wave: `FR-18` → `FR-32` → `FR-20` (abstraction, wrapping `FR-37`'s `SmsSender`) → `FR-39` (text 2FA, amending `FR-33`) → `FR-19` routing by `preferred_contact_method`; `FR-49` can go anywhere. About 64h, including the +8h from `FR-20` growing S → M and `FR-49` (M), added 2026-11-17. **`FR-51` (M), added 2026-12-03,** takes it to about 76h; it can go anywhere in the wave, since `FR-21` is already in place from Wave 7.

- `[FR-18] Daily scheduled payment-due check` — **[S]**
- `[FR-19] Payment-due warning notification (log/email/text)` — **[M]** — delivered on the customer's preferred contact method (`FR-36`); `notification_log.channel`'s CHECK must add `'sms'`
- `[FR-20] Notification strategy abstraction (Strategy pattern)` — **[M]** *(revised from [S] — now also wraps `FR-37`'s `SmsSender` as a second strategy and selects between email and text from `preferred_contact_method`, with an email fallback on Twilio failure. See `contact_preferences_and_sms.md`.)*
- `[FR-39] 2FA code delivered on the preferred contact channel (email/text, email fallback on Twilio failure)` — **[M]** — amends `FR-33`; depends on `FR-33` and `FR-38`. **Not sourced from `task.pdf`.** See `contact_preferences_and_sms.md`.
- `[FR-32] Unverified account cleanup (24h expiry) + expired refresh-token cleanup (customer_refresh_tokens.expires_at)` — **[M]** — retargeted from customer_sessions during the JWT pivot; customer_refresh_tokens is now the stateful, DB-backed table with the same unbounded-growth problem
- `[FR-49] Staff-assisted password reset for a customer (locked or not)` — **[M]** — depends on `FR-48` (Wave 5.7) and `FR-06` (Wave 2). Gated by the existing `edit_customers`; staff only send `FR-48`'s reset link to the customer's profile email. Placed here by size (Wave 5.7 would reach 80h, Wave 7 72h); added 2026-11-17. **Not sourced from `task.pdf`.** See `password_change_and_reset.md`.
- `[FR-51] Assistant conversation history (list, read, delete; automatic retention)` — **[M]** — depends on `FR-50` (Wave 5.8) and `FR-21` (Wave 7), whose ShedLock protects the daily retention job. Adds `assistant_conversations`/`assistant_messages` and the `assistant_retention` system actor. Added 2026-12-03. **Not sourced from `task.pdf`.** See `ai_assistant.md`.

## Wave 9 — Reporting, statistics & log retention

**Rationale:** deliberately last among the feature waves — every one of these reads data produced by Waves 3–8, so building this earlier just means building against fake/incomplete data. The log archive job and audit-log settings (`NFR-44`, `FR-44`) were added in the 2026-10-23 rebalance. The job needs ShedLock (`FR-21`, Wave 8 at the time, Wave 7 since 2026-11-12), and placing it here rather than in Wave 8 kept that wave under the 80h cap.

- `[FR-22] Annual cost report export (Excel/CSV)` — **[M]**
- `[FR-23] Report contents (name, monthly price, base equivalent, annual total)` — **[S]**
- `[FR-24] Most expensive subscription statistic` — **[S]**
- `[FR-25] Total monthly spend statistic` — **[S]**
- `[FR-26] Monthly cost trend (6/12 months, JSON)` — **[M]**
- `[NFR-44] Log archive and retention job (app_logs, audit_logs)` — **[L]** — depends on `NFR-41` (Wave 2), `NFR-43` (Wave 5) and `FR-21` (Wave 7); amends `NFR-17`. See `actuator_observability.md`.
- `[FR-44] Staff audit-log archive settings (bounded by config floors)` — **[S]** — depends on `FR-06`, `NFR-41` and `NFR-44`; `manage_audit_log_settings` is `admin`-only.
- `[FR-54] Read-only assistant tools over the customer's spending history` — **[M]** — depends on `FR-53` (Wave 5.8) and `FR-24`–`FR-26` (this wave), whose statistics services it reuses; same rules as `FR-53`. Added 2026-12-03, taking this wave from about 64h to 76h. **Not sourced from `task.pdf`.** See `ai_assistant.md`.

## Wave 10 — Observability & audit

**Rationale:** genuinely can run in parallel with earlier waves once Wave 1 exists (auditable actions start as soon as auth does), but listed last because it's not on the critical path to a working demo — it's important, but nothing else depends on it. `NFR-39`, `NFR-40` and `FR-43` were added in the 2026-10-23 rebalance. **`NFR-18` is no longer listed here:** `NFR-42` (Wave 4) re-implements it, and its issue closes when `NFR-42` merges.

- `[NFR-07] Auditing timestamps` — **[S]** **(standing — apply as each table is built, not as a separate pass)**
- `[NFR-17] Audit logging of actor actions` — **[M]**
- `[NFR-32] Operational dashboards and alerting (Grafana)` — **[M]** — depends on `NFR-17` and `NFR-42` existing first (dashboards need data to show); Grafana itself arrives earlier with `NFR-42`, holding only the Tempo data source, and this adds the PostgreSQL and Prometheus sources. Turns `ARCHITECTURE.md` §11's monitoring guide from a manual-SQL checklist into actual dashboards/alert rules
- `[NFR-39] Metrics contract (Prometheus registry, common tags, naming, bounded cardinality)` — **[M]** **(standing)** — depends on `NFR-36`; amends `NFR-32`'s "no separate metrics store" boundary.
- `[NFR-40] Initial business metrics` — **[M]** — depends on `NFR-39`; pairs with `NFR-32` (no orphan metrics).
- `[FR-43] Staff application-log settings (destination, minimum level, archive settings)` — **[M]** — depends on `FR-06`, `NFR-41`, `NFR-43` and `NFR-44` (Wave 9).

## Wave 11 — Quality gate (release readiness)

**Rationale:** these aren't "built" so much as *verified* — they should be continuously true throughout, and this wave is really a final compliance check before calling the project done, not a block of net-new work.

- `[NFR-06] Code style compliance (Google Java Style Guide)` — **[S]** **(standing — verify)**
- `[NFR-10] Clean Code principles` — **[S]** **(standing — verify)**
- `[NFR-11] Minimum test coverage (90% line / 80% branch on merged unit + IT coverage; originally 30%, JUnit 5 + AssertJ)` — **[L]** *(tooling set up early — JaCoCo reporting and Testcontainers dependencies were added during Wave 0 bootstrap, per the reasoning that test infrastructure is cheap to establish early and expensive to retrofit; see `SubscribeMasterApplicationIT` for the reference pattern, now verified working both locally and in CI. **Raised on 2026-11-24** (`chore/nfr-11-merged-coverage-gate`): JaCoCo writes three reports — unit (`target/site/jacoco`), IT (`target/site/jacoco-it`) and merged (`target/site/jacoco-merged`) — and `jacoco-check` gates the merged data at 90% line / 80% branch, so code rightly tested only by integration tests still counts. `com/acuity/subscribemaster/payment/**` is excluded from the gate only, not the reports, until `FR-12`. CI uploads the merged report as the `jacoco-merged-report` artifact on every run, failed ones included. Measure locally with `./mvnw clean verify`: the agent appends to existing `.exec` files, so without `clean` old runs inflate the numbers. Baseline at the switch: 93.5% line / 83.5% branch on the gated scope. A `pitest` Maven profile (PIT 1.30.2 with `pitest-junit5-plugin` 1.2.3) runs mutation testing on demand, never in `verify`: `./mvnw -Ppitest test-compile org.pitest:pitest-maven:mutationCoverage`, report in `target/pit-reports/`. It runs unit tests only (`*IT` excluded), excludes payment, config, DTOs and the main class, and has no threshold yet. Baseline on 2026-11-24 (about 15 s): 351 mutants, 70% killed, 93 with no coverage, **test strength 96%** (of mutants the tests reach, 96% are caught). **Deferred until Wave 2 is complete:** behaviour tests for the remaining gaps (`SubscriptionStatusUpdater`, the idempotency 500 handler, `EmailMasker`, the enum converters, `CustomerSubscription` branches, `NotificationLogService` — not getters); the PIT survivors that matter — `CredentialChecker` and `StaffCredentialChecker` unit tests don't assert `lockedUntil` is set on lockout, and `Tokens` tests would pass if `generate` skipped `SecureRandom.nextBytes` or `hash` returned `""`; then ratcheting the branch limit, and later a PIT `mutationThreshold`, to the honest figures those tests reach. What remains at release is the final verification pass: confirming coverage still clears the gate.)*
- `[NFR-09] API documentation completeness (Swagger)` — **[S]** **(standing — verify)**

---

## Suggested milestones

Since the goal here is to actually build out and practice each domain area properly — not race a deadline — the waves above double as natural checkpoints rather than "must-have vs. cuttable" scope:

- **Waves 0–6** form a legitimate first milestone: a working end-to-end flow (register/login → manage subscriptions → convert currency → record a payment). Reaching this is a good point to pause, verify the foundational patterns (layered architecture, RBAC, optimistic locking, the snapshot pattern) actually feel right in practice, and adjust before building further on top of them. (Wave 4.5, inserted mid-milestone, is exactly this kind of deliberate pause formalized into its own wave — see its rationale for why module-boundary hardening specifically earned that treatment rather than just a note here. Wave 5.5 also sits inside this milestone, but for a different reason: it was split out to keep wave sizes even — see "Wave sizing".)
- **Waves 7–9** (retry/refunds, scheduling/notifications, reporting/statistics and log retention) are where the more distinctive enterprise patterns live — dunning logic, distributed-lock-safe scheduling, financial reporting. These are worth their own deliberate pass rather than being treated as optional extras, since they're likely a big part of what made this worth building as a multi-domain exercise in the first place.
- **Waves 10–11** (observability, audit, and the quality-gate NFRs) are the kind of thing that's easy to bolt on convincingly at a small scale but genuinely hard to get right — that gap is itself worth experiencing deliberately rather than skipping.

If you do decide to reorder or skip something as you go, that's still worth writing down somewhere (even just a short note in this file or the relevant issue) — not because anyone's grading it, but because "why did we build it in this order" is exactly the kind of context that's easy to lose track of on a project spanning multiple sessions.

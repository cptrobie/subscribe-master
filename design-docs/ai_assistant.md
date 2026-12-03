# AI Assistant — Design

**Status:** proposed 2026-12-03. Requirements `FR-50`–`FR-54` and `NFR-49`–`NFR-51`,
scheduled in the new **Wave 5.8** plus one item each in Waves 8 and 9 (see
[Scheduling](#scheduling)). Nothing here is built yet.

**Not sourced from `task.pdf`.** Added deliberately: AI chat assistants are now
common in customer-facing apps, and this project exists to practice what a real
system would need. No earlier requirement needs AI. Everything the app already
does stays deterministic, and the assistant never replaces any of it.

---

## 1. Goal and scope

A customer-facing chat assistant, reached through the customer API, that:

1. answers **"how do I…" questions about the app itself** (renewals, reminders,
   currency conversion, pausing and cancelling, 2FA): `FR-50`;
2. once the customer opts in, answers **questions about their own
   subscriptions** ("what renews this week?", "what do I pay per month in my
   base currency?"): `FR-52`, `FR-53`;
3. later, answers **questions about their spending history** using Wave 9's
   statistics: `FR-54`;
4. keeps **conversation history** the customer can list and delete, with a
   retention limit: `FR-51`.

Underneath, three NFRs keep it safe and maintainable:
- `NFR-49`: provider-agnostic model access;
- `NFR-50`: guardrails (limits, budgets, kill switch, prompt-safety rules);
- `NFR-51`: evaluation suite and metrics.

**Out of scope** (recorded in `FUTURE_RELEASES.md`):
- any action that changes data, such as pausing, cancelling or paying;
- a staff-facing assistant, and staff reading customers' conversations;
- retrieval (RAG) over a vector store;
- AI categorization of bank-statement descriptors, and savings detection;
- a committed hosted provider. AWS Bedrock in particular is not adopted now.
- the chat UI itself. The project is API-only, so the assistant is exercised
  through Swagger, `curl` and tests.

---

## 2. Shape

```mermaid
sequenceDiagram
    participant UI as Client (future UI / curl)
    participant API as AssistantController<br/>(customer chain, JWT)
    participant SVC as AssistantService
    participant G as Guardrails (NFR-50)
    participant M as ChatClient (NFR-49)<br/>stub · Ollama · hosted
    participant T as Read-only tools<br/>(FR-53 / FR-54)
    participant D as subscribe / currency / reporting<br/>module APIs

    UI->>API: POST /api/v1/assistant/chat (SSE)
    API->>SVC: customerId from token, message, history
    SVC->>G: enabled? rate limit? token budget? input size?
    G-->>SVC: ok (or 429 / 503 / 400)
    SVC->>M: system prompt + help content + history + message<br/>+ tools (only if customer opted in)
    M-->>SVC: tool call (e.g. upcomingRenewals(days=7))
    SVC->>T: run tool bound to customerId
    T->>D: existing read-only service call
    D-->>T: minimized DTOs
    T-->>M: tool result (data, not instructions)
    M-->>SVC: streamed answer
    SVC-->>API: delta events … done(usage)
    SVC->>SVC: write assistant_usage row, metrics
    API-->>UI: text/event-stream
```

**The UI never talks to a model provider.** Only the backend does, which:
- keeps the provider key on the server;
- applies the same security chain and per-customer scoping as every other
  endpoint (`FR-04`);
- makes changing providers a server-only change.

**New module `assistant`** (Wave 4.5 conventions):
- It calls other modules only through their published APIs (`@NamedInterface`),
  never their repositories.
- Its tables reference `customer_id` without a database foreign key, following
  `NFR-29`.
- GitHub label: `domain:assistant`.

---

## 3. Provider-agnostic model access (`NFR-49`)

- **Spring AI's `ChatClient`/`ChatModel`** is the only interface the rest of
  the module uses. Provider-specific classes (Anthropic, OpenAI, Ollama, …) may
  appear only in `assistant.internal.provider` configuration, and a test fails
  the build if another package imports them.
- **The provider is chosen by configuration** (`spring.ai.model.chat` plus that
  provider's properties), never in code. Changing provider means a dependency
  plus configuration, and re-running the evals (`NFR-51`).
- **Three supported setups:**

| Setup | Used for | Needs |
|---|---|---|
| `stub` (default in `dev` and tests) | CI, unit and integration tests, offline dev | Nothing. A deterministic `StubChatModel` returns scripted replies and scripted tool calls |
| Ollama (optional `ai` compose profile) | Trying a real model locally for free | A local open-source model pulled into the Ollama container |
| A hosted provider | Staging and evals against a capable model | An API key in Vault, and a spending cap set in the provider's console |

- **No hosted provider is chosen yet.** When one is, check:
  - no training on API data;
  - its stated data retention period;
  - the region where data is processed;
  - tool-calling and streaming support in Spring AI;
  - price per token.

  Record the choice and the date in this document.
- **Secrets:** the hosted key lives in Vault at `secret/subscribe-master` under
  the provider's own Spring AI property name (`ARCHITECTURE.md` §9). Nothing is
  needed locally when using `stub` or Ollama.
- **The app never goes live:** every environment holds seeded test data only.
  Still, the hosted provider's console gets a hard monthly spending limit on day
  one, and the key is never a production or organization-wide one.
- **To verify at pickup:** the Spring AI version that supports Spring Boot 4,
  and its property names.

---

## 4. App-help assistant (`FR-50`)

**Endpoint:** `POST /api/v1/assistant/chat`, customer token only. A staff token
gets 401/403 from the customer chain, as on every customer route.

Request:
```json
{
  "message": "How do I pause a subscription?",
  "history": [ { "role": "user", "content": "…" }, { "role": "assistant", "content": "…" } ]
}
```
- In Wave 5.8, history is **held by the client** and sent with each request. It
  is capped by `app.assistant.max-history-turns` and the overall input size
  limit. `FR-51` (Wave 8) adds server-side conversations; the client then sends
  a `conversationId` instead.

Response (`text/event-stream`):
- `delta`: a piece of the answer;
- `done`: `{ "inputTokens": …, "outputTokens": … }`;
- `error`: `{ "code": "ASSISTANT_UNAVAILABLE" }`, if the model fails mid-stream.

**System prompt and help content:**
- Server-controlled, versioned in `src/main/resources/assistant/`:
  `system-prompt.md` plus `help/*.md`.
- The help content is a short, plain description of what the app does and how.
  It's written for the assistant, but kept accurate enough to double as user
  documentation.
- While it's small, it all goes into the prompt. Retrieval is a future item,
  for when it outgrows the prompt.
- Product name and wording come from `app.branding.*`, never hardcoded (see the
  white-label design).

**Rules in the system prompt:**
- answer only about this app;
- never claim to have changed anything;
- give figures only from tool results;
- refuse politely otherwise.

The structural safeguards in §6 and §7 enforce these rules. The prompt is a
second layer, not the only one.

**Idempotency:** the endpoint is **exempt from `NFR-24`**, recorded like
`login`:
- A retry has no lasting side effect beyond a second usage row and its token
  cost.
- A streamed response can't be replayed from `idempotency_keys`' stored body.

`FR-51` accepts that a retried turn may be appended to a conversation twice.

**Swagger:** documented in the customer group (`NFR-46`), with a note that the
response streams.

---

## 5. Guardrails (`NFR-50`)

| Control | Default (config) | Response when hit |
|---|---|---|
| Kill switch `app.assistant.enabled` | `true` in dev, set per environment | 503 `ASSISTANT_DISABLED` |
| Requests per customer per minute | 10 | 429 `ASSISTANT_RATE_LIMITED` |
| Tokens per customer per day (UTC) | 50,000 | 429 `ASSISTANT_TOKEN_BUDGET_EXCEEDED` |
| Max message length / history turns | 2,000 chars / 10 turns | 400 `ASSISTANT_MESSAGE_TOO_LONG` |
| Max output tokens per reply | 800 | Reply is cut off, and `done` says so |
| Max tool calls per turn | 5 | Model is told no more tools are available |
| Model call timeout + circuit breaker | 30 s; Resilience4j as in `FR-16` | 503 `ASSISTANT_UNAVAILABLE` |

**How the limits are counted:**
- Rate limit and budget are counted from `assistant_usage` rows, the same way
  `FR-40` counts its token rows, so they need no new infrastructure.
- Two simultaneous requests can both pass the check just under a limit. That's
  accepted, as in `FR-40`.

**Logging (`NFR-23`):**
- Prompt and reply text are never logged at INFO or above.
- DEBUG may log lengths and tool names, never content.

**What goes to the model:**
- No emails, names, phone numbers or internal ids.
- No Stripe or payment-method data, so PCI scope doesn't grow.
- Tools return only the fields listed in §7.

**Prompt injection:**
- Subscription names and anything else a customer typed are untrusted.
- Tool results are passed to the model as data.
- Every tool runs with the authenticated customer's id, taken from the security
  context, never from a tool argument.
- There are no write tools.

So even a fully manipulated model can only read the calling customer's own
minimized data.

---

## 6. Customer data-sharing opt-in (`FR-52`)

- `GET /api/v1/assistant/settings` and `PUT /api/v1/assistant/settings`, body
  `{ "dataSharingEnabled": true }`. **Off by default.**
- The `GET` response includes a short notice: which kind of provider receives
  the data (from configuration), what is sent (§7) and what is never sent.
- Stored in `assistant_customer_settings`, one row per customer, created on
  first change. No row means off.
- Every change is audited: `ASSISTANT_DATA_SHARING_ENABLED` or
  `ASSISTANT_DATA_SHARING_DISABLED`, customer actor, `details`
  `{"from","to"}` (`NFR-41`). This needs a migration widening
  `audit_logs_action_check`.
- **When off, the data tools aren't registered for the request at all.** The
  model doesn't know they exist, so it can't call them. App help (`FR-50`) still
  works.

---

## 7. Read-only tools

**`FR-53`, subscriptions (Wave 5.8):**

| Tool | Arguments | Returns (per item) |
|---|---|---|
| `listMySubscriptions` | `status?` | name, category, amount, currency, frequency, status, next payment date |
| `upcomingRenewals` | `days` (1–90) | name, amount, currency, next payment date |
| `monthlyCostEstimate` | — | per subscription and total, in the customer's base currency, with the rate date (`FR-17`) |

**`FR-54`, spending history (Wave 9):**

| Tool | Arguments | Returns |
|---|---|---|
| `spendingSummary` | `period` (month, quarter, year), `groupBy?` (category) | totals in base currency |
| `monthlyTrend` | `months` (6 or 12) | `FR-26`'s series |
| `mostExpensive` | — | `FR-24`'s result |

**Rules for every tool:**
- **Read-only.** A tool calls an existing service method through the owning
  module's API and never writes anything.
- **Scoped to the caller.** The customer id comes from the security context and
  is never an argument.
- **Minimized.** Results contain no ids, emails, payment methods or Stripe
  references. Lists are capped (50 rows).
- **Figures come from our code.** Conversions use Wave 5's rates. The model only
  puts the result into words.
- **Covered by evals.** Each tool gets at least one eval case (§9).

---

## 8. Conversation history and retention (`FR-51`, Wave 8)

**Endpoints:**
- `GET /api/v1/assistant/conversations`, paginated;
- `GET /api/v1/assistant/conversations/{id}`;
- `DELETE /api/v1/assistant/conversations/{id}`, audited as
  `ASSISTANT_CONVERSATION_DELETED` with no content in `details`.

**Storage:**
- Chat accepts an optional `conversationId`. Without one, a new conversation is
  created, and its id is sent in the first event.
- The server rebuilds the history from stored messages, capped as in §5.
- Another customer's conversation id gets 404, never 403, so its existence isn't
  revealed.

**Retention job:**
- A daily job under ShedLock (`FR-21`) deletes conversations older than
  `app.assistant.conversation-retention` (default 30 days), and
  `assistant_usage` rows older than `app.assistant.usage-retention` (default
  90 days).
- Audited by a new reserved system actor `assistant_retention`, following
  `log_archiver`'s pattern (`NFR-44`).

**Personal data:** stored messages can contain personal data. Any future data
export or deletion feature must include them (`FUTURE_RELEASES.md`).

---

## 9. Evaluation and metrics (`NFR-51`)

**Eval suite:**
- Cases live in `src/test/resources/assistant/evals/*.yaml`. Each case has a
  question, optional seeded data, and checks, for example:
  - which tool must be called;
  - phrases the answer must or must not contain;
  - that the assistant refuses;
  - **every number in the reply appears in a tool result**, a deterministic
    check against made-up figures.
- Runs on demand in a Maven profile (`-Passistant-evals`) against the configured
  provider, never in `verify`, the same way the `pitest` profile works. CI runs
  the harness only against `stub`, so the checks themselves stay tested.
- Writes a report to `target/assistant-evals/`. The pass rate is recorded on the
  issue whenever the prompt, help content, tools or model change.
- A pass threshold is set once the first baseline exists, as was done for
  coverage (`NFR-11`).

**Metrics** (names follow `actuator_observability.md`; exposed once `NFR-39`'s
Prometheus registry lands in Wave 10, with panels added under `NFR-32`):

| Metric | Type | Tags (fixed sets only) |
|---|---|---|
| `subscribemaster.assistant.requests` | counter | `outcome` (ok, rate_limited, budget_exceeded, disabled, too_long, timeout, error) |
| `subscribemaster.assistant.tokens` | counter | `direction` (input, output), `model` (from configuration) |
| `subscribemaster.assistant.latency` | timer | `phase` (first_token, total) |
| `subscribemaster.assistant.tool.calls` | counter | `tool` (the fixed tool list) |

**`assistant_usage` rows** keep per-request provider, model and token counts,
with no content, so cost can be estimated with SQL in the meantime. Spring AI's
own observations are kept, but they must follow `NFR-39`'s tag rules.

---

## 10. Schema (new tables, `assistant` module)

| Table | Requirement | Columns |
|---|---|---|
| `assistant_customer_settings` | `FR-52` | `customer_id` uuid PK (no DB FK, `NFR-29`), `data_sharing_enabled` boolean default false, `data_sharing_changed_at` timestamptz null, `created_at`, `updated_at` |
| `assistant_usage` | `NFR-50` | `id` uuid PK, `customer_id` uuid, `conversation_id` uuid null (no FK, so usage survives a deleted conversation), `provider`, `model`, `input_tokens`, `output_tokens`, `tool_calls` int, `outcome` text, `created_at`; index `(customer_id, created_at)` |
| `assistant_conversations` | `FR-51` | `id` uuid PK, `customer_id` uuid, `title` text null, `created_at`, `updated_at`, `last_message_at` |
| `assistant_messages` | `FR-51` | `id` uuid PK, `conversation_id` uuid FK → `assistant_conversations` ON DELETE CASCADE, `role` (`user`, `assistant`, `tool`), `content` text, `tool_name` text null, `created_at` |

**Audit changes:**
- `audit_logs_action_check` gains `assistant_data_sharing_enabled`,
  `assistant_data_sharing_disabled` (`FR-52`) and
  `assistant_conversation_deleted` (`FR-51`).
- The `actor_type` CHECK gains `assistant_retention` (`FR-51`).

---

## 11. Open questions (settle at pickup)

1. Which hosted provider, if any, for staging and evals (criteria in §3).
2. The Spring AI version and property names for Spring Boot 4.
3. Whether replies should cite which tool a figure came from (helps trust; adds
   tokens).
4. The eval pass threshold, once a baseline exists.

---

## Scheduling

- **Wave 5.8, AI assistant foundation (new, about 76h):**
  1. `NFR-49` (M)
  2. `FR-50` (L)
  3. `NFR-50` (M)
  4. `NFR-51` (M)
  5. `FR-52` (S)
  6. `FR-53` (M)

  Why here:
  - It comes after Wave 4.5 (module boundaries), Wave 5 (currency, used by
    `monthlyCostEstimate`) and Wave 5.7. It needs nothing from payments.
  - It comes before Wave 6's first cloud deployment (`NFR-21`), so the deployed
    assistant already has its guardrails.
  - 76h is above the 70h target but under the 80h cap. Keeping the opt-in and
    the first tools together lets the data-sharing rules be designed once.
- **Wave 8:** `FR-51` (M). It needs ShedLock (`FR-21`, Wave 7) for its retention
  job. Wave 8 goes from 64h to 76h.
- **Wave 9:** `FR-54` (M). It reuses `FR-24`–`FR-26`. Wave 9 goes from 64h to
  76h.

Total: about 100h.

#!/usr/bin/env bash
set -euo pipefail

# =====================================================================
# Opens the eight AI assistant issues: FR-50 through FR-54 and NFR-49
# through NFR-51. See design-docs/ai_assistant.md for the design and
# subscribe_master_requirements.md for each requirement.
#
# Also creates two labels:
#   wave-5.8          the new "AI assistant foundation" wave
#   domain:assistant  the new assistant module (NFR-30's twelfth domain)
#
# Wave placement (decided 2026-12-03, IMPLEMENTATION_BACKLOG.md):
#   Wave 5.8: NFR-49, FR-50, NFR-50, NFR-51, FR-52, FR-53
#   Wave 8:   FR-51 (its retention job needs ShedLock, FR-21)
#   Wave 9:   FR-54 (reuses FR-24-FR-26's statistics)
#
# STATUS: ⚠️ ALREADY RUN — 2026-12-03. Re-running WILL create duplicate
# issues. Created:
#   #167 NFR-49   #168 FR-50   #169 NFR-50   #170 NFR-51
#   #171 FR-52    #172 FR-53   #173 FR-51    #174 FR-54
#
# Usage (from inside the cloned repo, gh authenticated):
#   bash scripts/one_time/fr-50_ai_assistant_add.sh
#   ./scripts/issue_hygiene/check_domain_labels.sh
# =====================================================================

gh label create "wave-5.8" --color "c5def5" \
  --description "Wave 5.8 in IMPLEMENTATION_BACKLOG.md" --force
gh label create "domain:assistant" --color "10739e" \
  --description "AI chat assistant for customers (the assistant module)" --force

gh issue create --title "[NFR-49] Provider-agnostic AI model access (Spring AI abstraction, config-selected provider, stub for tests)" \
  --label "wave-5.8" --label "size-M" --label "domain:assistant" \
  --body 'See `subscribe_master_requirements.md` (search for `NFR-49`) and `design-docs/ai_assistant.md` §3.

No dependencies; **first in Wave 5.8**. Spring AI `ChatClient`/`ChatModel` is the only model interface; the provider is chosen by configuration. Deterministic `StubChatModel` by default in `dev` and tests, optional Ollama (`ai` compose profile), hosted provider later against the recorded criteria. **No hosted provider is committed to, AWS Bedrock included.** A test fails the build if provider-specific classes appear outside `assistant.internal.provider`. Verify the Spring AI version for Spring Boot 4 at pickup.'

gh issue create --title "[FR-50] Customer AI assistant for app help (streamed chat endpoint)" \
  --label "wave-5.8" --label "size-L" --label "domain:assistant" \
  --body 'See `subscribe_master_requirements.md` (search for `FR-50`) and `design-docs/ai_assistant.md` §4.

Depends on `NFR-49`. `POST /api/v1/assistant/chat`, customer token only, server-sent events (`delta`, `done`, `error`). System prompt and help content in `src/main/resources/assistant/`. Client-held history until `FR-51`. **Exempt from `NFR-24`** (recorded in the requirement). Customer Swagger group (`NFR-46`).'

gh issue create --title "[NFR-50] AI assistant guardrails (kill switch, rate limit, token budget, limits, timeout, data-minimization rules)" \
  --label "wave-5.8" --label "size-M" --label "domain:assistant" \
  --body 'See `subscribe_master_requirements.md` (search for `NFR-50`) and `design-docs/ai_assistant.md` §5.

Depends on `FR-50`. Adds `assistant_usage` (no content), which the rate limit and daily token budget count. Kill switch `app.assistant.enabled`; Resilience4j timeout and circuit breaker (`FR-16`'\''s pattern); prompt and reply text never logged at INFO or above (`NFR-23`); nothing identifying sent to the model.'

gh issue create --title "[NFR-51] AI assistant evaluation suite and metrics" \
  --label "wave-5.8" --label "size-M" --label "domain:assistant" \
  --body 'See `subscribe_master_requirements.md` (search for `NFR-51`) and `design-docs/ai_assistant.md` §9.

Depends on `FR-50`. Eval cases in `src/test/resources/assistant/evals/`, run on demand with `-Passistant-evals` (never in `verify`; CI runs the harness against the stub). Includes the check that every number in a reply appears in a tool result. Metrics follow `NFR-39`'\''s rules and are exposed once it lands (Wave 10).'

gh issue create --title "[FR-52] Customer opt-in for sharing their data with the assistant (off by default)" \
  --label "wave-5.8" --label "size-S" --label "domain:assistant" \
  --body 'See `subscribe_master_requirements.md` (search for `FR-52`) and `design-docs/ai_assistant.md` §6.

Depends on `FR-50`. Adds `assistant_customer_settings`; `GET`/`PUT /api/v1/assistant/settings`. Audited (`ASSISTANT_DATA_SHARING_ENABLED`/`DISABLED`), which needs a migration widening `audit_logs_action_check`. While off, data tools are not registered for the request.'

gh issue create --title "[FR-53] Read-only assistant tools over the customer's subscriptions" \
  --label "wave-5.8" --label "size-M" --label "domain:assistant" \
  --body 'See `subscribe_master_requirements.md` (search for `FR-53`) and `design-docs/ai_assistant.md` §7.

Depends on `FR-50`, `FR-52`, `FR-08` and `FR-13`–`FR-17`. Tools `listMySubscriptions`, `upcomingRenewals`, `monthlyCostEstimate`. Use the "New AI assistant tool" checklist in `IMPLEMENTATION_BACKLOG.md`.'

gh issue create --title "[FR-51] Assistant conversation history (list, read, delete; automatic retention)" \
  --label "wave-8" --label "size-M" --label "domain:assistant" \
  --body 'See `subscribe_master_requirements.md` (search for `FR-51`) and `design-docs/ai_assistant.md` §8.

Depends on `FR-50` (Wave 5.8) and `FR-21` (Wave 7). Adds `assistant_conversations`/`assistant_messages`, a ShedLock retention job (30 days for conversations, 90 for usage rows) audited by a new `assistant_retention` system actor, and `ASSISTANT_CONVERSATION_DELETED`.'

gh issue create --title "[FR-54] Read-only assistant tools over the customer's spending history" \
  --label "wave-9" --label "size-M" --label "domain:assistant" \
  --body 'See `subscribe_master_requirements.md` (search for `FR-54`) and `design-docs/ai_assistant.md` §7.

Depends on `FR-53` (Wave 5.8) and `FR-24`–`FR-26` (Wave 9). Tools `spendingSummary`, `monthlyTrend`, `mostExpensive`. Use the "New AI assistant tool" checklist in `IMPLEMENTATION_BACKLOG.md`.'

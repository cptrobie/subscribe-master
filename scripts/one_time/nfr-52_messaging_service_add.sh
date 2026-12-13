#!/usr/bin/env bash
set -euo pipefail

# =====================================================================
# Opens the NFR-52 issue: messaging service extraction (the message
# module's delivery side as a separate container, two-way events with
# core over SQS, ElasticMQ locally). See
# design-docs/messaging_service_extraction.md for the design and
# subscribe_master_requirements.md for the requirement.
#
# Also creates one label:
#   wave-4.6          the new "Messaging service extraction" wave
#
# The issue uses the existing domain:messaging label (NFR-30's
# taxonomy, scripts/one_time/tag_issues_by_domain.sh).
#
# Wave placement (decided 2026-12-08, IMPLEMENTATION_BACKLOG.md):
#   Wave 4.6: NFR-52 (after Wave 4.5, before Wave 5.5)
#
# STATUS: ⚠️ ALREADY RUN — 2026-12-08. Re-running WILL create a duplicate
# issue. Created:
#   #177 NFR-52 (and the wave-4.6 label)
#
# Usage (from inside the cloned repo, gh authenticated):
#   bash scripts/one_time/nfr-52_messaging_service_add.sh
#   ./scripts/issue_hygiene/check_domain_labels.sh
# =====================================================================

gh label create "wave-4.6" --color "c5def5" \
  --description "Wave 4.6 in IMPLEMENTATION_BACKLOG.md" --force

gh issue create --title "[NFR-52] Messaging service extraction: message delivery as a separate container, two-way events over SQS (ElasticMQ locally)" \
  --label "wave-4.6" --label "size-L" --label "domain:messaging" \
  --body 'See `subscribe_master_requirements.md` (search for `NFR-52`) and `design-docs/messaging_service_extraction.md`.

Depends on `NFR-26`–`NFR-29` and `NFR-45` (Wave 4.5) and `NFR-42` (Wave 4). The `message` module'\''s delivery side (dispatcher, `ChannelSender`, `EmailSender`, SMTP config and credentials) moves to `messaging-service/`, a sibling Maven project with its own container. Core keeps `MessageService`, which now records a `message_requests` row and publishes an `@Externalized` event (the Modulith publication registry is the outbox). Queues `message-requested` and `message-delivery-result`, each with a DLQ; ElasticMQ in Compose and Testcontainers, SQS from `NFR-21`. Core'\''s result listener is idempotent (`pending`-only update) and `auth` audits `EMAIL_VERIFICATION_SENT`/`SEND_FAILED` from an in-process event. JSON contracts in `contracts/messaging/` tested from both sides; images by `spring-boot:build-image`; CI builds both and runs a round-trip smoke test. Use the "New event crossing deployables" checklist in `IMPLEMENTATION_BACKLOG.md`.

Five steps, one commit and push each (design doc, "Suggested steps"). Settle the open questions in §16 at pickup. **Not sourced from `task.pdf`.**'

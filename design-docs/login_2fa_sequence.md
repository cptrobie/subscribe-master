# Login / 2FA sequence

Captures the design worked through for `FR-33`/`FR-34` (see `subscribe_master_requirements.md` for the formal requirements and `IMPLEMENTATION_BACKLOG.md` for wave placement — this diagram remains the detailed design reference). Covers: password check, the 2FA challenge, the retry-with-new-code behavior on a wrong guess, and the lockout after the 3rd failed attempt.

```mermaid
sequenceDiagram
    participant C as Customer
    participant A as AuthController
    participant E as MessageService (email)

    C->>A: POST /login (email, password)

    alt 2FA disabled
        A-->>C: JWT issued
    else 2FA enabled
        A->>E: send 2FA code
        E-->>C: email with code
        A-->>C: challenge reference (no JWT yet)

        C->>A: POST /verify-2fa (code)
        alt code correct
            A-->>C: JWT issued
        else code incorrect, attempt 1 or 2 of 3
            Note over A: old code invalidated,<br/>attempt count +1
            A->>E: send new code
            E-->>C: new code email
        else code incorrect, 3rd attempt
            Note over A: locked 15 min,<br/>logged to audit_logs
            A-->>C: generic failure
        end
    end

    Note over C,A: later attempt during lockout window
    C->>A: POST /login (any credentials)
    A-->>C: generic failure, lockout checked before password
```

## Key decisions this diagram encodes

- **Password is checked first, always.** 2FA is a genuine second factor, not a first gate — confirmed after an earlier draft of this flow had the order reversed.
- **The first code send is a side effect of a successful `/login`, not its own endpoint.** There's no standalone "send code" call.
- **A wrong code immediately invalidates itself and triggers an automatic resend** — not a customer-initiated resend action. Only the 3rd wrong attempt breaks this cycle.
- **Lockout duration: 15 minutes.** Chosen as a middle ground — long enough to meaningfully slow a scripted attack, short enough that a customer who fat-fingered their code isn't locked out for an unreasonable stretch.
- **The failure message is identical whether the password was actually correct or not, whenever the account is locked.** This is deliberate: telling a locked-out attacker "your password was right, but..." would leak that their password guess was valid, even while blocking further attempts.
- **The lockout check happens before password validation** on any subsequent `/login` attempt during the lockout window — so a locked-out account behaves identically regardless of what password is submitted.

## Schema — not yet built

Neither of these exist yet; both land when `FR-33`/`FR-34` are actually implemented,
likely folded directly into `V1` given this project's still-pre-deployment consolidation
precedent (see `V1`'s own migration comment for why).

- **`customers.two_factor_enabled BOOLEAN NOT NULL DEFAULT TRUE`** — `FR-34`'s toggle target.
- **`customer_two_factor_codes`** — the OTP challenge record itself: code hash, expiry,
  attempt count. Exact columns to be finalized when `FR-33` is actually built.

## Amendment: delivery channel (`FR-39`)

The diagram above shows email only. Under `FR-36`–`FR-39` the code is sent on the customer's **preferred contact channel** (email or text), a wrong-code resend uses the same channel, and a Twilio failure falls back to email (audit-logged) instead of locking the customer out. `customer_two_factor_codes` also records the channel used. The password-first order, attempt limit and lockout rules are unchanged. `FR-33` ships email-only first (Wave 5.5); `FR-39` (Wave 8) makes this change. Full design: `contact_preferences_and_sms.md`.

## Amendment: delivery through `messaging-service` (`NFR-52`)

From Wave 4.6 on, `MessageService.send` queues the code's message and returns at once; `messaging-service` delivers it and reports the outcome back over SQS (`design-docs/messaging_service_extraction.md`). The `/login` response therefore never waits for, or fails on, the email or text itself: a delivery failure arrives later as a `failed` outcome, and the customer's recovery is the wrong-code/resend path above. `FR-33` adds a `purpose` value to `message_requests`. Delivery is at-least-once, so a rare duplicate message carries the same code. That's harmless, since only the stored hash is checked. The code's expiry should allow for queueing delay (seconds normally, longer while messaging-service is down).

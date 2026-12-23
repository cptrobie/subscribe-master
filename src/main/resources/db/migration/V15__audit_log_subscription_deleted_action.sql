-- =====================================================================
-- V15 — Audit action for subscription soft delete (FR-11)
-- Widens audit_logs_action_check (V10, last widened in V14) with
-- subscription_deleted, recorded when a customer deletes one of their
-- subscriptions. AuditAction.SUBSCRIPTION_DELETED maps to it; without
-- this migration, inserting that action fails the CHECK at runtime.
--
-- Nothing changes on customer_subscriptions: deleted_at and its partial
-- index (idx_customer_subscriptions_active) have existed since V2, and
-- version since V4. A delete sets deleted_at and keeps the row, so
-- payment_history never loses its parent (ARCHITECTURE.md section 3.1).
--
-- The CHECK is replaced as a whole, so the list below must repeat every
-- value V14 allowed. A new migration rather than an edit to V14, which
-- is already applied wherever main has run; changing it would fail
-- Flyway's checksum validation on startup.
-- =====================================================================

ALTER TABLE audit_logs
    DROP CONSTRAINT audit_logs_action_check;

ALTER TABLE audit_logs
    ADD CONSTRAINT audit_logs_action_check
        CHECK (action IN ('registered', 'account_locked', 'registration_rejected',
    'subscription_created', 'subscription_cancelled', 'subscription_paused',
    'subscription_resumed', 'subscription_updated', 'subscription_deleted',
    'email_verification_sent', 'email_verification_send_failed', 'email_verified',
    'email_changed', 'staff_logged_in', 'staff_user_created', 'provider_created',
    'provider_updated', 'provider_deactivated'));

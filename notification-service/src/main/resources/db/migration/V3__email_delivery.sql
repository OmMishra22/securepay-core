-- Email is a delivery step on top of the inbox row. A row is created PENDING in the same transaction as the event
-- (only when email is enabled), and a separate dispatcher sends it, so a mail outage never blocks event processing.
-- Existing rows stay NONE: they were created before email existed and must not be mailed retroactively.
ALTER TABLE notifications
  ADD COLUMN email_status          VARCHAR(10)  NOT NULL DEFAULT 'NONE',   -- NONE, PENDING, SENT, FAILED, SKIPPED
  ADD COLUMN email_attempts        INT          NOT NULL DEFAULT 0,
  ADD COLUMN email_next_attempt_at DATETIME(6)  NULL,
  ADD COLUMN email_sent_at         DATETIME(6)  NULL,
  ADD COLUMN email_last_error      VARCHAR(200) NULL,
  ADD KEY idx_notifications_email_due (email_status, email_next_attempt_at);

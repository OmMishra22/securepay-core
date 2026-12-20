-- Proof of ownership of the email address. Notification emails are only ever sent to a verified address, so signing
-- up with someone else's address cannot make that person receive another customer's account mail.
ALTER TABLE auth_users ADD COLUMN email_verified_at DATETIME(6) NULL;

CREATE TABLE email_verification_tokens (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    token_hash  CHAR(64)     NOT NULL,          -- SHA-256 of the token; the token itself is never stored
    created_at  DATETIME(6)  NOT NULL,
    expires_at  DATETIME(6)  NOT NULL,
    used_at     DATETIME(6)  NULL,
    CONSTRAINT uk_email_verification_token UNIQUE (token_hash),
    CONSTRAINT fk_email_verification_user FOREIGN KEY (user_id) REFERENCES auth_users (id),
    KEY idx_email_verification_user (user_id, created_at)
);

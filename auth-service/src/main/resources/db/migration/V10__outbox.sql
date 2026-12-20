-- Transactional outbox for security events (password changed or reset, account deactivated or reactivated).
-- Written in the same transaction as the change; a scheduled relay publishes to Kafka (account.events).
CREATE TABLE outbox_events (
    id            BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    event_id      VARCHAR(64)  NOT NULL,
    aggregate_id  BIGINT       NOT NULL,
    event_type    VARCHAR(40)  NOT NULL,
    payload       TEXT         NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    published_at  DATETIME(6)  NULL,
    attempts      INT          NOT NULL DEFAULT 0,
    last_error    VARCHAR(255) NULL,
    CONSTRAINT uk_outbox_event_id UNIQUE (event_id),
    KEY idx_outbox_unpublished (published_at, id)
);

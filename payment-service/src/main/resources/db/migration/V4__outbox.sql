-- Transactional outbox: an event row is inserted in the SAME local transaction as the saga transition that
-- caused it, and a publisher relays it to Kafka afterwards (at-least-once; consumers deduplicate by event_id).
CREATE TABLE outbox_events (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    event_id       CHAR(36)     NOT NULL,
    aggregate_id   BIGINT       NOT NULL,
    event_type     VARCHAR(40)  NOT NULL,
    payload        TEXT         NOT NULL,
    created_at     DATETIME(6)  NOT NULL,
    published_at   DATETIME(6)  NULL,
    attempts       INT          NOT NULL DEFAULT 0,
    last_error     VARCHAR(300) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_outbox_event_id UNIQUE (event_id),
    KEY idx_outbox_unpublished (published_at, id)
) ENGINE = InnoDB;

-- One row per "something is waiting for approval" event. Recipients are looked up when the mail is sent, so no
-- addresses are stored here.
CREATE TABLE staff_alerts (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    event_id         VARCHAR(80)  NOT NULL,
    kind             VARCHAR(40)  NOT NULL,
    request_id       BIGINT       NOT NULL,
    amount           VARCHAR(40)  NULL,
    exclude_user_id  BIGINT       NULL,
    status           VARCHAR(12)  NOT NULL DEFAULT 'PENDING',
    attempts         INT          NOT NULL DEFAULT 0,
    next_attempt_at  DATETIME(6)  NOT NULL,
    sent_at          DATETIME(6)  NULL,
    last_error       VARCHAR(255) NULL,
    created_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_staff_alerts_event (event_id),
    KEY idx_staff_alerts_due (status, next_attempt_at)
) ENGINE=InnoDB;

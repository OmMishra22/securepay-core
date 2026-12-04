-- Payment saga state. Flyway owns the schema (ADR-010); Hibernate runs with ddl-auto=none.
CREATE TABLE transactions (
    id                  BIGINT        NOT NULL AUTO_INCREMENT,
    from_user_id        BIGINT        NOT NULL,
    to_user_id          BIGINT        NOT NULL,
    amount              DECIMAL(19,4) NOT NULL,
    state               VARCHAR(30)   NOT NULL,
    correlation_id      VARCHAR(100)  NOT NULL,
    request_fingerprint VARCHAR(64)   NULL,
    failure_reason      VARCHAR(255)  NULL,
    attempt_count       INT           NOT NULL DEFAULT 0,
    next_attempt_at     DATETIME(6)   NULL,
    lease_until         DATETIME(6)   NULL,
    last_error          VARCHAR(500)  NULL,
    created_at          DATETIME(6)   NOT NULL,
    updated_at          DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_txn_correlation UNIQUE (correlation_id),
    CONSTRAINT ck_txn_amount_positive CHECK (amount > 0),
    KEY idx_txn_from_user (from_user_id),
    KEY idx_txn_to_user (to_user_id),
    KEY idx_txn_state_next (state, next_attempt_at)
) ENGINE = InnoDB;

-- Append-only history of every transition (never updated or deleted by the application).
CREATE TABLE saga_events (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    transaction_id BIGINT       NOT NULL,
    from_state     VARCHAR(30)  NULL,
    to_state       VARCHAR(30)  NOT NULL,
    step           VARCHAR(40)  NOT NULL,
    detail         VARCHAR(500) NULL,
    created_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_saga_event_txn FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    KEY idx_saga_event_txn (transaction_id, id)
) ENGINE = InnoDB;

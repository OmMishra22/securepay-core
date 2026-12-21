-- Baseline of the schema Hibernate used to create (ddl-auto=update). Existing databases are baselined at version 1
-- (spring.flyway.baseline-on-migrate), so this file only executes on a new, empty database.

CREATE TABLE users_seq (next_val BIGINT) ENGINE=InnoDB;
INSERT INTO users_seq VALUES (1);

CREATE TABLE users (
    id         BIGINT NOT NULL,
    name       VARCHAR(255) NOT NULL,
    email      VARCHAR(255) NOT NULL,
    phone      VARCHAR(255) NOT NULL,
    created_at BIGINT,
    updated_at BIGINT,
    PRIMARY KEY (id),
    UNIQUE KEY idx_email_unique (email)
) ENGINE=InnoDB;

CREATE TABLE funding_requests (
    id            BIGINT NOT NULL AUTO_INCREMENT,
    customer_id   BIGINT NOT NULL,
    amount        DECIMAL(19,2) NOT NULL,
    reason        VARCHAR(200) NOT NULL,
    status        VARCHAR(20) NOT NULL,
    maker_id      VARCHAR(40) NOT NULL,
    maker_name    VARCHAR(60) NOT NULL,
    checker_id    VARCHAR(255),
    checker_name  VARCHAR(255),
    decision_note VARCHAR(200),
    created_at    DATETIME(6) NOT NULL,
    decided_at    DATETIME(6),
    posted_at     DATETIME(6),
    expires_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_funding_status (status, id)
) ENGINE=InnoDB;

CREATE TABLE outbox_events (
    id           BIGINT NOT NULL AUTO_INCREMENT,
    event_id     VARCHAR(64) NOT NULL,
    aggregate_id BIGINT NOT NULL,
    event_type   VARCHAR(40) NOT NULL,
    payload      TEXT NOT NULL,
    created_at   DATETIME(6) NOT NULL,
    published_at DATETIME(6),
    attempts     INT NOT NULL,
    last_error   VARCHAR(255),
    PRIMARY KEY (id),
    UNIQUE KEY uk_outbox_event_id (event_id)
) ENGINE=InnoDB;

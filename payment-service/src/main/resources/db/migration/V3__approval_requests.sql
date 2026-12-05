-- Maker-checker approvals. A decision is a single conditional UPDATE (status PENDING and checker <> maker),
-- so concurrent or repeated decisions cannot both win. At most one PENDING request per payment is enforced
-- by a unique key over a generated column that is NULL once the request is decided.
CREATE TABLE approval_requests (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    request_type   VARCHAR(40)  NOT NULL,
    transaction_id BIGINT       NOT NULL,
    reason         VARCHAR(200) NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    maker_id       VARCHAR(40)  NOT NULL,
    maker_name     VARCHAR(60)  NOT NULL,
    checker_id     VARCHAR(40)  NULL,
    checker_name   VARCHAR(60)  NULL,
    decision_note  VARCHAR(200) NULL,
    created_at     DATETIME(6)  NOT NULL,
    decided_at     DATETIME(6)  NULL,
    expires_at     DATETIME(6)  NOT NULL,
    pending_key    BIGINT GENERATED ALWAYS AS (CASE WHEN status = 'PENDING' THEN transaction_id ELSE NULL END) STORED,
    PRIMARY KEY (id),
    CONSTRAINT fk_approval_txn FOREIGN KEY (transaction_id) REFERENCES transactions (id),
    CONSTRAINT uk_approval_pending UNIQUE (request_type, pending_key),
    KEY idx_approval_status (status, id)
) ENGINE = InnoDB;

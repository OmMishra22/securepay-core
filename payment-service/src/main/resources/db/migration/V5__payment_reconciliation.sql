-- Payment-vs-ledger reconciliation evidence. Append-only by construction: the application only ever inserts.
CREATE TABLE payment_recon_runs (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    started_at       DATETIME(6)  NOT NULL,
    finished_at      DATETIME(6)  NOT NULL,
    triggered_by     VARCHAR(100) NOT NULL,
    status           VARCHAR(20)  NOT NULL,
    window_hours     INT          NOT NULL,
    payments_checked INT          NOT NULL,
    unverified_count INT          NOT NULL,
    finding_count    INT          NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_payment_recon_status CHECK (status IN ('OK', 'DISCREPANCIES', 'INCOMPLETE')),
    INDEX idx_payment_recon_started (started_at)
) ENGINE=InnoDB;

CREATE TABLE payment_recon_findings (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    run_id         BIGINT        NOT NULL,
    check_code     VARCHAR(40)   NOT NULL,
    transaction_id BIGINT        NOT NULL,
    expected       DECIMAL(19,4) NULL,
    actual         DECIMAL(19,4) NULL,
    detail         VARCHAR(255)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_payment_finding_run FOREIGN KEY (run_id) REFERENCES payment_recon_runs (id),
    INDEX idx_payment_finding_run (run_id)
) ENGINE=InnoDB;

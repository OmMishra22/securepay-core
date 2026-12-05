-- Results of ledger integrity reconciliation runs. Append-only: a run's evidence cannot be edited afterwards.
CREATE TABLE reconciliation_runs (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    started_at      DATETIME(6)   NOT NULL,
    finished_at     DATETIME(6)   NOT NULL,
    triggered_by    VARCHAR(100)  NOT NULL,
    status          VARCHAR(20)   NOT NULL,
    journals_checked BIGINT       NOT NULL,
    accounts_checked BIGINT       NOT NULL,
    total_debits    DECIMAL(19,4) NOT NULL,
    total_credits   DECIMAL(19,4) NOT NULL,
    finding_count   INT           NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_recon_status CHECK (status IN ('OK', 'DISCREPANCIES')),
    INDEX idx_recon_started (started_at)
) ENGINE=InnoDB;

CREATE TABLE reconciliation_findings (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    run_id      BIGINT        NOT NULL,
    check_code  VARCHAR(40)   NOT NULL,
    subject_ref VARCHAR(100)  NOT NULL,
    expected    DECIMAL(19,4) NULL,
    actual      DECIMAL(19,4) NULL,
    detail      VARCHAR(255)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_finding_run FOREIGN KEY (run_id) REFERENCES reconciliation_runs (id),
    INDEX idx_finding_run (run_id)
) ENGINE=InnoDB;

CREATE TRIGGER trg_recon_runs_no_update BEFORE UPDATE ON reconciliation_runs
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'reconciliation runs are immutable';
CREATE TRIGGER trg_recon_runs_no_delete BEFORE DELETE ON reconciliation_runs
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'reconciliation runs are immutable';
CREATE TRIGGER trg_recon_findings_no_update BEFORE UPDATE ON reconciliation_findings
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'reconciliation findings are immutable';
CREATE TRIGGER trg_recon_findings_no_delete BEFORE DELETE ON reconciliation_findings
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'reconciliation findings are immutable';

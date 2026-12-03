-- Double-entry ledger. Balance of an account = SUM(CREDIT) - SUM(DEBIT).
-- DECIMAL(19,4) everywhere: money is never floating point.

CREATE TABLE ledger_accounts (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    owner_ref     VARCHAR(64)   NOT NULL,
    currency      CHAR(3)       NOT NULL,
    account_type  VARCHAR(20)   NOT NULL,
    allow_negative BOOLEAN      NOT NULL DEFAULT FALSE,
    active        BOOLEAN       NOT NULL DEFAULT TRUE,
    balance       DECIMAL(19,4) NOT NULL DEFAULT 0,
    version       BIGINT        NOT NULL DEFAULT 0,
    created_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_account_owner_currency UNIQUE (owner_ref, currency),
    CONSTRAINT ck_account_balance CHECK (allow_negative OR balance >= 0)
) ENGINE=InnoDB;

CREATE TABLE journals (
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    reference           VARCHAR(100) NOT NULL,
    request_fingerprint CHAR(64)     NOT NULL,
    journal_type        VARCHAR(20)  NOT NULL,
    currency            CHAR(3)      NOT NULL,
    description         VARCHAR(255) NULL,
    reverses_journal_id BIGINT       NULL,
    created_at          DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_journal_reference UNIQUE (reference),
    CONSTRAINT uk_journal_reverses UNIQUE (reverses_journal_id),
    CONSTRAINT fk_journal_reverses FOREIGN KEY (reverses_journal_id) REFERENCES journals (id)
) ENGINE=InnoDB;

CREATE TABLE journal_entries (
    id         BIGINT        NOT NULL AUTO_INCREMENT,
    journal_id BIGINT        NOT NULL,
    account_id BIGINT        NOT NULL,
    direction  VARCHAR(6)    NOT NULL,
    amount     DECIMAL(19,4) NOT NULL,
    created_at DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT ck_entry_amount CHECK (amount > 0),
    CONSTRAINT ck_entry_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT fk_entry_journal FOREIGN KEY (journal_id) REFERENCES journals (id),
    CONSTRAINT fk_entry_account FOREIGN KEY (account_id) REFERENCES ledger_accounts (id),
    INDEX idx_entry_account (account_id, id),
    INDEX idx_entry_journal (journal_id)
) ENGINE=InnoDB;

-- Immutability enforced by the database itself: journals and entries are append-only.
CREATE TRIGGER trg_journals_no_update BEFORE UPDATE ON journals
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'journals are immutable';
CREATE TRIGGER trg_journals_no_delete BEFORE DELETE ON journals
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'journals are immutable';
CREATE TRIGGER trg_entries_no_update BEFORE UPDATE ON journal_entries
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'journal entries are immutable';
CREATE TRIGGER trg_entries_no_delete BEFORE DELETE ON journal_entries
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'journal entries are immutable';

-- System accounts used by the legacy adapter and deposits. Currency is the platform default (INR).
INSERT INTO ledger_accounts (owner_ref, currency, account_type, allow_negative)
VALUES ('SYSTEM:EXTERNAL', 'INR', 'SYSTEM', TRUE),
       ('SYSTEM:CLEARING', 'INR', 'SYSTEM', TRUE);

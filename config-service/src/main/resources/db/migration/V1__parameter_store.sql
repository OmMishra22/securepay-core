-- Central parameter store (SYS_PROPERTIES-style). Keys are a fixed catalogue seeded here; values change only
-- through approved change requests (maker-checker) and every change is recorded in an append-only history.
CREATE TABLE sys_properties (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    module      VARCHAR(40)   NOT NULL,
    prop_key    VARCHAR(80)   NOT NULL,
    prop_value  VARCHAR(500)  NOT NULL,
    value_type  VARCHAR(10)   NOT NULL,
    min_value   DECIMAL(19,4) NULL,
    max_value   DECIMAL(19,4) NULL,
    description VARCHAR(200)  NULL,
    version     BIGINT        NOT NULL DEFAULT 1,
    updated_by  VARCHAR(60)   NOT NULL,
    updated_at  DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_property UNIQUE (module, prop_key)
) ENGINE = InnoDB;

CREATE TABLE sys_property_history (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    module      VARCHAR(40)  NOT NULL,
    prop_key    VARCHAR(80)  NOT NULL,
    old_value   VARCHAR(500) NULL,
    new_value   VARCHAR(500) NOT NULL,
    version     BIGINT       NOT NULL,
    requested_by VARCHAR(60) NOT NULL,
    approved_by VARCHAR(60)  NOT NULL,
    reason      VARCHAR(200) NULL,
    created_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_history_property (module, prop_key, id)
) ENGINE = InnoDB;

CREATE TRIGGER trg_prop_history_no_update BEFORE UPDATE ON sys_property_history
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'property history is append-only';
CREATE TRIGGER trg_prop_history_no_delete BEFORE DELETE ON sys_property_history
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'property history is append-only';

CREATE TABLE config_change_requests (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    module        VARCHAR(40)  NOT NULL,
    prop_key      VARCHAR(80)  NOT NULL,
    new_value     VARCHAR(500) NOT NULL,
    base_version  BIGINT       NOT NULL,
    reason        VARCHAR(200) NOT NULL,
    status        VARCHAR(20)  NOT NULL,
    maker_id      VARCHAR(40)  NOT NULL,
    maker_name    VARCHAR(60)  NOT NULL,
    checker_id    VARCHAR(40)  NULL,
    checker_name  VARCHAR(60)  NULL,
    decision_note VARCHAR(200) NULL,
    created_at    DATETIME(6)  NOT NULL,
    decided_at    DATETIME(6)  NULL,
    expires_at    DATETIME(6)  NOT NULL,
    pending_key   VARCHAR(130) GENERATED ALWAYS AS (CASE WHEN status = 'PENDING' THEN CONCAT(module, ':', prop_key) ELSE NULL END) STORED,
    PRIMARY KEY (id),
    CONSTRAINT uk_change_pending UNIQUE (pending_key),
    KEY idx_change_status (status, id)
) ENGINE = InnoDB;

INSERT INTO sys_properties (module, prop_key, prop_value, value_type, min_value, max_value, description, updated_by, updated_at) VALUES
 ('payment', 'payment.enabled',    'true',      'BOOLEAN', NULL,   NULL,       'Kill switch: false stops NEW payments (in-flight ones still complete)', 'system', CURRENT_TIMESTAMP(6)),
 ('payment', 'payment.min-amount', '0.01',      'DECIMAL', 0.0001, 999999.9999, 'Smallest accepted payment amount', 'system', CURRENT_TIMESTAMP(6)),
 ('payment', 'payment.max-amount', '100000.00', 'DECIMAL', 0.0001, 999999.9999, 'Largest accepted single payment amount', 'system', CURRENT_TIMESTAMP(6));

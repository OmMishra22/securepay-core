CREATE TABLE roles (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    name        VARCHAR(40)  NOT NULL,
    description VARCHAR(200) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_role_name UNIQUE (name)
) ENGINE = InnoDB;

CREATE TABLE role_permissions (
    role_id    BIGINT      NOT NULL,
    permission VARCHAR(60) NOT NULL,
    PRIMARY KEY (role_id, permission),
    CONSTRAINT fk_rp_role FOREIGN KEY (role_id) REFERENCES roles (id)
) ENGINE = InnoDB;

CREATE TABLE auth_users (
    id                   BIGINT       NOT NULL AUTO_INCREMENT,
    username             VARCHAR(60)  NOT NULL,
    email                VARCHAR(160) NOT NULL,
    password_hash        VARCHAR(100) NOT NULL,
    status               VARCHAR(20)  NOT NULL,
    failed_attempts      INT          NOT NULL DEFAULT 0,
    locked_until         DATETIME(6)  NULL,
    must_change_password BOOLEAN      NOT NULL DEFAULT FALSE,
    customer_id          BIGINT       NULL,
    created_at           DATETIME(6)  NOT NULL,
    updated_at           DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_auth_username UNIQUE (username),
    CONSTRAINT uk_auth_email UNIQUE (email)
) ENGINE = InnoDB;

CREATE TABLE auth_user_roles (
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, role_id),
    CONSTRAINT fk_ur_user FOREIGN KEY (user_id) REFERENCES auth_users (id),
    CONSTRAINT fk_ur_role FOREIGN KEY (role_id) REFERENCES roles (id)
) ENGINE = InnoDB;

-- Only a SHA-256 hash of the opaque refresh token is stored. family_id links a rotation chain so that
-- reuse of an already-rotated token revokes the whole chain (theft detection).
CREATE TABLE refresh_tokens (
    id          BIGINT      NOT NULL AUTO_INCREMENT,
    user_id     BIGINT      NOT NULL,
    token_hash  CHAR(64)    NOT NULL,
    family_id   CHAR(36)    NOT NULL,
    expires_at  DATETIME(6) NOT NULL,
    revoked_at  DATETIME(6) NULL,
    created_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_refresh_hash UNIQUE (token_hash),
    CONSTRAINT fk_rt_user FOREIGN KEY (user_id) REFERENCES auth_users (id),
    KEY idx_rt_family (family_id),
    KEY idx_rt_user (user_id)
) ENGINE = InnoDB;

CREATE TABLE audit_log (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    actor      VARCHAR(60)  NULL,
    action     VARCHAR(60)  NOT NULL,
    target     VARCHAR(120) NULL,
    outcome    VARCHAR(20)  NOT NULL,
    detail     VARCHAR(500) NULL,
    ip         VARCHAR(64)  NULL,
    created_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_audit_created (created_at),
    KEY idx_audit_actor (actor)
) ENGINE = InnoDB;

CREATE TRIGGER trg_audit_no_update BEFORE UPDATE ON audit_log
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is append-only';
CREATE TRIGGER trg_audit_no_delete BEFORE DELETE ON audit_log
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is append-only';

INSERT INTO roles (name, description) VALUES
  ('CUSTOMER', 'Retail banking customer'),
  ('ADMIN', 'Platform administrator: users, roles, audit'),
  ('OPERATOR', 'Operations: payment investigation, reversal, manual review'),
  ('AUDITOR', 'Read-only audit and payment visibility');

INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission FROM roles r JOIN (
  SELECT 'CUSTOMER' AS role, 'ACCOUNT_READ_OWN' AS permission UNION ALL
  SELECT 'CUSTOMER', 'PAYMENT_CREATE_OWN' UNION ALL
  SELECT 'CUSTOMER', 'PAYMENT_READ_OWN' UNION ALL
  SELECT 'CUSTOMER', 'DEPOSIT_OWN' UNION ALL
  SELECT 'ADMIN', 'USER_READ' UNION ALL
  SELECT 'ADMIN', 'USER_WRITE' UNION ALL
  SELECT 'ADMIN', 'ROLE_ASSIGN' UNION ALL
  SELECT 'ADMIN', 'AUDIT_READ' UNION ALL
  SELECT 'ADMIN', 'PAYMENT_READ_ANY' UNION ALL
  SELECT 'OPERATOR', 'PAYMENT_READ_ANY' UNION ALL
  SELECT 'OPERATOR', 'PAYMENT_REVERSE' UNION ALL
  SELECT 'OPERATOR', 'SAGA_MANUAL_RETRY' UNION ALL
  SELECT 'OPERATOR', 'LEDGER_READ_ANY' UNION ALL
  SELECT 'AUDITOR', 'AUDIT_READ' UNION ALL
  SELECT 'AUDITOR', 'PAYMENT_READ_ANY' UNION ALL
  SELECT 'AUDITOR', 'LEDGER_READ_ANY'
) p ON p.role = r.name;

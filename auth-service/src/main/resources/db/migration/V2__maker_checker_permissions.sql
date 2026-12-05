-- Maker-checker for payment reversals: operators REQUEST, a different finance approver APPROVES.
-- The old direct PAYMENT_REVERSE permission is removed so no single person can reverse a payment alone.
DELETE FROM role_permissions WHERE permission = 'PAYMENT_REVERSE';

INSERT INTO role_permissions (role_id, permission)
SELECT id, 'PAYMENT_REVERSE_REQUEST' FROM roles WHERE name = 'OPERATOR';

INSERT INTO roles (name, description)
VALUES ('FINANCE_APPROVER', 'Checker: approves or rejects sensitive financial operations requested by others');

INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission FROM roles r JOIN (
  SELECT 'PAYMENT_REVERSE_APPROVE' AS permission UNION ALL
  SELECT 'PAYMENT_READ_ANY' UNION ALL
  SELECT 'LEDGER_READ_ANY'
) p WHERE r.name = 'FINANCE_APPROVER';

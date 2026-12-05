-- Reconciliation: operators run and read; auditors and finance approvers read only.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission FROM roles r JOIN (
  SELECT 'OPERATOR' AS role, 'RECONCILIATION_RUN' AS permission UNION ALL
  SELECT 'OPERATOR', 'RECONCILIATION_READ' UNION ALL
  SELECT 'AUDITOR', 'RECONCILIATION_READ' UNION ALL
  SELECT 'FINANCE_APPROVER', 'RECONCILIATION_READ'
) p ON p.role = r.name;

-- Parameter management is maker-checker too: ADMIN requests changes, FINANCE_APPROVER approves.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission FROM roles r JOIN (
  SELECT 'ADMIN' AS role, 'CONFIG_READ' AS permission UNION ALL
  SELECT 'ADMIN', 'CONFIG_REQUEST' UNION ALL
  SELECT 'OPERATOR', 'CONFIG_READ' UNION ALL
  SELECT 'AUDITOR', 'CONFIG_READ' UNION ALL
  SELECT 'FINANCE_APPROVER', 'CONFIG_READ' UNION ALL
  SELECT 'FINANCE_APPROVER', 'CONFIG_APPROVE'
) p ON p.role = r.name;

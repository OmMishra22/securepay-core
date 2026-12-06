-- Funding by approval: operators propose credits, finance approvers (a different person) decide them.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, p.permission FROM roles r JOIN (
  SELECT 'OPERATOR' AS role, 'FUNDING_REQUEST' AS permission UNION ALL
  SELECT 'FINANCE_APPROVER', 'FUNDING_REQUEST' UNION ALL
  SELECT 'FINANCE_APPROVER', 'FUNDING_APPROVE'
) p ON p.role = r.name;

-- Customers may ask for money to be added to their own account. It is only a request: staff holding FUNDING_APPROVE
-- (a different person) must approve it before anything is credited.
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, 'FUNDING_REQUEST_OWN' FROM roles r WHERE r.name = 'CUSTOMER';

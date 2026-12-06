-- Customers must not be able to credit their own accounts. Funding becomes a reviewed (maker-checker) staff operation.
DELETE FROM role_permissions WHERE permission = 'DEPOSIT_OWN';

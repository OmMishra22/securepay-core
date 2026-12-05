-- Customers read their own notifications (created by the Kafka consumer in notification-service).
INSERT INTO role_permissions (role_id, permission)
SELECT r.id, 'NOTIFICATION_READ_OWN' FROM roles r WHERE r.name = 'CUSTOMER';

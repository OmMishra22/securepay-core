-- Legacy shape (created earlier by Hibernate ddl-auto=update); IF NOT EXISTS keeps existing volumes working.
CREATE TABLE IF NOT EXISTS notifications (
  id         BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  user_id    BIGINT,
  message    VARCHAR(255),
  created_at DATETIME(6),
  KEY idx_notifications_user (user_id)
) ENGINE=InnoDB;

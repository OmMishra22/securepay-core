-- Legacy tables got ids from a Hibernate sequence table; from now on the database assigns them.
ALTER TABLE notifications MODIFY id BIGINT NOT NULL AUTO_INCREMENT;
ALTER TABLE notifications
  ADD COLUMN event_id       VARCHAR(64) NULL,
  ADD COLUMN type           VARCHAR(40) NULL,
  ADD COLUMN transaction_id BIGINT NULL,
  ADD UNIQUE KEY uk_notifications_event_user (event_id, user_id);

-- One row per integration event ever handled. Inserted in the same transaction as the notifications it produced,
-- so "processed" and "notifications exist" are always true together; redelivery is detected by the primary key.
CREATE TABLE processed_events (
  event_id     VARCHAR(64) NOT NULL PRIMARY KEY,
  event_type   VARCHAR(40) NOT NULL,
  processed_at DATETIME(6) NOT NULL
) ENGINE=InnoDB;

-- Read state per notification. NULL = unread. Existing rows start unread.
ALTER TABLE notifications
  ADD COLUMN read_at DATETIME(6) NULL,
  ADD KEY idx_notifications_user_unread (user_id, read_at);

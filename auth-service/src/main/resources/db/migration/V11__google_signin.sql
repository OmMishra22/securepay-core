-- Google sign-in: the Google account's stable subject id. The email address is never used to find a Google account.
ALTER TABLE auth_users ADD COLUMN google_sub VARCHAR(40) NULL;
ALTER TABLE auth_users ADD CONSTRAINT uk_auth_users_google_sub UNIQUE (google_sub);

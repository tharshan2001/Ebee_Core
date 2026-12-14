-- The phone a signed-in customer wants order messages on. Signing out removes it with the session.
ALTER TABLE customer_sessions ADD COLUMN fcm_token VARCHAR(512);

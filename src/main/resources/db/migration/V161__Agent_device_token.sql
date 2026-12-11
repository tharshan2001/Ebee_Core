-- The agent's phone, so alerts about their orders and commissions can be pushed to it.
ALTER TABLE agents ADD COLUMN fcm_token VARCHAR(512);

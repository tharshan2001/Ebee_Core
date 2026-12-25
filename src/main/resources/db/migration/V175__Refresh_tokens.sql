-- One renewable session per device, instead of one per account. A session is every row with the same session_id:
-- the current token, and the one before it until it expires a minute after being replaced.
CREATE TABLE refresh_tokens (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id UUID        NOT NULL,
    user_id    UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL,
    expires_at TIMESTAMP   NOT NULL,
    created_at TIMESTAMP   NOT NULL DEFAULT now(),
    CONSTRAINT uq_refresh_tokens_hash UNIQUE (token_hash)
);
CREATE INDEX idx_refresh_tokens_user ON refresh_tokens (user_id, session_id);
CREATE INDEX idx_refresh_tokens_expires ON refresh_tokens (expires_at);

-- Everyone signed in stays signed in. The token itself still ends after 7 days; the extra day covers a database
-- whose clock is in another time zone.
INSERT INTO refresh_tokens (session_id, user_id, token_hash, expires_at)
SELECT gen_random_uuid(), id, refresh_token_hash, now() + INTERVAL '8 days'
FROM users
WHERE refresh_token_hash IS NOT NULL;

-- users.refresh_token_hash is no longer read. It stays for now so the previous version can still be started.

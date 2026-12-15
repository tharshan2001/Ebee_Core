-- Remembers which browsers and phones a person has signed in from, so only a new one triggers a sign-in alert.
CREATE TABLE login_devices (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    fingerprint VARCHAR(64) NOT NULL,
    label       VARCHAR(120) NOT NULL,
    first_seen  TIMESTAMP   NOT NULL DEFAULT now(),
    CONSTRAINT uq_login_devices UNIQUE (user_id, fingerprint)
);
CREATE INDEX idx_login_devices_user ON login_devices (user_id);

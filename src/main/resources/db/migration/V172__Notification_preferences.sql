-- What each person has chosen to receive. A missing row means the default for that message type.
CREATE TABLE notification_preferences (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_type VARCHAR(10) NOT NULL,
    owner_id   UUID        NOT NULL,
    category   VARCHAR(40) NOT NULL,
    email      BOOLEAN     NOT NULL,
    sms        BOOLEAN     NOT NULL,
    updated_at TIMESTAMP   NOT NULL DEFAULT now(),
    CONSTRAINT uq_notification_preferences UNIQUE (owner_type, owner_id, category)
);

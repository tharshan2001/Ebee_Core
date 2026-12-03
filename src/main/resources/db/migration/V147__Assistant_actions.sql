-- One table for anything Mr. Buzz prepares and a person approves, replacing the purchase-only one.
CREATE TABLE assistant_actions (
    id           UUID PRIMARY KEY,
    requested_by UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    action_type  VARCHAR(40) NOT NULL,
    payload      TEXT        NOT NULL,
    status       VARCHAR(20) NOT NULL,
    result_label VARCHAR(200),
    result_route VARCHAR(200),
    expires_at   TIMESTAMP   NOT NULL,
    created_at   TIMESTAMP   NOT NULL,
    decided_at   TIMESTAMP
);

CREATE INDEX idx_assistant_actions_requester ON assistant_actions (requested_by, created_at);

DROP TABLE assistant_purchase_actions;

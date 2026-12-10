-- Questions someone marked "Not what I meant" in Mr. Buzz, so real misses can be used to improve what it finds.
-- Deliberately no user: only the words asked and what was shown.
CREATE TABLE assistant_missed_questions (
    id          UUID PRIMARY KEY,
    question    VARCHAR(1000) NOT NULL,
    shown_kind  VARCHAR(20) NOT NULL,
    shown_title VARCHAR(200),
    created_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_assistant_missed_created ON assistant_missed_questions(created_at);

-- Rows written by the catch-all repository hook ("Updated Order <uuid>") are flagged so the
-- Activity page can hide them; explicit, readable entries stay visible.
ALTER TABLE audit_logs ADD COLUMN generic BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE audit_logs SET generic = TRUE
WHERE summary ~ '^(Created|Updated|Deleted) [A-Za-z]+ [0-9a-f-]{36}$';

CREATE INDEX idx_audit_generic_created ON audit_logs(generic, created_at DESC);

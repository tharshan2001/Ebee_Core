-- A large file is imported in the background, so a job can be RUNNING while it works.
ALTER TABLE import_jobs DROP CONSTRAINT IF EXISTS import_jobs_status_check;
ALTER TABLE import_jobs ADD CONSTRAINT import_jobs_status_check
    CHECK (status IN ('RUNNING', 'VALID', 'INVALID', 'APPLIED', 'FAILED'));

DROP TRIGGER receipt_job_ready ON receipt_jobs;
DROP FUNCTION notify_ready_receipt_job();

-- One dispatch per attempt. The trigger participates in the upload or retry transaction.
CREATE TABLE receipt_outbox (
    job_id BIGINT NOT NULL REFERENCES receipt_jobs(id) ON DELETE CASCADE,
    attempt INTEGER NOT NULL,
    image_key TEXT NOT NULL,
    available_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (job_id, attempt)
);
CREATE INDEX receipt_outbox_ready_idx ON receipt_outbox (available_at, job_id);

CREATE FUNCTION enqueue_receipt_event() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO receipt_outbox (job_id, attempt, image_key, available_at)
    SELECT NEW.id, NEW.attempts + 1, image_key, NEW.available_at
    FROM receipts WHERE id = NEW.receipt_id;
    RETURN NEW;
END;
$$;

CREATE TRIGGER receipt_job_outbox
AFTER INSERT OR UPDATE OF status ON receipt_jobs
FOR EACH ROW WHEN (NEW.status = 'QUEUED')
EXECUTE FUNCTION enqueue_receipt_event();

INSERT INTO receipt_outbox (job_id, attempt, image_key, available_at)
SELECT j.id, j.attempts + 1, r.image_key, j.available_at
FROM receipt_jobs j JOIN receipts r ON r.id = j.receipt_id
WHERE j.status = 'QUEUED';

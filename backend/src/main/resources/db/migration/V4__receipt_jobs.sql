CREATE TABLE receipt_jobs (
    id BIGSERIAL PRIMARY KEY,
    receipt_id BIGINT NOT NULL REFERENCES receipts(id) ON DELETE CASCADE,
    status TEXT NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
    attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    available_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    lease_token UUID,
    lease_expires_at TIMESTAMPTZ,
    attempt_deadline TIMESTAMPTZ,
    error_message VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX receipt_jobs_one_active_idx ON receipt_jobs (receipt_id)
    WHERE status IN ('QUEUED', 'RUNNING');
CREATE INDEX receipt_jobs_receipt_idx ON receipt_jobs (receipt_id);
CREATE INDEX receipt_jobs_available_idx ON receipt_jobs (available_at, id) WHERE status = 'QUEUED';
CREATE INDEX receipt_jobs_expired_idx ON receipt_jobs (lease_expires_at, id) WHERE status = 'RUNNING';
CREATE INDEX receipts_pending_upload_idx ON receipts (created_at, id) WHERE status = 'UPLOADED';

UPDATE receipts SET status = 'PROCESSING'
WHERE status = 'UPLOADED' AND image_key <> '';

INSERT INTO receipt_jobs (receipt_id)
SELECT id FROM receipts WHERE status = 'PROCESSING' AND image_key <> '';

-- Reconciliation will clean up incomplete uploads and mark them FAILED after the upload grace period.
UPDATE receipts SET status = 'UPLOADED'
WHERE status = 'PROCESSING' AND image_key = '';

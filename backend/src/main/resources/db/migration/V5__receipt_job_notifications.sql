CREATE FUNCTION notify_ready_receipt_job() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_notify('receipt_jobs_ready', '');
    RETURN NEW;
END;
$$;

CREATE TRIGGER receipt_job_ready
AFTER INSERT OR UPDATE OF status, available_at ON receipt_jobs
FOR EACH ROW
WHEN (NEW.status = 'QUEUED' AND NEW.available_at <= statement_timestamp())
EXECUTE FUNCTION notify_ready_receipt_job();

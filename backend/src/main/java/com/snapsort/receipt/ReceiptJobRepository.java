package com.snapsort.receipt;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ReceiptJobRepository {

    record Claim(long jobId, UUID leaseToken, int attemptTimeoutSeconds, int heartbeatSeconds) {
    }

    record Job(long id, String status, int attempts, UUID leaseToken, boolean leaseValid) {
    }

    record JobReceipt(long id, long userId, ReceiptStatus status) {
    }

    record QueueSummary(long depth, long oldestQueuedSeconds) {
    }

    private final JdbcClient jdbc;

    ReceiptJobRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void enqueue(long receiptId) {
        jdbc.sql("INSERT INTO receipt_jobs (receipt_id) VALUES (:id)").param("id", receiptId).update();
    }

    Optional<Claim> start(long id, int attempt, UUID token, int leaseSeconds, int timeoutSeconds, int heartbeatSeconds) {
        return jdbc.sql("""
                UPDATE receipt_jobs j
                SET status = 'RUNNING', attempts = j.attempts + 1, lease_token = :token,
                    attempt_deadline = now() + make_interval(secs => :timeout),
                    lease_expires_at = now() + make_interval(secs => LEAST(:lease, :timeout)), updated_at = now()
                FROM receipts r
                WHERE j.id = :id AND j.attempts = :attempt - 1 AND j.status = 'QUEUED'
                    AND j.available_at <= now() AND r.id = j.receipt_id AND r.status = 'PROCESSING'
                RETURNING j.id AS job_id, j.lease_token,
                    CAST(:timeout AS integer) AS attempt_timeout_seconds,
                    CAST(:heartbeat AS integer) AS heartbeat_seconds
                """)
                .param("token", token).param("lease", leaseSeconds).param("timeout", timeoutSeconds)
                .param("id", id).param("attempt", attempt).param("heartbeat", heartbeatSeconds).query(Claim.class).optional();
    }

    boolean renew(long id, UUID token, int leaseSeconds) {
        return jdbc.sql("""
                UPDATE receipt_jobs
                SET lease_expires_at = LEAST(attempt_deadline, clock_timestamp() + make_interval(secs => :lease)),
                    updated_at = clock_timestamp()
                WHERE id = :id AND lease_token = :token AND status = 'RUNNING'
                    AND lease_expires_at > clock_timestamp()
                """).param("id", id).param("token", token).param("lease", leaseSeconds).update() == 1;
    }

    // Lock the parent first, matching receipt deletion and its job cascade.
    Optional<JobReceipt> lockReceipt(long jobId) {
        return jdbc.sql("""
                SELECT id, user_id, status FROM receipts
                WHERE id = (SELECT receipt_id FROM receipt_jobs WHERE id = :id) FOR UPDATE
                """).param("id", jobId).query(JobReceipt.class).optional();
    }

    Optional<Job> lockJob(long id) {
        return jdbc.sql("""
                SELECT id, status, attempts, lease_token,
                    COALESCE(lease_expires_at > clock_timestamp(), false) AS lease_valid
                FROM receipt_jobs WHERE id = :id FOR UPDATE
                """).param("id", id).query(Job.class).optional();
    }

    List<Long> expiredIds() {
        return jdbc.sql("""
                SELECT id FROM receipt_jobs WHERE status = 'RUNNING' AND lease_expires_at <= now()
                ORDER BY lease_expires_at, id LIMIT 32
                """).query(Long.class).list();
    }

    void requeue(long id, int delaySeconds, String error) {
        jdbc.sql("""
                UPDATE receipt_jobs SET status = 'QUEUED', lease_token = NULL, lease_expires_at = NULL,
                    attempt_deadline = NULL, available_at = now() + make_interval(secs => :delay),
                    error_message = :error, updated_at = now()
                WHERE id = :id
                """).param("id", id).param("delay", delaySeconds).param("error", error).update();
    }

    void finish(long id, String status, String error) {
        jdbc.sql("""
                UPDATE receipt_jobs SET status = :status, lease_expires_at = NULL, attempt_deadline = NULL,
                    error_message = :error, updated_at = now() WHERE id = :id
                """).param("status", status).param("error", error).param("id", id).update();
    }

    QueueSummary summary() {
        return jdbc.sql("""
                SELECT COUNT(*) AS depth,
                    COALESCE(EXTRACT(EPOCH FROM now() - MIN(created_at)), 0)::bigint AS oldest_queued_seconds
                FROM receipt_jobs WHERE status = 'QUEUED'
                """).query(QueueSummary.class).single();
    }
}

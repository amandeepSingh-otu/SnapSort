# Receipt processing with Kafka and a transactional outbox

## Upload and dispatch

1. React uploads the photo to Java. Java saves it in the shared images volume. A database transaction marks the receipt as processing and inserts a job. The V6 trigger inserts a matching outbox row in the same transaction. The upload returns HTTP 202 with the receipt ID.
2. ReceiptOutboxPublisher checks for due rows every second. Each publish transaction locks one row with `FOR UPDATE SKIP LOCKED`, sends its event to Kafka, waits for broker acknowledgement, and deletes the row. A failed send rolls back the delete. A crash after acknowledgement can cause redelivery.
3. Python subscribes to `receipt.uploaded` in the `snapsort-receipt-workers` group. Each JSON event carries `jobId`, `attempt`, and `imageKey`. The Kafka key combines the job ID and attempt. The compacted topic preserves pending events across extended downtime. Compose uses one partition and a single broker with a persistent data volume.
4. On delivery, Python calls `POST /internal/receipt-jobs/{jobId}/start?attempt=N`. A conditional database update grants a lease only for that queued attempt. Duplicate, superseded, and deleted jobs return HTTP 204 and the worker skips them. Python resolves the relative image key beneath its read-only mount and runs the receipt model and embedder.
5. Python heartbeats while it processes the receipt. Java validates the lease, saves the result and categorized items, and marks the job complete in one transaction. React's existing status polling shows the result. Python commits the Kafka offset after Java acknowledges the callback or indicates the attempt is obsolete.

## Retries and recovery

- A transient failure or expired lease requeues the job with backoff. The same trigger writes a fresh outbox event with the next attempt number and its eligibility time. Permanent errors and exhausted retries mark the receipt failed. A manual retry uses the saved photo.
- A worker that loses its lease cannot overwrite a newer result. Repeating a successful completion with the winning token returns success. If the worker dies after starting an attempt, Java's lease recovery schedules the next attempt even if Kafka has already redelivered the old record.
- The upload file and database have separate lifetimes. Java reconciles abandoned uploads. Deleting a receipt cascades to its jobs and pending outbox rows. An already-published event cannot recreate it.
- V6 backfills existing queued attempts and removes the V5 notification trigger. Existing running attempts recover through their leases. Stop the old backend and worker before upgrading, then use the Compose command in the README.

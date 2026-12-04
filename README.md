# SnapSort

SnapSort turns a photo of a receipt into an organized expense record. A **receipt-tuned INT8 Qwen3.5-0.8B**
model runs in LiteRT-LM to read the receipt, and
**Qwen3-Embedding-0.6B** sorts every item into categories that each user defines with a name and a few examples.
Nothing is trained per user: a correction is saved as a new example, so the next similar item is matched right away.

React uploads photos to Spring Boot. Java saves each photo to the shared images volume and records
the job and its outbox event in PostgreSQL. A Java publisher sends the event to Kafka, where the Python
worker consumes it and reads the saved photo. Java receives the result and categorizes the items.

## Run it

```
docker compose up --build
```
Open http://localhost:3000. The first start downloads both models (a few GB) into a Docker volume, so the
worker may take a few minutes to become available. Uploads can queue while it starts.

When upgrading an existing installation, stop the old services first so Flyway can queue interrupted
receipts without racing the old processor. Saved photos and PostgreSQL data stay in their volumes.

```sh
docker compose stop backend model-service
docker compose up -d --build --wait
```

Settings (put them in a `.env` file next to `docker-compose.yml`, or set them in your shell):

| Variable | Default | What it does |
|---|---|---|
| `EMBED_MODEL` | `Qwen/Qwen3-Embedding-0.6B` | Model that turns item names into vectors. Must make 1024-number vectors (the DB columns are `vector(1024)`). |
| `MODEL_SERVICE_READ_TIMEOUT` | `900s` | How long Java waits for category embeddings. |
| `SNAPSORT_RECEIPT_WORKER_SECRET` | `snapsort-local-worker` | Shared internal worker credential. Set it for deployments beyond local development. |
| `SNAPSORT_RECEIPT_LEASE_SECONDS` / `SNAPSORT_RECEIPT_HEARTBEAT_SECONDS` | `120` / `30` | Lease duration and renewal interval. |
| `SNAPSORT_RECEIPT_ATTEMPT_TIMEOUT_SECONDS` | `900` | Maximum duration of one receipt attempt. |
| `SNAPSORT_RECEIPT_MAX_ATTEMPTS` / `SNAPSORT_RECEIPT_BACKOFF_SECONDS` | `3` / `30` | Maximum attempts and initial delay between attempts. |
| `SNAPSORT_RECEIPT_RECOVERY_INTERVAL_MS` | `10000` | How often Java checks for expired leases. |
| `SNAPSORT_SIMILARITY_THRESHOLD` | `0.7` | Items matched below this similarity are flagged for review. 0.7 was measured for Qwen3-Embedding-0.6B (it scores even unrelated items around 0.55, so 0.5 flagged nothing). Lower it if too much is flagged, raise it if wrong categories slip through. |
| `FRONTEND_PORT` | `3000` | |

## How it works

1. **Upload.** Java validates the JPEG, PNG or WebP bytes, saves the photo in the `images` volume, and
   queues the receipt in PostgreSQL. The page polls while the receipt is `PROCESSING`.
2. **Read.** The outbox publisher sends the job ID, attempt number, and relative image key to
   `receipt.uploaded`. Python consumes one event at a time, starts that attempt, opens the saved photo,
   and runs the [fine-tuned receipt reader](model-service/receipt-runner.md). It normalizes the extracted fields
   and checks whether the items add up to the total.
3. **Categorize.** Python embeds the line items and returns the result to Java. Java uses pgvector to find the user's most similar example
   (cosine similarity) and the item gets that example's category. Below the threshold it is flagged for review.
   With no examples yet, items are compared with the category names.
4. **Review and confirm.** The user fixes anything wrong. Changing an item's category saves it as a new example
   for that category (changing it again replaces that example). The receipt moves to `NEEDS_REVIEW`, then
   `CONFIRMED`. Only confirmed receipts count in the Insights page and the CSV export.

If Kafka is unavailable, committed events wait in the outbox. If Python is offline, Kafka retains
the events. Java grants one lease per attempt, so redelivery is safe. Expired leases and transient
errors schedule a fresh attempt through the outbox after backoff. [Queue design](backend/receipt-job-queue-plan.md)

There is no real login: two demo users (Alex and Sam) are picked in the header, and the frontend sends
`X-User-Id`. Every query filters by that user.

## Code layout

```
model-service/   FastAPI embedding endpoint, receipt worker, and receipt normalization
  receipt_service.py   LiteRT-LM extractor and standalone command-line runner
backend/         Spring Boot 4.2, Java 21 (Maven wrapper included)
  src/main/java/com/snapsort/
    config/      settings (AppProperties), web config
    common/      JSON error responses, exceptions, CSV writer
    user/        @CurrentUser (the one place to change for real login), demo users
    category/    categories + examples, the few-shot Classifier, color palette
    receipt/     upload, durable queue, result processing, review and confirmation
    summary/     totals by category / month / merchant, CSV export
    model/       HTTP client for category embeddings
    storage/     photos on local disk, image type check
  src/main/resources/db/migration/   the database schema (Flyway runs these on startup)
frontend/        React 19 + Vite
  src/pages/     Receipts, ReceiptDetail, Categories, Insights
  src/components/, src/lib/   shared UI pieces, hooks, formatting
docker-compose.yml
```

Controllers are thin, services hold the rules (who owns what, which status allows which action), and
repositories hold the SQL.

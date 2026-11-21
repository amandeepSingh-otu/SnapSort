# SnapSort

SnapSort turns a photo of a receipt into an organized expense record. **Qwen3.5-0.8B** reads the receipt, and
**Qwen3-Embedding-0.6B** sorts every item into categories that each user defines with a name and a few examples.
Nothing is trained per user: a correction is saved as a new example, so the next similar item is matched right away.

```
React (nginx) ──/api──> Spring Boot ──SQL + pgvector──> Postgres
                             │ ──photos──> image storage (disk)
                             └──/extract, /embed──> model service (FastAPI)
                                                       ├─ Qwen3.5-0.8B: photo -> receipt JSON
                                                       └─ Qwen3-Embedding-0.6B: text -> 1024 numbers
```

## Run it

```
docker compose up --build
```
Open http://localhost:3000. The first start downloads both models (a few GB) into a Docker volume, so the
model service takes a while to become healthy the first time; later starts are quick.

Settings (put them in a `.env` file next to `docker-compose.yml`, or set them in your shell):

| Variable | Default | What it does |
|---|---|---|
| `EXTRACT_MODEL` | `Qwen/Qwen3.5-0.8B` | Model that reads the photo. `Qwen/Qwen3.5-2B` is more accurate but slower. |
| `EMBED_MODEL` | `Qwen/Qwen3-Embedding-0.6B` | Model that turns item names into vectors. Must make 1024-number vectors (the DB columns are `vector(1024)`). |
| `FEW_SHOT_PROMPT` | `false` | `true` adds an example receipt to the prompt. |
| `SNAPSORT_SIMILARITY_THRESHOLD` | `0.7` | Items matched below this similarity are flagged for review. 0.7 was measured for Qwen3-Embedding-0.6B (it scores even unrelated items around 0.55, so 0.5 flagged nothing). Lower it if too much is flagged, raise it if wrong categories slip through. |
| `FRONTEND_PORT` | `3000` | |

## How it works

1. **Upload.** The photo is checked by its bytes (JPEG, PNG or WebP), saved, and the receipt is created as
   `PROCESSING`. The request returns right away; the page polls until the status changes.
2. **Read.** A background worker sends the photo to `/extract`. Qwen3.5 returns JSON (merchant, date, items,
   subtotal, tax, total), which is cleaned up: prices become decimals, dates become `YYYY-MM-DD`, and a check
   records whether the items add up to the total.
3. **Categorize.** Each item name goes to `/embed`. One pgvector query finds the user's most similar example
   (cosine similarity) and the item gets that example's category. Below the threshold it is flagged for review.
   With no examples yet, items are compared with the category names.
4. **Review and confirm.** The user fixes anything wrong. Changing an item's category saves it as a new example
   for that category (changing it again replaces that example). The receipt moves to `NEEDS_REVIEW`, then
   `CONFIRMED`. Only confirmed receipts count in the Insights page and the CSV export.

The slow model calls run outside any database transaction, and the results are saved in one transaction, so a
receipt is never half-saved. A receipt that fails (or is cut off by a restart) is marked `FAILED` and can be retried.

There is no real login: two demo users (Alex and Sam) are picked in the header, and the frontend sends
`X-User-Id`. Every query filters by that user.

## Code layout

```
model-service/   FastAPI: app.py (endpoints), models.py (the two Qwen models + prompt), parsing.py (JSON, money, dates)
backend/         Spring Boot 4.2, Java 21 (Maven wrapper included)
  src/main/java/com/snapsort/
    config/      settings (AppProperties), background worker pool, web config
    common/      JSON error responses, exceptions, CSV writer
    user/        @CurrentUser (the one place to change for real login), demo users
    category/    categories + examples, the few-shot Classifier, color palette
    receipt/     upload -> background processing -> review -> confirm, restart recovery
    summary/     totals by category / month / merchant, CSV export
    model/       HTTP client for the model service (model service down = 502)
    storage/     photos on local disk, image type check
  src/main/resources/db/migration/   the database schema (Flyway runs these on startup)
frontend/        React 19 + Vite
  src/pages/     Receipts, ReceiptDetail, Categories, Insights
  src/components/, src/lib/   shared UI pieces, hooks, formatting
docker-compose.yml
```

Controllers are thin, services hold the rules (who owns what, which status allows which action), and
repositories hold the SQL.

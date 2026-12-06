# SnapSort

SnapSort is our CSCI 4052U (Machine Learning II) final project by Amandeep Singh and Simon Gotera Vargas.

The idea is simple: you take a picture of a receipt, and SnapSort puts each item into spending categories
that you define yourself (like Veggies, Meats, Laundry). You set up a category with a name and a few
examples, and the app does the sorting.

We use two pretrained neural networks:

- **Qwen3.5-0.8B (fine-tuned for receipts)** reads the receipt photo and outputs the items as JSON.
- **Qwen3-Embedding-0.6B** turns each item name into a vector, so we can find which category it is closest to.

We didn't train either model ourselves. When you fix a wrong category, we just save that item as a new
example, so next time it gets matched correctly.

- **Demo video:** [YouTube link](PLACEHOLDER_VIDEO_URL)

## Screenshots

**1. Categories.** Each category is just a name and a few examples. Nothing is trained, and every correction
you make on a receipt becomes a new example.

<img src="docs/screenshots/categories.png" alt="Categories page with six categories and their examples" width="100%">

**2. Uploading a receipt.** The upload returns right away and the receipt shows as Reading while the Python
worker runs the models in the background.

<img src="docs/screenshots/reading-receipt.png" alt="A Costco receipt being read" width="100%">

**3. Reviewing.** Items with a weak match (similarity below 0.7) are highlighted. You can pick the right
category, re-read the receipt, or confirm it.

<img src="docs/screenshots/review-receipt.png" alt="Review screen with highlighted weak matches and a Confirm button" width="100%">

**4. Confirmed receipt.** The model read the 9 items, the tax and the total. Under the photo you can see which
model read it and how long it took on a laptop CPU.

<img src="docs/screenshots/confirmed-receipt.png" alt="Confirmed Costco receipt with categories and match scores" width="100%">

**5. Insights.** Spending by category, top merchants and spending by month. Only confirmed receipts count,
and you can export everything as a CSV.

<img src="docs/screenshots/insights.png" alt="Insights page with spending by category and by month" width="100%">

## Why this is hard without neural networks

**1. Every receipt looks different.** Walmart prints receipts one way and the next store does it completely
differently. OCR can read the text, but rules like "the price is the last number on the line" break as soon
as the layout changes. For example, on `AJAX DISHLM 003500049863 2.96` a rule has to guess which number is
the price.

**2. Item names are abbreviated.** Stores print things like `AJAX DISHLM` instead of "dish soap", and
everyone organizes their spending differently. Keyword rules can't really handle that.

So we use one network to read the receipt and another one to match item names to categories.

## How to run it

```
docker compose up --build
```

Then open http://localhost:3000.

This starts 5 containers: frontend, backend, model service, PostgreSQL and Kafka. The first time you run
it, it downloads both models (a few GB), so give it a few minutes. Everything runs on CPU, and reading one
receipt takes around 2 to 3 minutes on a laptop.

If you're updating an older setup, stop the old services first:

```sh
docker compose stop backend model-service
docker compose up -d --build --wait
```

You can change settings in a `.env` file next to `docker-compose.yml`:

| Variable | Default | What it does |
|---|---|---|
| `EMBED_MODEL` | `Qwen/Qwen3-Embedding-0.6B` | Embedding model. Has to output 1024 numbers (the DB columns are `vector(1024)`). |
| `MODEL_SERVICE_READ_TIMEOUT` | `900s` | How long Java waits for category embeddings. |
| `SNAPSORT_RECEIPT_WORKER_SECRET` | `snapsort-local-worker` | Shared secret between Java and the Python worker. |
| `SNAPSORT_RECEIPT_LEASE_SECONDS` / `SNAPSORT_RECEIPT_HEARTBEAT_SECONDS` | `120` / `30` | How long a worker holds a job, and how often it checks in. |
| `SNAPSORT_RECEIPT_ATTEMPT_TIMEOUT_SECONDS` | `900` | Max time for one receipt attempt. |
| `SNAPSORT_RECEIPT_MAX_ATTEMPTS` / `SNAPSORT_RECEIPT_BACKOFF_SECONDS` | `3` / `30` | How many retries, and the wait between them. |
| `SNAPSORT_RECEIPT_RECOVERY_INTERVAL_MS` | `10000` | How often Java checks for stuck jobs. |
| `SNAPSORT_SIMILARITY_THRESHOLD` | `0.7` | Items below this similarity get flagged for review. We picked 0.7 because this model rates even unrelated items around 0.55, so 0.5 flagged nothing. |
| `FRONTEND_PORT` | `3000` | |

## The neural networks

### Network 1: Receipt reader (Qwen3.5-0.8B)

This is a vision-language model with about 0.8 billion parameters. It has two parts: a vision encoder that
looks at the image, and a GPT-style decoder that writes the answer.

**Vision encoder:**

- Our code first turns the photo into 1,024 × 1,024 pixel squares (up to 8 for long receipts, with a bit of
  overlap so no line gets cut in half).
- Each square is cut into 16 × 16 pixel tiles, so 4,096 tiles per square. Each pixel is 3 numbers (red,
  green, blue), so one tile is 768 numbers.
- A linear layer turns each tile into a vector, and position info is added so the model knows where each
  tile is.
- Then 12 transformer layers run self-attention over the tiles (no mask, so every tile can see every other
  tile), plus a feed-forward network for each tile. This is how the model figures out that `2.96` is on the
  same row as `AJAX DISHLM`.
- At the end, every 2 × 2 group of tiles is merged into one token, so each square becomes 1,024 image tokens.

**Decoder:**

- The image tokens and our text prompt go into the decoder as one sequence.
- It predicts the next token, adds it, and repeats until the JSON is done (greedy decoding).
- It has 24 layers in a repeating pattern: 3 Gated DeltaNet layers, then 1 full attention layer, repeated
  6 times. Each layer also has a feed-forward network.

**Why Gated DeltaNet?** Full attention gets expensive on long inputs, because every new token looks at every
token before it, and a receipt is thousands of image tokens. Gated DeltaNet layers keep a small fixed-size
memory instead (kind of like an RNN), so they cost the same for every token. But that memory is more of a
summary, so the model still has a full attention layer every 4th layer to look back at everything and copy
exact details like prices.

**Where the weights came from:**

1. The Qwen team pretrained Qwen3.5 on a big mix of images and text (they didn't publish the exact data).
2. A developer on Hugging Face (AlioLeuchtmann) fine-tuned it on about 3,800 receipts with JSON answers,
   for 3 epochs. They also used quantization-aware training so it runs in 8-bit and fits on a laptop CPU
   (1.32 GB). They report 86.4/100 on 192 test receipts. Prices are right 97% of the time, but product
   names only 80%, which matches what we saw (ADVIL came out as ADVISUAL).
3. We didn't do any fine-tuning. `receipt_service.py` just downloads a pinned version of that model and
   runs it with LiteRT-LM. More notes are in [receipt-runner.md](model-service/receipt-runner.md).

### Network 2: Category matcher (Qwen3-Embedding-0.6B)

This model takes a short text (like an item name) and gives back one vector of 1,024 numbers that
represents its meaning. Similar items end up with similar vectors.

- It's a 28-layer transformer built on Qwen3-0.6B.
- The vector comes from the last token's output, since that token has seen the whole text.
- Qwen trained it with contrastive learning (similar idea to CLIP): pull matching texts together, push
  everything else apart.

**How we use it:** when you create a category, we embed each example and save it in PostgreSQL (pgvector).
When a receipt comes in, we embed each item and compare it with your saved examples using cosine
similarity. The closest example decides the category. If you have no examples yet, we compare against the
category names instead. When you fix a category, that item gets saved as a new example.

## How data turns into tensors and back

1. **Photo → image squares:** resize to 1,024 px wide and cut into 1,024 × 1,024 squares with white padding.
2. **Squares + prompt → tokens:** the model turns the image into tile vectors and the prompt into text tokens.
3. **Tokens → JSON:** the decoder writes the JSON one token at a time.
4. **JSON → fields:** `parsing.py` pulls out the store, date, items and prices, and checks that the items add
   up to the total.
5. **Item names → vectors:** N item names become an N × 1,024 matrix.
6. **Vectors → category:** Java stores the vectors in PostgreSQL and pgvector finds the closest example.

## How the app works

We have a React frontend, a Spring Boot backend, PostgreSQL, Kafka, and a Python model service.

1. **Upload:** React sends the photo to Spring Boot. Java checks it's a JPEG, PNG or WebP, saves it, and
   creates the receipt, a job, and an outbox entry in PostgreSQL (all in one transaction).
2. **Queue:** every second, Java checks the outbox and sends new jobs to Kafka. The message just has the job
   ID, the attempt number, and where the photo is saved.
3. **Read:** the Python worker picks up the job from Kafka, runs the receipt reader, cleans up the JSON, and
   embeds each item name. Then it sends the results back to Java.
4. **Categorize:** Java uses pgvector to match each item to a category. Anything below 0.7 gets flagged.
5. **Review:** you check the items, fix anything wrong, and confirm. Only confirmed receipts count in
   Insights and the CSV export.

Adding category examples is different: Java calls the Python `/embed` endpoint directly, since that only
takes about a second. We only use Kafka for receipts because they take minutes.

**Why Kafka and the outbox?** Reading a receipt takes a few minutes, so we can't make the upload wait. And
since the job is saved in the database first, nothing gets lost if Kafka goes down for a bit. If something
fails, the job gets retried. There's more detail in the
[queue design notes](backend/receipt-job-queue-plan.md).

We didn't build real login. There are two demo users (Alex and Sam) you can switch between in the header.

## Code layout

```
model-service/   Python: embedding endpoint, Kafka worker, receipt reader, JSON parsing
  receipt_service.py   loads and runs the receipt model
  receipt_worker.py    Kafka worker
  models.py            embedding model
  parsing.py           cleans up the model's JSON
backend/         Spring Boot 4.2, Java 21
  src/main/java/com/snapsort/
    config/      settings
    common/      error responses, exceptions, CSV export
    user/        demo users
    category/    categories, examples, classifier
    receipt/     upload, job queue, results, review and confirm
    summary/     insights and CSV export
    model/       HTTP client for embeddings
    storage/     saving photos
  src/main/resources/db/migration/   database schema (Flyway)
frontend/        React 19 + Vite
  src/pages/     Receipts, ReceiptDetail, Categories, Insights
docker-compose.yml
```

In the backend, each feature folder has a controller (API), a service (logic) and a repository (SQL).

## References

- Qwen. [Qwen3.5-0.8B](https://huggingface.co/Qwen/Qwen3.5-0.8B) ([config.json](https://huggingface.co/Qwen/Qwen3.5-0.8B/blob/main/config.json))
- AlioLeuchtmann. [receipt-to-json-models](https://huggingface.co/AlioLeuchtmann/receipt-to-json-models) (the fine-tuned receipt model we use)
- Qwen. [Qwen3-Embedding-0.6B](https://huggingface.co/Qwen/Qwen3-Embedding-0.6B)
- Zhang et al. (2025). [Qwen3 Embedding](https://arxiv.org/abs/2506.05176)
- Yang, Kautz and Hatamizadeh (2025). [Gated Delta Networks](https://arxiv.org/abs/2412.06464)
- Vaswani et al. (2017). [Attention Is All You Need](https://arxiv.org/abs/1706.03762)
- Dosovitskiy et al. (2021). [An Image Is Worth 16x16 Words](https://arxiv.org/abs/2010.11929)

-- SnapSort schema v1 (Postgres 17 + pgvector)
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE users (
    id            BIGSERIAL PRIMARY KEY,
    email         TEXT NOT NULL UNIQUE,
    display_name  TEXT NOT NULL,
    password_hash TEXT NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE categories (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name            TEXT NOT NULL,
    color           TEXT,
    name_embedding  vector(1024),       -- Qwen3-Embedding-0.6B = 1024 dims
    embedding_model TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, name)
);

CREATE TABLE receipts (
    id               BIGSERIAL PRIMARY KEY,
    user_id          BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    image_key        TEXT NOT NULL,     -- users/{userId}/receipts/{receiptId}.jpg
    status           TEXT NOT NULL DEFAULT 'UPLOADED'
                     CHECK (status IN ('UPLOADED', 'PROCESSING', 'NEEDS_REVIEW', 'CONFIRMED', 'FAILED')),
    merchant_name    TEXT,
    purchase_date    DATE,
    currency         CHAR(3) NOT NULL DEFAULT 'CAD',
    subtotal         NUMERIC(10,2),
    tax              NUMERIC(10,2),
    total            NUMERIC(10,2),
    extraction_json  JSONB,             -- raw model output, never edited
    extraction_model TEXT,              -- e.g. Qwen/Qwen3.5-0.8B
    totals_match     BOOLEAN,           -- items + tax = total?
    extraction_ms    INTEGER,
    embedding_ms     INTEGER,
    error_message    TEXT,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    confirmed_at     TIMESTAMPTZ
);
CREATE INDEX receipts_user_date_idx ON receipts (user_id, purchase_date);

CREATE TABLE receipt_items (
    id                          BIGSERIAL PRIMARY KEY,
    receipt_id                  BIGINT NOT NULL REFERENCES receipts(id) ON DELETE CASCADE,
    line_no                     INTEGER NOT NULL,
    raw_text                    TEXT NOT NULL,      -- LAYS CLSC 235G
    normalized_name             TEXT,               -- Lay's Classic chips 235g
    quantity                    NUMERIC(10,3) NOT NULL DEFAULT 1,
    unit_price                  NUMERIC(10,2),
    line_total                  NUMERIC(10,2) NOT NULL,
    embedding                   vector(1024),
    embedding_model             TEXT,
    predicted_category_id       BIGINT REFERENCES categories(id) ON DELETE SET NULL,
    similarity                  REAL,
    example_count_at_prediction INTEGER,
    category_id                 BIGINT REFERENCES categories(id) ON DELETE SET NULL,  -- final, confirmed by the user
    needs_review                BOOLEAN NOT NULL DEFAULT false,
    UNIQUE (receipt_id, line_no)
);
CREATE INDEX receipt_items_category_idx ON receipt_items (category_id);

CREATE TABLE category_examples (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    category_id     BIGINT NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
    phrase          TEXT NOT NULL,
    embedding       vector(1024) NOT NULL,
    embedding_model TEXT NOT NULL,
    source          TEXT NOT NULL CHECK (source IN ('SEED', 'CORRECTION')),
    item_id         BIGINT REFERENCES receipt_items(id) ON DELETE SET NULL,  -- set when saved from a correction
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX category_examples_user_idx ON category_examples (user_id);

"""SnapSort model service: receipt photo -> JSON, and text -> 1024-number vectors. Both models are Qwen.

Stateless: it stores nothing. Only the Spring Boot backend calls it.

Environment variables
  EXTRACT_MODEL    default Qwen/Qwen3.5-0.8B          (reads the photo)
  EMBED_MODEL      default Qwen/Qwen3-Embedding-0.6B  (turns item names into vectors)
  MAX_IMAGE_SIDE   default 1600
  FEW_SHOT_PROMPT  "true" to add the example JSON to the extraction prompt
"""

from __future__ import annotations

import json
import os
import threading
import time
from contextlib import asynccontextmanager

from fastapi import FastAPI, File, HTTPException, UploadFile
from pydantic import BaseModel, Field

from models import QwenEmbedder, QwenExtractor, prepare_image
from parsing import to_jsonable, totals_match

EXTRACT_MODEL = os.getenv("EXTRACT_MODEL", "Qwen/Qwen3.5-0.8B")
EMBED_MODEL = os.getenv("EMBED_MODEL", "Qwen/Qwen3-Embedding-0.6B")
MAX_IMAGE_SIDE = int(os.getenv("MAX_IMAGE_SIDE", "1600"))
FEW_SHOT = os.getenv("FEW_SHOT_PROMPT", "false").lower() == "true"
MAX_UPLOAD_BYTES = 15 * 1024 * 1024
MAX_TEXTS = 512


class Models:
    """Loaded once at startup. A lock keeps one request on the models at a time."""

    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.extractor: QwenExtractor | None = None
        self.embedder: QwenEmbedder | None = None

    def load(self) -> None:
        self.extractor = QwenExtractor(EXTRACT_MODEL, max_side=MAX_IMAGE_SIDE)
        self.embedder = QwenEmbedder(EMBED_MODEL)


models = Models()


@asynccontextmanager
async def lifespan(app: FastAPI):
    models.load()
    yield


app = FastAPI(title="SnapSort model service", version="0.1.0", lifespan=lifespan)


@app.get("/health")
def health() -> dict:
    return {
        "status": "ok" if models.embedder is not None else "loading",
        "extract_model": EXTRACT_MODEL,
        "embed_model": EMBED_MODEL,
        "embedding_dim": models.embedder.dim if models.embedder else None,
    }


@app.post("/extract")
def extract(file: UploadFile = File(...)) -> dict:
    # A plain (non-async) endpoint: FastAPI runs it in a worker thread, so a slow model call
    # doesn't block /health or other requests.
    data = file.file.read()
    if not data:
        raise HTTPException(400, "Empty file")
    if len(data) > MAX_UPLOAD_BYTES:
        raise HTTPException(413, "Image larger than 15 MB")
    try:
        image = prepare_image(data, MAX_IMAGE_SIDE)
    except Exception:
        raise HTTPException(400, "Not a readable image (JPEG or PNG expected)")
    with models.lock:
        res = models.extractor.extract(image, with_example=FEW_SHOT)
    receipt_json = to_jsonable(res.receipt)
    return {
        "receipt": receipt_json,
        "receipt_json": json.dumps(receipt_json),  # same data as a string, stored as-is in receipts.extraction_json
        "totals_match": totals_match(res.receipt),
        "json_ok": res.json_ok,
        "model": EXTRACT_MODEL,
        "extraction_ms": round(1000 * res.seconds),
        "raw_output": res.raw_output,
    }


class EmbedRequest(BaseModel):
    texts: list[str] = Field(..., min_length=1, max_length=MAX_TEXTS)


@app.post("/embed")
def embed(req: EmbedRequest) -> dict:
    texts = [t.strip() for t in req.texts]
    if any(not t for t in texts):
        raise HTTPException(400, "Texts must not be empty")
    start = time.perf_counter()
    with models.lock:
        vectors = models.embedder.encode(texts)
    return {
        "model": EMBED_MODEL,
        "dim": int(vectors.shape[1]),
        "vectors": [[round(float(x), 6) for x in v] for v in vectors],
        "embedding_ms": round(1000 * (time.perf_counter() - start)),
    }

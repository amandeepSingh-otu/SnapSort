"""SnapSort receipt worker and category embedding API."""

import logging
import os
import threading
import time
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, HTTPException
from huggingface_hub.constants import HF_HUB_CACHE
from pydantic import BaseModel, Field

from models import QwenEmbedder
from receipt_service import ReceiptService
from receipt_worker import EXTRACT_MODEL, MAX_ITEMS, ReceiptWorker

EMBED_MODEL = os.getenv("EMBED_MODEL", "Qwen/Qwen3-Embedding-0.6B")
LOG = logging.getLogger(__name__)


class Models:
    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.embedder = None

    def embed(self, texts: list[str]) -> dict:
        start = time.perf_counter()
        with self.lock:
            vectors = self.embedder.encode(texts) if texts else []
        return {
            "model": EMBED_MODEL,
            "dim": self.embedder.dim,
            "vectors": vectors,
            "embedding_ms": round(1000 * (time.perf_counter() - start)) if texts else 0,
        }


models = Models()


@asynccontextmanager
async def lifespan(app: FastAPI):
    secret = os.getenv("SNAPSORT_RECEIPT_WORKER_SECRET", "snapsort-local-worker")
    if not secret.strip():
        raise ValueError("SNAPSORT_RECEIPT_WORKER_SECRET must be set")
    models.embedder = QwenEmbedder(EMBED_MODEL)
    extractor = ReceiptService(cache_dir=HF_HUB_CACHE)
    worker = ReceiptWorker(
        os.getenv("RECEIPT_WORKER_BACKEND_URL", "http://localhost:8080"),
        secret, Path(os.getenv("SNAPSORT_STORAGE_DIR", "./data/images")), extractor, models.embed,
    )
    app.state.receipt_worker = worker
    worker.thread.start()
    try:
        yield
    finally:
        worker.stopping.set()
        worker.thread.join(timeout=6)
        if worker.thread.is_alive():
            LOG.warning("Receipt worker is still stopping. Active leases will expire after shutdown.")
        else:
            extractor.close()


app = FastAPI(title="SnapSort model service", version="0.2.0", lifespan=lifespan)


@app.get("/health")
def health() -> dict:
    if not app.state.receipt_worker.thread.is_alive():
        raise HTTPException(503, "The receipt worker is stopped")
    return {"status": "ok", "extract_model": EXTRACT_MODEL, "embed_model": EMBED_MODEL,
            "embedding_dim": models.embedder.dim}


class EmbedRequest(BaseModel):
    texts: list[str] = Field(..., min_length=1, max_length=MAX_ITEMS)


@app.post("/embed")
def embed(req: EmbedRequest) -> dict:
    texts = [text.strip() for text in req.texts]
    if any(not text for text in texts):
        raise HTTPException(400, "Texts must not be empty")
    return models.embed(texts)

"""Qwen text embeddings for matching receipt items to user categories."""

import numpy as np


class QwenEmbedder:
    """Use the same normalized vectors for item names and category examples."""

    def __init__(self, model_id: str):
        from sentence_transformers import SentenceTransformer

        self.model = SentenceTransformer(model_id)
        self.dim = self.model.get_sentence_embedding_dimension()
        if self.dim != 1024:
            raise ValueError("The embedding model must produce 1024-dimensional vectors")

    def encode(self, texts: list[str]) -> list[list[float]]:
        vectors = self.model.encode(texts, batch_size=64, normalize_embeddings=True, convert_to_numpy=True)
        return np.round(vectors.astype(np.float64), 6).tolist()

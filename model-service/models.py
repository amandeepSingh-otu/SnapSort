"""The two Qwen models: Qwen3.5 reads a receipt photo, Qwen3-Embedding turns text into vectors.

Qwen3.5 loading follows its model card: AutoProcessor + AutoModelForMultimodalLM (transformers 5.x).
Greedy decoding (do_sample=False) so the same photo always gives the same output.
"""

from __future__ import annotations

import time
from dataclasses import dataclass
from io import BytesIO

import numpy as np
from PIL import Image, ImageOps

from parsing import extract_json, normalize_receipt

EXTRACTION_PROMPT = """You are reading a photo of a store receipt.
Return ONLY one JSON object and nothing else, with exactly these keys:

{
  "merchant": store name as printed, or null,
  "date": purchase date as "YYYY-MM-DD", or null,
  "currency": 3-letter currency code such as "CAD", or null,
  "items": [
    {
      "raw_text": the item line exactly as printed,
      "normalized_name": a plain-English product name with abbreviations expanded,
      "quantity": number of units (1 if not printed),
      "unit_price": price per unit as a number, or null,
      "line_total": price for the line as a number
    }
  ],
  "subtotal": amount on the SUBTOTAL line, or null,
  "taxes": [
    {"name": tax line label such as "GST", "PST" or "HST", "amount": number}
  ],
  "tax": sum of all "taxes" amounts, or null,
  "total": amount on the TOTAL line (subtotal + tax), or null,
  "paid": amount the customer handed over (CASH, card or TENDERED line), or null,
  "change": change given back, or null
}

Rules:
- Write prices as plain numbers, no currency symbols (4.99, not "$4.99").
- "items" holds ONLY products that were bought. One entry per purchased line.
  Discounts are their own line with a negative line_total.
- NEVER put these in "items": SUBTOTAL, TAX, GST, PST, HST, QST, TOTAL, CASH, CHANGE, ROUNDING,
  card or payment lines, loyalty points, barcodes. They go in the fields below "items" instead.
- List EVERY tax line in "taxes" (a receipt can have both GST and PST).
- "total" is the TOTAL line. The CASH amount goes in "paid", never in "total".
- Never copy card numbers or names of the cardholder.
- Use null for anything you cannot read. Do not guess."""

FEW_SHOT_EXAMPLE = """Example of the expected output for a different receipt:
{"merchant": "FreshCo", "date": "2026-10-03", "currency": "CAD",
 "items": [
  {"raw_text": "GV 2% MLK 4L", "normalized_name": "Great Value 2% milk 4L", "quantity": 1, "unit_price": 6.49, "line_total": 6.49},
  {"raw_text": "BANANAS 1.21kg @ 1.52/kg", "normalized_name": "Bananas", "quantity": 1.21, "unit_price": 1.52, "line_total": 1.84},
  {"raw_text": "LAYS CLSC 235G", "normalized_name": "Lay's Classic potato chips 235g", "quantity": 1, "unit_price": 4.99, "line_total": 4.99},
  {"raw_text": "SCENE+ OFFER", "normalized_name": "Discount", "quantity": 1, "unit_price": null, "line_total": -1.00}
 ],
 "subtotal": 12.32, "taxes": [{"name": "GST", "amount": 0.21}, {"name": "PST", "amount": 0.44}],
 "tax": 0.65, "total": 12.97, "paid": 20.00, "change": 7.03}"""


def prepare_image(source, max_side: int = 1600) -> Image.Image:
    """Open an image (bytes or PIL), fix phone rotation, convert to RGB, cap the longest side.

    A smaller image means fewer vision tokens, so Qwen runs faster. Raise max_side
    if small print becomes unreadable.
    """
    img = source if isinstance(source, Image.Image) else Image.open(BytesIO(source))
    img = ImageOps.exif_transpose(img)
    if img.mode != "RGB":
        img = img.convert("RGB")
    if max_side and max(img.size) > max_side:
        img = img.copy()
        img.thumbnail((max_side, max_side), Image.Resampling.LANCZOS)
    return img


def pick_dtype():
    """bf16 on GPUs that support it, fp16 on older GPUs, fp32 on CPU."""
    import torch

    if torch.cuda.is_available():
        return torch.bfloat16 if torch.cuda.is_bf16_supported() else torch.float16
    return torch.float32


@dataclass
class ExtractionResult:
    receipt: dict
    raw_output: str
    seconds: float
    json_ok: bool


class QwenExtractor:
    def __init__(self, model_id: str, max_new_tokens: int = 1536, max_side: int = 1600):
        import torch
        from transformers import AutoModelForMultimodalLM, AutoProcessor

        self.torch = torch
        self.max_new_tokens = max_new_tokens
        self.max_side = max_side
        self.processor = AutoProcessor.from_pretrained(model_id)
        self.model = AutoModelForMultimodalLM.from_pretrained(model_id, dtype=pick_dtype(), device_map="auto")
        self.model.eval()

    def extract(self, image, with_example: bool = False) -> ExtractionResult:
        img = prepare_image(image, self.max_side)
        prompt = EXTRACTION_PROMPT + ("\n\n" + FEW_SHOT_EXAMPLE if with_example else "")
        messages = [{"role": "user", "content": [{"type": "image", "image": img},
                                                 {"type": "text", "text": prompt}]}]
        inputs = self.processor.apply_chat_template(
            messages, tokenize=True, add_generation_prompt=True, return_dict=True, return_tensors="pt",
        ).to(self.model.device)

        start = time.perf_counter()
        with self.torch.inference_mode():
            out = self.model.generate(**inputs, max_new_tokens=self.max_new_tokens, do_sample=False)
        if self.torch.cuda.is_available():
            self.torch.cuda.synchronize()
        seconds = time.perf_counter() - start

        new_tokens = out[:, inputs["input_ids"].shape[1]:]
        text = self.processor.batch_decode(new_tokens, skip_special_tokens=True)[0]
        parsed = extract_json(text)
        return ExtractionResult(receipt=normalize_receipt(parsed), raw_output=text, seconds=seconds,
                                json_ok=parsed is not None)


class QwenEmbedder:
    """Qwen3-Embedding through sentence-transformers. Vectors are L2-normalized, so cosine = dot product.

    Items and category examples are embedded the same way (no query/document prompt), because the
    backend compares them with each other directly.
    """

    def __init__(self, model_id: str):
        from sentence_transformers import SentenceTransformer

        self.model = SentenceTransformer(model_id)
        self.dim = self.model.get_sentence_embedding_dimension()

    def encode(self, texts: list[str]) -> np.ndarray:
        vecs = self.model.encode(texts, batch_size=64, normalize_embeddings=True, convert_to_numpy=True)
        return vecs.astype(np.float32)

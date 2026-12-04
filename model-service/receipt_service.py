"""Local receipt inference: load once, process receipts, print unmodified replies."""

import argparse
from contextlib import nullcontext
import logging
from pathlib import Path
import sys
import tempfile
import threading

from huggingface_hub import hf_hub_download
import litert_lm
from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[1]
MODEL_REPO = "AlioLeuchtmann/receipt-to-json-models"
MODEL_REVISION = "7cec63ee26af1e71c57b7773f2c8027b20b467af"
MODEL_FILE = "Qwen3.5-0.8B_receipts-QAT-v2_int8_1024.litertlm"
MAX_IMAGES = 8
LOG = logging.getLogger(__name__)

# Exact training instruction published in the model card (including its schema).
PROMPT = '''Look at the provided Image Chunks of the single Receipt and start extracting into the following JSON Format:
{
  "store":"",
  "store_misc":"",
  "date_time":"",
  "articles":[
    {
      "name":"",
      "misc":"",
      "quantity":"",
      "price":""
    }
  ],
  "total":""
}

Field rules:
- store: Only the name of the store
- store_misc: Additional store details like address
- date_time: Date and time from the receipt
- articles[].name: Only the product name
- articles[].misc: Article number or non-name details
- articles[].quantity: Quantity (use "1" if not shown)
- articles[].price: Decimal price number WITHOUT currency symbol
- total: Total sum of the invoice

It is very important to list every article.

Extract all information from this receipt image and return it as a JSON object.'''


def prepare_chunks(source: Path | Image.Image, directory: Path) -> list[Path]:
    """Resize to width 1024, overlap 200px, white padding at bottom/right."""
    with (nullcontext(source) if isinstance(source, Image.Image) else Image.open(source)) as opened:
        image = ImageOps.exif_transpose(opened).convert("RGBA")
        background = Image.new("RGBA", image.size, "white")
        background.alpha_composite(image)
        image = background.convert("RGB")
    max_height = 1024 + (MAX_IMAGES - 1) * 824
    scale = min(1024 / image.width, max_height / image.height)
    width = max(1, round(image.width * scale))
    height = max(1, round(image.height * scale))
    image = image.resize((width, height), Image.Resampling.LANCZOS)
    paths = []
    top = 0
    while True:
        bottom = min(top + 1024, height)
        square = Image.new("RGB", (1024, 1024), "white")
        square.paste(image.crop((0, top, width, bottom)), (0, 0))
        path = directory / f"chunk-{len(paths):02d}.png"
        square.save(path)
        paths.append(path)
        if bottom == height:
            return paths
        top += 824


class ReceiptService:
    """Reusable CPU service; each call gets a fresh conversation, sharing one engine."""

    def __init__(self, model_path: Path | None = None, *, offline: bool = False,
                 cache_dir: str | Path = ROOT / ".cache" / "huggingface",
                 max_output_tokens: int = 2048):
        if not 1 <= max_output_tokens <= 2048:
            raise ValueError("max_output_tokens must be between 1 and 2048")
        if model_path is None:
            LOG.info("Resolving model (first download is about 1.32 GB)...")
            model_path = Path(hf_hub_download(
                repo_id=MODEL_REPO, filename=MODEL_FILE, revision=MODEL_REVISION,
                cache_dir=cache_dir, local_files_only=offline,
            ))
        if not model_path.is_file():
            raise FileNotFoundError(model_path)
        LOG.info("Loading %s on CPU...", model_path.name)
        self.engine = litert_lm.Engine(
            str(model_path), backend=litert_lm.Backend.CPU(),
            vision_backend=litert_lm.Backend.CPU(), max_num_tokens=8192,
            max_num_images=MAX_IMAGES,
        )
        self.max_output_tokens = max_output_tokens
        self._lock = threading.Lock()

    def extract(self, image: str | Path | Image.Image) -> str:
        """Return model text verbatim, even if it is malformed JSON."""
        with self._lock, tempfile.TemporaryDirectory(prefix="receipt-") as temp:
            source = image if isinstance(image, Image.Image) else Path(image)
            paths = prepare_chunks(source, Path(temp))
            LOG.info("Processing receipt (%d image chunks)...", len(paths))
            content = [{"type": "image", "path": str(path)} for path in paths]
            content.append({"type": "text", "text": PROMPT})
            with self.engine.create_conversation(
                sampler_config=litert_lm.SamplerConfig(top_k=1, temperature=0.0),
                max_output_tokens=self.max_output_tokens,
                automatic_tool_calling=False,
            ) as conversation:
                return str(conversation.send_message({"role": "user", "content": content}))

    def close(self):
        with self._lock:
            self.engine.close()

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.close()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("images", nargs="*", type=Path,
                        help="Receipt images; defaults to the two supplied samples")
    parser.add_argument("--model-path", type=Path, help="Use an existing .litertlm bundle")
    parser.add_argument("--offline", action="store_true", help="Use cached model only")
    parser.add_argument("--output-dir", type=Path, help="Also save each raw reply as <image>.txt")
    args = parser.parse_args()
    images = args.images or [ROOT / "samples/walmart.png", ROOT / "samples/marshalls.png"]
    logging.basicConfig(level=logging.INFO, format="%(message)s")
    try:
        for image in images:
            if not image.is_file():
                raise FileNotFoundError(image)
        if args.output_dir:
            args.output_dir.mkdir(parents=True, exist_ok=True)
        with ReceiptService(args.model_path, offline=args.offline) as service:
            for image in images:
                reply = service.extract(image)
                print(f"\n--- {image.name} ---\n{reply}", flush=True)
                if args.output_dir:
                    (args.output_dir / f"{image.name}.txt").write_text(reply, encoding="utf-8")
    except (OSError, ValueError, RuntimeError) as error:
        LOG.error("Receipt inference failed: %s", error)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())

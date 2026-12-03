"""Consume and process one Kafka receipt event at a time."""

import json
import logging
import os
import time
from dataclasses import dataclass
from pathlib import Path
from threading import Event, Thread, Timer
from typing import Callable

from confluent_kafka import Consumer, KafkaException
import httpx
from PIL import Image

from parsing import extract_json, normalize_receipt, to_jsonable, totals_match
from receipt_service import MODEL_FILE, MODEL_REPO, ReceiptService

LOG = logging.getLogger(__name__)
MAX_ITEMS = 512
EXTRACT_MODEL = f"{MODEL_REPO}/{MODEL_FILE}"
OBSOLETE_CLAIM = {404, 409, 410}


class UnreadableReceipt(ValueError):
    pass


@dataclass(frozen=True)
class Claim:
    job_id: int
    token: str
    image_key: str
    heartbeat_seconds: int
    timeout_seconds: int

    @classmethod
    def from_response(cls, payload: dict, image_key: str) -> "Claim":
        return cls(payload["jobId"], payload["leaseToken"], image_key,
                   payload["heartbeatSeconds"], payload["attemptTimeoutSeconds"])


class ReceiptWorker:
    def __init__(self, backend_url: str, secret: str, image_root: Path, extractor: ReceiptService,
                 embed: Callable[[list[str]], dict]):
        self.backend_url = backend_url.rstrip("/") + "/internal/receipt-jobs/"
        self.secret = secret
        self.image_root = image_root.resolve()
        self.extractor = extractor
        self.embed = embed
        self.stopping = Event()
        self.thread = Thread(target=self.run, name="receipt-worker", daemon=True)

    def run(self) -> None:
        delay = 1
        with httpx.Client(base_url=self.backend_url, timeout=5, trust_env=False,
                          headers={"X-Receipt-Worker-Secret": self.secret}) as client:
            timeout = int(os.getenv("SNAPSORT_RECEIPT_ATTEMPT_TIMEOUT_SECONDS", "900"))
            config = {
                "bootstrap.servers": os.getenv("KAFKA_BOOTSTRAP_SERVERS", "localhost:9092"),
                "group.id": "snapsort-receipt-workers",
                "enable.auto.commit": False,
                "auto.offset.reset": "earliest",
                "max.poll.interval.ms": (timeout + 120) * 1000,
            }
            while not self.stopping.is_set():
                consumer = Consumer(config)
                try:
                    consumer.subscribe([os.getenv("RECEIPT_KAFKA_TOPIC", "receipt.uploaded")])
                    while not self.stopping.is_set():
                        message = consumer.poll(1)
                        if message is None:
                            continue
                        if message.error():
                            raise KafkaException(message.error())
                        self.handle_event(client, message.value())
                        consumer.commit(message=message, asynchronous=False)
                        delay = 1
                except (KafkaException, httpx.HTTPError, RuntimeError) as error:
                    LOG.warning("Receipt dispatch interrupted (%s); retrying in %s seconds",
                                type(error).__name__, delay)
                finally:
                    consumer.close()
                self.stopping.wait(delay)
                delay = min(delay * 2, 30)

    def handle_event(self, client: httpx.Client, value: bytes) -> None:
        try:
            event = json.loads(value)
            job_id, attempt, image_key = event["jobId"], event["attempt"], event["imageKey"]
            if (type(job_id) is not int or job_id < 1 or type(attempt) is not int or attempt < 1
                    or not isinstance(image_key, str) or not image_key):
                raise ValueError("Invalid receipt event fields")
        except (KeyError, ValueError, TypeError):
            LOG.error("Skipping malformed receipt event")
            return
        response = client.post(f"{job_id}/start", params={"attempt": attempt})
        response.raise_for_status()
        if response.status_code == 204:
            return  # Already started, superseded or deleted. Java recovers abandoned leases.
        if not self.process(client, Claim.from_response(response.json(), image_key)):
            raise RuntimeError("Receipt callback was not acknowledged")

    def process(self, client: httpx.Client, claim: Claim) -> bool:
        if self.stopping.is_set():
            return False
        done = Event()
        deadline = time.monotonic() + claim.timeout_seconds
        headers = {"X-Receipt-Job-Lease": claim.token}
        heartbeat = Thread(target=self.heartbeat, args=(client, claim, headers, done), daemon=True)
        watchdog = Timer(claim.timeout_seconds, self.restart_hung_worker, args=(claim.job_id,))
        watchdog.daemon = True
        heartbeat.start()
        watchdog.start()
        try:
            try:
                result = self.infer(claim.image_key)
            finally:
                watchdog.cancel()
            status = self.callback(client, "PUT", claim, "result", headers, result, deadline)
            if status == 204 or status in OBSOLETE_CLAIM:
                return True
            if status is None:
                return False
            if status in (400, 413, 422):
                return self.report_failure(client, claim, headers, deadline, False,
                                           "The extracted receipt could not be saved.")
            return False
        except UnreadableReceipt as error:
            return self.report_failure(client, claim, headers, deadline, False, str(error))
        except Exception as error:
            LOG.warning("Inference failed for receipt job %s (%s)", claim.job_id, type(error).__name__)
            return self.report_failure(client, claim, headers, deadline, True, "The receipt model could not finish.")
        finally:
            done.set()
            heartbeat.join()

    @staticmethod
    def restart_hung_worker(job_id: int) -> None:
        LOG.error("Receipt job %s exceeded its inference deadline. Restarting model service.", job_id)
        os._exit(1)  # Native inference cannot be interrupted safely; Compose restarts the process.

    def heartbeat(self, client: httpx.Client, claim: Claim, headers: dict, done: Event) -> None:
        delay = claim.heartbeat_seconds
        while not done.wait(delay) and not self.stopping.is_set():
            try:
                response = client.post(f"{claim.job_id}/heartbeat", headers=headers)
                if response.status_code in OBSOLETE_CLAIM:
                    return
                response.raise_for_status()
                delay = claim.heartbeat_seconds
            except httpx.HTTPError:
                delay = min(2, claim.heartbeat_seconds)

    def callback(self, client: httpx.Client, method: str, claim: Claim, action: str,
                 headers: dict, payload: dict, deadline: float) -> int | None:
        """Retry delivery of the same payload while there is time left on the claim."""
        while not self.stopping.is_set() and time.monotonic() < deadline:
            try:
                response = client.request(method, f"{claim.job_id}/{action}", headers=headers, json=payload)
                if response.status_code < 500 and response.status_code != 429:
                    return response.status_code
            except httpx.RequestError:
                pass
            self.stopping.wait(2)
        LOG.warning("Could not deliver %s for receipt job %s", action, claim.job_id)
        return None

    def report_failure(self, client: httpx.Client, claim: Claim, headers: dict,
                       deadline: float, retryable: bool, message: str) -> bool:
        status = self.callback(client, "POST", claim, "failure", headers,
                               {"retryable": retryable, "message": message}, deadline)
        return status == 204 or status in OBSOLETE_CLAIM

    def infer(self, image_key: str) -> dict:
        path = Path(image_key)
        if path.is_absolute():
            raise UnreadableReceipt("The receipt photo has an invalid storage key.")

        try:
            image_path = (self.image_root / path).resolve()
        except (OSError, RuntimeError, ValueError) as error:
            raise UnreadableReceipt("The receipt photo has an invalid storage key.") from error
        if not image_path.is_relative_to(self.image_root) or not image_path.is_file():
            raise UnreadableReceipt("The saved receipt photo is missing or unreadable.")

        start = time.perf_counter()
        try:
            image = Image.open(image_path)
        except (OSError, Image.DecompressionBombError) as error:
            raise UnreadableReceipt("The saved receipt photo is missing or unreadable.") from error
        with image:
            try:
                image.load()
            except OSError as error:
                raise UnreadableReceipt("The saved receipt photo could not be decoded.") from error
            raw = self.extractor.extract(image)

        parsed = extract_json(raw)
        if parsed is None or not isinstance(parsed.get("articles"), list):
            raise UnreadableReceipt("The model did not return readable receipt data.")
        receipt = normalize_receipt(parsed)
        items = receipt["items"]
        if len(items) > MAX_ITEMS:
            raise UnreadableReceipt("The receipt has too many line items. Upload it in sections.")
        extraction_ms = round(1000 * (time.perf_counter() - start))
        names = [(item["normalized_name"] or item["raw_text"] or "item").strip() for item in items]
        embedding = self.embed(names)
        return {
            "receipt": to_jsonable(receipt),
            "model": EXTRACT_MODEL,
            "extractionMs": extraction_ms,
            "totalsMatch": totals_match(receipt),
            "embeddingModel": embedding["model"],
            "embeddingMs": embedding["embedding_ms"],
            "vectors": embedding["vectors"],
        }

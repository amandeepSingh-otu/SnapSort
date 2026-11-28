"""Turn Qwen's raw reply into a clean receipt dict, and parse money and dates.

Receipt shape returned by normalize_receipt:

    {
      "merchant": str | None,
      "date": "YYYY-MM-DD" | None,
      "currency": "CAD" | None,
      "items": [
        {"raw_text": str, "normalized_name": str | None, "quantity": float | None,
         "unit_price": Decimal | None, "line_total": Decimal | None}
      ],
      "subtotal": Decimal | None, "tax": Decimal | None, "total": Decimal | None,
    }
"""

from __future__ import annotations

import json
import math
import re
from datetime import date
from decimal import Decimal, InvalidOperation
from typing import Any

CENT = Decimal("0.01")

# ---------------------------------------------------------------------------
# JSON extraction
# ---------------------------------------------------------------------------

_THINK_RE = re.compile(r"<think>.*?</think>", re.DOTALL | re.IGNORECASE)
_FENCE_RE = re.compile(r"```(?:json)?", re.IGNORECASE)
_TRAILING_COMMA_RE = re.compile(r",\s*([}\]])")


def _first_balanced_object(text: str) -> str | None:
    """Return the first {...} block with balanced braces, ignoring braces inside strings."""
    start = text.find("{")
    while start != -1:
        depth = 0
        in_string = False
        escaped = False
        for i in range(start, len(text)):
            ch = text[i]
            if in_string:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_string = False
                continue
            if ch == '"':
                in_string = True
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    return text[start : i + 1]
        # Unbalanced from this start (output was cut off): give up on this one.
        start = text.find("{", start + 1)
    return None


def extract_json(text: str) -> dict | None:
    """Pull the first JSON object out of a model's reply.

    Handles <think> blocks, ```json fences, text before/after the object and
    trailing commas. Returns None when nothing parseable is found.
    """
    if not text:
        return None
    cleaned = _THINK_RE.sub("", text)
    cleaned = _FENCE_RE.sub("", cleaned)
    block = _first_balanced_object(cleaned)
    if block is None:
        return None
    for candidate in (block, _TRAILING_COMMA_RE.sub(r"\1", block)):
        try:
            value = json.loads(candidate)
        except json.JSONDecodeError:
            continue
        if isinstance(value, dict):
            return value
    return None


# ---------------------------------------------------------------------------
# Money
# ---------------------------------------------------------------------------


def parse_money(value: Any) -> Decimal | None:
    """Parse a price into a Decimal with cents: "$4.99", "4,99", "1,234.50", "(2.00)" -> -2.00."""
    if value is None or isinstance(value, bool):
        return None
    if isinstance(value, (int, float, Decimal)):
        try:
            number = Decimal(str(value))
            return number.quantize(CENT) if number.is_finite() else None
        except InvalidOperation:
            return None

    s = str(value).strip()
    negative = s.startswith("-") or (s.startswith("(") and s.endswith(")")) or s.endswith("-")
    s = re.sub(r"[^\d,.]", "", s)
    if not re.search(r"\d", s):
        return None
    if "," in s and "." in s:
        if s.rfind(",") > s.rfind("."):  # 1.234,56
            s = s.replace(".", "").replace(",", ".")
        else:  # 1,234.56
            s = s.replace(",", "")
    elif "," in s:
        last = s.split(",")[-1]
        s = s.replace(",", ".") if len(last) == 2 and s.count(",") == 1 else s.replace(",", "")
    elif s.count(".") > 1:
        head, _, tail = s.rpartition(".")
        s = head.replace(".", "") + ("." + tail if len(tail) == 2 else tail)
    s = s.strip(".")
    try:
        num = Decimal(s).quantize(CENT)
    except InvalidOperation:
        return None
    return -num if negative else num


# ---------------------------------------------------------------------------
# Dates
# ---------------------------------------------------------------------------

_MONTHS = {
    m: i
    for i, names in enumerate(
        [
            ("jan", "january"), ("feb", "february"), ("mar", "march"), ("apr", "april"),
            ("may",), ("jun", "june"), ("jul", "july"), ("aug", "august"),
            ("sep", "sept", "september"), ("oct", "october"), ("nov", "november"), ("dec", "december"),
        ],
        start=1,
    )
    for m in names
}


def _year(y: str) -> int:
    n = int(y)
    return 2000 + n if n < 100 else n


def _iso(y: int, m: int, d: int) -> str | None:
    try:
        return date(y, m, d).isoformat()
    except ValueError:
        return None


def _date_candidates(value: Any) -> set[str]:
    """All ISO dates a printed date could mean. "03/04/2026" -> {2026-03-04, 2026-04-03}."""
    if value is None:
        return set()
    s = re.sub(r"(?<=\d)t(?=\d)", " ", str(value).strip().lower())
    out: set[str | None] = set()

    for y, m, d in re.findall(r"\b(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})\b", s):
        out.add(_iso(int(y), int(m), int(d)))

    for a, b, y in re.findall(r"\b(\d{1,2})[-/.](\d{1,2})[-/.](\d{4}|\d{2})\b", s):
        yy = _year(y)
        out.add(_iso(yy, int(a), int(b)))  # month first (US style)
        out.add(_iso(yy, int(b), int(a)))  # day first

    month_alt = "|".join(sorted(_MONTHS, key=len, reverse=True))
    for mon, d, y in re.findall(rf"\b({month_alt})\.?\s+(\d{{1,2}}),?\s+(\d{{4}}|\d{{2}})\b", s):
        out.add(_iso(_year(y), _MONTHS[mon], int(d)))
    for d, mon, y in re.findall(rf"\b(\d{{1,2}})[\s\-/]*({month_alt})\.?[\s\-/,]*(\d{{4}}|\d{{2}})\b", s):
        out.add(_iso(_year(y), _MONTHS[mon], int(d)))

    out.discard(None)
    return out  # type: ignore[return-value]


def parse_date(value: Any) -> str | None:
    """Best single ISO date: prefer the unambiguous reading, else month-first."""
    cands = sorted(_date_candidates(value))
    if not cands:
        return None
    if len(cands) == 1:
        return cands[0]
    s = str(value)
    m = re.search(r"\b(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})\b", s)
    if m:
        return _iso(int(m.group(1)), int(m.group(2)), int(m.group(3)))
    m = re.search(r"\b(\d{1,2})[-/.](\d{1,2})[-/.](\d{4}|\d{2})\b", s)
    if m:
        return _iso(_year(m.group(3)), int(m.group(1)), int(m.group(2))) or cands[0]
    return cands[0]


# ---------------------------------------------------------------------------
# Receipt normalization
# ---------------------------------------------------------------------------


def _num(value: Any) -> float | None:
    if value is None or isinstance(value, bool):
        return None
    if isinstance(value, (int, float)):
        try:
            number = float(value)
        except OverflowError:
            return None
        return number if math.isfinite(number) else None
    m = re.search(r"-?\d+(?:[.,]\d+)?", str(value))
    if not m:
        return None
    number = float(m.group(0).replace(",", "."))
    return number if math.isfinite(number) else None


def _text(value: Any) -> str | None:
    if value is None:
        return None
    s = str(value).strip()
    return s or None


# ---------------------------------------------------------------------------
# Summary lines the model wrongly lists as items (SUBTOTAL, GST 5%, TOTAL, CASH, CHANGE, ...)
# ---------------------------------------------------------------------------

# A line is a summary line when, after removing numbers, prices, %, card digits and punctuation, every word
# left is one of these. "TOTAL $5.88" and "GST 5% $0.26" match; "TOTAL CEREAL 3.99" doesn't ("cereal").
_SUMMARY_WORDS = {
    "sub", "subtotal", "total", "totals", "grand", "net", "amount", "amt", "due", "balance", "bal",
    "tax", "taxes", "sales", "gst", "pst", "hst", "qst", "tvq", "tps", "tvh", "vat",
    "cash", "change", "chg", "rounded", "rounding", "round", "tendered", "tender", "paid", "payment", "pay",
    "visa", "mastercard", "mc", "amex", "debit", "credit", "card", "interac", "tip", "gratuity",
    "items", "item", "count", "number", "of", "sold", "the",
    "rt", "reg", "registration", "no", "num", "bn",  # GST/HST registration number lines
}
_TAX_WORDS = {"tax", "taxes", "gst", "pst", "hst", "qst", "tvq", "tps", "tvh", "vat"}


def _summary_kind(text: str | None) -> str | None:
    """'subtotal' | 'tax' | 'total' | 'other' for a summary/payment line, None for a real item."""
    if not text:
        return None
    words = re.findall(r"[a-z]+", re.sub(r"\d+", " ", text.lower()))
    if not words or not set(words) <= _SUMMARY_WORDS:
        return None
    w = set(words)
    if w & _TAX_WORDS:
        return "tax"
    if "subtotal" in w or ("sub" in w and "total" in w):
        return "subtotal"
    if w & {"total", "grand"} and not w & {"cash", "change", "tendered", "paid", "payment", "card", "visa",
                                             "mastercard", "debit", "credit", "amex", "interac", "items", "item"}:
        return "total"
    return "other"


def _drop_summary_lines(items: list[dict], subtotal, tax, total):
    """Remove summary lines from the items and use their amounts to fill or fix subtotal, tax and total."""
    kept, tax_lines, sub_line, total_line = [], [], None, None
    for it in items:
        kind = _summary_kind(it["raw_text"]) or _summary_kind(it["normalized_name"])
        amount = it["line_total"]
        if kind is None:
            kept.append(it)
        elif kind == "tax" and amount is not None:
            tax_lines.append(amount)
        elif kind == "subtotal" and amount is not None:
            sub_line = amount
        elif kind == "total" and amount is not None:
            total_line = amount
    if sub_line is not None and subtotal is None:
        subtotal = sub_line
    if tax_lines:  # GST + PST printed separately: the tax is their sum, not whichever one the model picked
        tax = sum(tax_lines, Decimal("0"))
    if total_line is not None:  # the printed TOTAL line beats the model's guess (often the cash tendered)
        total = total_line
    return kept, subtotal, tax, total


def _fix_total(subtotal, tax, total, paid, tax_trusted: bool, tol: Decimal = Decimal("0.05")):
    """The model often reports the cash handed over as the total. When the 'total' is just the amount paid
    and doesn't equal subtotal + tax, use subtotal + tax. Also fills a missing total.

    Only when the tax was added up from the separate tax lines: if the model's single tax figure is itself
    wrong (PST without GST), subtotal + tax would be wrong too, and the totals check couldn't catch it.
    Then the total is left alone, totals_match comes out False and the receipt is flagged for review."""
    if subtotal is None or tax is None or not tax_trusted:
        return total
    expected = subtotal + tax
    if total is None:
        return expected
    if abs(total - expected) > tol and paid is not None and abs(total - paid) <= Decimal("0.01"):
        return expected
    return total


def normalize_receipt(raw: dict | None) -> dict:
    """Coerce whatever the model produced into the receipt shape above."""
    raw = raw or {}
    items_in = raw.get("items", raw.get("articles"))
    if isinstance(items_in, dict):
        items_in = [items_in]
    elif not isinstance(items_in, list):
        items_in = []
    items = []
    for it in items_in:
        if not isinstance(it, dict):
            continue
        items.append(
            {
                "raw_text": _text(it.get("raw_text") or it.get("name")),
                "normalized_name": _text(it.get("normalized_name")),
                "quantity": _num(it.get("quantity")),
                "unit_price": parse_money(it.get("unit_price")),
                "line_total": parse_money(it.get("line_total", it.get("price"))),
            }
        )
    tax = parse_money(raw.get("tax"))
    # The prompt asks for every tax line separately (GST, PST, ...): their sum is the tax
    tax_parts = [parse_money(t.get("amount")) for t in (raw.get("taxes") or []) if isinstance(t, dict)]
    tax_parts = [t for t in tax_parts if t is not None]
    if tax_parts:
        tax = sum(tax_parts, Decimal("0"))
    model_tax = tax
    items, subtotal, tax, total = _drop_summary_lines(
        items, parse_money(raw.get("subtotal")), tax, parse_money(raw.get("total")))
    # tax we can trust: added up from the separate tax lines (listed in "taxes" or found among the items)
    tax_trusted = bool(tax_parts) or tax != model_tax
    total = _fix_total(subtotal, tax, total, parse_money(raw.get("paid")), tax_trusted)
    currency = _text(raw.get("currency"))
    return {
        "merchant": _text(raw.get("merchant", raw.get("store"))),
        "date": parse_date(raw.get("date", raw.get("date_time"))),
        "currency": currency.upper()[:3] if currency else None,
        "items": items,
        "subtotal": subtotal,
        "tax": tax,
        "total": total,
    }


def totals_match(receipt: dict, tol: Decimal = Decimal("0.05")) -> bool | None:
    """Do the item prices (+ tax) add up to the total? None when there isn't enough to check.

    When a subtotal is printed: items must add up to it, AND subtotal + tax must equal the total (if both are
    known). Otherwise items + tax against the total. Discounts printed as their own negative lines count as
    items. The backend repeats this rule in SQL after a manual edit (ReceiptRepository.recomputeTotalsMatch).
    """
    totals = [it["line_total"] for it in receipt.get("items", []) if it.get("line_total") is not None]
    if not totals:
        return None
    items_sum = sum(totals, Decimal("0"))
    if receipt.get("subtotal") is not None:
        sub = receipt["subtotal"]
        items_ok = abs(items_sum - sub) <= tol
        if receipt.get("total") is None:
            return items_ok
        return items_ok and abs(sub + (receipt.get("tax") or Decimal("0")) - receipt["total"]) <= tol
    if receipt.get("total") is not None:
        return abs(items_sum + (receipt.get("tax") or Decimal("0")) - receipt["total"]) <= tol
    return None


def to_jsonable(receipt: dict) -> dict:
    """Decimals -> floats so a receipt can go through json.dumps / FastAPI."""

    def conv(v: Any) -> Any:
        if isinstance(v, Decimal):
            return float(v)
        if isinstance(v, list):
            return [conv(x) for x in v]
        if isinstance(v, dict):
            return {k: conv(x) for k, x in v.items()}
        return v

    return conv(receipt)

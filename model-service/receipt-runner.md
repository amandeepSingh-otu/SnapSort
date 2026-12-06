# Receipt reader

This is the model that reads receipt photos in SnapSort. We use a version of **Qwen3.5-0.8B** that
[AlioLeuchtmann](https://huggingface.co/AlioLeuchtmann/receipt-to-json-models) fine-tuned on receipts, and
we run it on the CPU with [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM).

You give it a receipt photo, and it gives back the store, date, items, prices and total as JSON.

## How it works

1. **We cut the photo into squares.** The photo is resized to 1,024 px wide and cut into 1,024 × 1,024
   squares (up to 8, with a bit of overlap).
2. **Vision encoder.** Each square is split into 16 × 16 pixel tiles. Each tile becomes a vector, and 12
   transformer layers let every tile look at every other tile. That's how the model knows which price
   belongs to which item.
3. **Decoder.** The image tokens and our prompt go into a GPT-style decoder with 24 layers. It writes the
   JSON one token at a time.
4. **Gated DeltaNet.** 3 out of every 4 decoder layers are Gated DeltaNet, which keeps a small memory (like
   an RNN) so it stays cheap on long receipts. Every 4th layer is full attention so the model can copy exact
   details like prices.

## Where the weights come from

- **Qwen** pretrained the base model on images and text.
- **AlioLeuchtmann** fine-tuned it on about 3,800 receipts for 3 epochs, and trained it to work in 8-bit so
  it fits on a laptop (1.32 GB). They report 86.4/100 on 192 test receipts.
- **We didn't train or fine-tune anything.** We just download the model and use it.

The exact model we use:

```text
Repository: AlioLeuchtmann/receipt-to-json-models
Revision:   7cec63ee26af1e71c57b7773f2c8027b20b467af
File:       Qwen3.5-0.8B_receipts-QAT-v2_int8_1024.litertlm
```

## Running it on its own

From the repository root:

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r model-service/requirements-receipt.txt
```

Put some receipt photos in a `samples/` folder (for example `samples/walmart.png`), then run:

```sh
.venv/bin/python model-service/receipt_service.py
```

Or pass a specific photo:

```sh
.venv/bin/python model-service/receipt_service.py /path/to/receipt.png
```

The first run downloads the model (about 1.32 GB). Each receipt takes a few minutes on a CPU.

## Our results

| Receipt | Items | Tax | Total |
|---|---:|---:|---:|
| Walmart | 5 | 2.54 | 35.36 |
| Marshalls | 4 | 6.32 | 95.29 |

Both totals were correct. Some Walmart item names were misread (ADVIL came out as ADVISUAL), but the prices
were right.

## References

- [Qwen3.5-0.8B](https://huggingface.co/Qwen/Qwen3.5-0.8B)
- [AlioLeuchtmann/receipt-to-json-models](https://huggingface.co/AlioLeuchtmann/receipt-to-json-models)
- [Gated Delta Networks](https://arxiv.org/abs/2412.06464)
- [Attention Is All You Need](https://arxiv.org/abs/1706.03762)
- [An Image Is Worth 16x16 Words](https://arxiv.org/abs/2010.11929)

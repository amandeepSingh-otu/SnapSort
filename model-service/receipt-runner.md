# SnapSort local receipt runner

The Python worker and standalone runner extract receipt fields with
[AlioLeuchtmann/receipt-to-json-models](https://huggingface.co/AlioLeuchtmann/receipt-to-json-models).
The runner uses the model card's recommended **Qwen3.5 0.8B QAT v2 vision bundle** with
LiteRT-LM on the CPU. The repository's `model.safetensors` is an older text-only
checkpoint and cannot read receipt images.

## Neural network design — CSCI 4052U

This section addresses the architecture, origin of the weights and training
data, and fine-tuning requirements. SnapSort currently uses a released model
for inference; it contains no training implementation. The course's specific
lecture topics were not provided, so the explanation connects the model to
standard ML concepts: embeddings, attention, recurrent state, feed-forward
networks, supervised learning, loss functions, and quantization.

### 1. Architecture and its connection to ML concepts

Receipt extraction is conditional sequence generation: given receipt pixels
and an instruction, predict a sequence of tokens representing the receipt's
fields. OCR followed by layout-specific rules struggles with varied layouts,
abbreviations, folds, and distinguishing purchases from payment information.
A learned visual-language representation lets the model use both appearance
and context when generating the structured answer.

The selected model is derived from **Qwen3.5-0.8B**, a causal language model
with a vision encoder. Its language component has 24 layers and hidden width
1024. Six repeated groups each contain three Gated DeltaNet blocks and one
gated attention block, with feed-forward processing in each block. These
specifications describe the base architecture, not a measurement of the
converted bundle. [Qwen model card][qwen]

```mermaid
flowchart TD
    A[Receipt photo] --> B[Resize, overlapping chunks, white padding]
    B --> C[Vision encoder: patch representations and contextual features]
    C --> D[Visual features mapped to language hidden width]
    P[Extraction instruction] --> T[Tokenizer and text embeddings]
    D --> H[Hybrid causal decoder: Gated DeltaNet, gated attention, feed-forward layers]
    T --> H
    H --> O[Output projection and next-token probabilities]
    O --> G[Greedy token generation]
    G --> J[Decoded JSON text]
```

The diagram is a conceptual data flow. LiteRT-LM performs the neural operations;
our Python code prepares images, supplies the instruction, and prints the reply.

**Visual representations and embeddings.** Pixel arrays are numerical inputs,
but embeddings are learned feature vectors. A patch-based vision encoder
transforms local image regions into features and contextualizes them across
the image. This allows later layers to use visual patterns corresponding to
characters and layout without a separately exposed OCR transcript. Vision
Transformers established the patch-sequence approach; that paper provides the
underlying concept, not the exact Qwen implementation. [Dosovitskiy et al.][vit]

Qwen's base configuration specifies a 12-layer vision encoder, hidden width
768, 12 attention heads, spatial patch size 16, spatial merge size 2, and output
width 1024. Its language configuration specifies SiLU activation, feed-forward
intermediate width 3584, and RMS normalization. These are base-model settings;
we do not assume the LiteRT conversion preserves every preprocessing or
positional detail. [Official configuration][config]

**Attention.** Queries, keys, and values are learned projections of hidden
representations. Scaled dot-product attention computes a weighted combination
of values:

```text
Attention(Q, K, V) = softmax(QKᵀ / sqrt(d_k) + causal_mask) V
```

The mask prevents an output position from accessing future output tokens.
Multiple heads provide different learned relationships. For receipt extraction,
context can help relate a product description to a price. This is an explanation
of the mechanism's role, not evidence that a particular attention head has that
specific interpretation. The formula describes the attention component;
it does not describe the entire hybrid network. [Vaswani et al.][attention]

**Gated DeltaNet and recurrent state.** Most language layers use an efficient
state-based token mixer. It maintains an associative memory across sequence
positions. Learned gates control forgetting, while delta-rule updates modify
memory based on the difference between a stored prediction and new information.
This connects the model to recurrent computation and learned memory. The hybrid
design interleaves these state updates with attention rather than computing
full token-to-token attention in every layer. [Yang, Kautz, and Hatamizadeh][gdn]

**Feed-forward layers and depth.** Feed-forward networks transform each
position's representation through learned projections and nonlinear activation.
Attention or recurrent state mixes information across positions; feed-forward
layers further transform that information within each position. Residual
connections carry representations around sublayers, and normalization helps
control their scale. These mechanisms support training a deep model; they
do not guarantee correct extraction. See the transformer foundation and Qwen's
implementation for the distinction between the general design and this model.
[Transformer research][attention], [Qwen implementation][implementation]

**Autoregressive output.** The decoder predicts the next token conditioned on
the image, prompt, and preceding output. Conceptually:

```text
p(JSON tokens | image, prompt)
    = product over t of p(y_t | image, prompt, y_1, ..., y_(t-1))
```

Our runner selects the highest-probability next token using greedy decoding.
Generated tokens are decoded into text; the runner does not enforce a JSON
grammar. A receipt field can therefore be wrong even when the syntax is valid.

### 2. How the weights are obtained and what data was used

Weights are the learned numerical parameters used by the encoder, token
embeddings, decoder, and output projections. During training, a loss measures
prediction error, backpropagation computes gradients, and an optimizer updates
trainable parameters. During SnapSort inference, these parameters remain fixed.

The weight history has three distinct owners/stages:

| Stage | Responsibility | What SnapSort uses |
| --- | --- | --- |
| General model development | Qwen team | Released Qwen3.5-0.8B foundation and post-training work |
| Receipt specialization and export | AlioLeuchtmann | Receipt-adapted, quantization-aware LiteRT-LM bundle |
| Application inference | SnapSort team | Downloaded bundle loaded into LiteRT-LM; no gradient updates |

**Base-model data.** Qwen documents multimodal training involving visual and
textual tokens and identifies the released checkpoint as post-trained. The
sources reviewed here do not provide an exhaustive, auditable inventory of the
0.8B model's pretraining examples or dataset mixture. Consequently, we cannot
claim specific named datasets or exact training counts for that checkpoint.
The official model card and release announcement are the primary sources for
the base model; downstream benchmark datasets are not evidence of training-set
membership. [Qwen model card][qwen], [Qwen release announcement][qwen-blog]

**Receipt training data and recipe.** The author reports approximately 3,800
receipts: private German photos and public Egyptian/Middle-Eastern and Malaysian
receipt data. Targets were regenerated with a 27B vision model and reviewed;
the combined dataset is unpublished. Training used three epochs, learning rate
`1e-5`, effective batch size 16, and an RTX PRO 6000. The vision tower and decoder
were fine-tuned with token embeddings frozen. Photo augmentation and
quantization-aware training were used; decoder linear layers simulated int8
computation while selected Gated DeltaNet gates remained floating point.
[Author's training description][receipt-training]

**Training objective: conceptual explanation.** A standard supervised
generative fine-tuning objective minimizes negative log-likelihood of target
answer tokens:

```text
L(theta) = -sum over target positions t of
           log p_theta(y_t | receipt image, instruction, target prefix)
```

During training, supplying the correct target prefix is called teacher forcing.
A conceptual loop is: prepare paired images and answers, run a forward pass,
compute token cross-entropy, backpropagate, update trainable weights, and
evaluate on held-out examples. This explains how such supervised learning works;
the receipt card does not specify the exact optimizer, label masking, scheduler,
or complete training code, so these details are not claimed as verified facts
about the author's implementation. SnapSort does not execute this loop.

**Quantization.** Reducing numerical precision lowers model storage and can
improve inference efficiency. Quantization-aware training exposes the model to
simulated rounding effects while weights are still being learned. Export then
packages the trained network for the inference runtime. Quantization and
fine-tuning are separate concepts, even when used together in one training
recipe. The runtime reference explains the deployment layer. [LiteRT-LM][runtime]

**Dataset citation limitation.** The receipt card does not identify the public
datasets by name or link their original publications. We therefore cite the
author's description rather than assigning unverified dataset names.

### 3. Fine-tuning decision for this project

**SnapSort currently performs no additional fine-tuning.** We use the author's
released receipt-specialized weights. This keeps the current project focused on
integrating and evaluating an existing neural component. Resizing images, supplying a prompt, and selecting a decoding
strategy change inputs or inference behavior; they do not change weights.

The exact artifact used by the application is:

```text
Repository: AlioLeuchtmann/receipt-to-json-models
Revision:   7cec63ee26af1e71c57b7773f2c8027b20b467af
File:       Qwen3.5-0.8B_receipts-QAT-v2_int8_1024.litertlm
Runtime:    litert-lm 0.19.2, CPU text and vision backends
```

These values match `receipt_service.py` and `requirements-receipt.txt`. The repository
also contains other models; their metadata must not be substituted for the
selected vision bundle's architecture.


### Research and implementation references

- **Vaswani et al. (2017), _Attention Is All You Need_.** Original transformer
  research supporting the attention and autoregressive decoder discussion.
  [Paper][attention]
- **Dosovitskiy et al. (ICLR 2021), _An Image is Worth 16x16 Words:
  Transformers for Image Recognition at Scale_.** Original Vision Transformer
  research supporting the patch-based visual representation discussion.
  [Paper][vit]
- **Yang, Kautz, and Hatamizadeh (ICLR 2025), _Gated Delta Networks: Improving
  Mamba2 with Delta Rule_.** Original research for the recurrent token-mixing
  component. [Paper][gdn]
- **Qwen team, _Qwen3.5-0.8B_ model card, configuration, and implementation.**
  Primary sources for the exact base model; the earlier component papers alone
  do not specify the complete Qwen3.5 architecture. [Model card][qwen],
  [configuration][config], [implementation][implementation],
  [release announcement][qwen-blog]
- **AlioLeuchtmann, _Receipt to JSON: on-device vision models_.** Primary source
  for receipt adaptation, available dataset provenance, and training recipe.
  This is a model card, not a separately published dataset paper.
  [Pinned model card][receipt-training]
- **Google AI Edge, _LiteRT-LM_.** Inference runtime used by the application.
  [Official repository][runtime]

[qwen]: https://huggingface.co/Qwen/Qwen3.5-0.8B
[config]: https://huggingface.co/Qwen/Qwen3.5-0.8B/blob/main/config.json
[implementation]: https://github.com/huggingface/transformers/blob/main/src/transformers/models/qwen3_5/modeling_qwen3_5.py
[qwen-blog]: https://qwen.ai/blog?id=qwen3.5
[attention]: https://arxiv.org/abs/1706.03762
[vit]: https://arxiv.org/abs/2010.11929
[gdn]: https://arxiv.org/abs/2412.06464
[receipt-training]: https://huggingface.co/AlioLeuchtmann/receipt-to-json-models/blob/7cec63ee26af1e71c57b7773f2c8027b20b467af/README.md#training
[runtime]: https://github.com/google-ai-edge/LiteRT-LM

## Setup

Python 3.10+ and a supported LiteRT-LM platform are required. Run these commands from the repository root.

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r model-service/requirements-receipt.txt
```

## Run the supplied receipts

The attached receipts have been copied to `samples/walmart.png` and
`samples/marshalls.png` in this workspace. Receipt images and outputs are ignored
by Git; copy your own images there if using a fresh clone.

```sh
.venv/bin/python model-service/receipt_service.py
```

The first run downloads approximately 1.32 GB to `.cache/huggingface` inside
the project. Downloads are pinned to model revision
`7cec63ee26af1e71c57b7773f2c8027b20b467af`. Images stay on your computer;
inference runs locally. CPU inference may take several minutes per receipt.

Run other receipts, save raw responses, or run fully offline after downloading:

```sh
.venv/bin/python model-service/receipt_service.py /path/to/receipt.png
.venv/bin/python model-service/receipt_service.py --output-dir outputs
.venv/bin/python model-service/receipt_service.py --offline
.venv/bin/python model-service/receipt_service.py --model-path /path/to/model.litertlm
```

Raw model text prints to stdout with a filename heading. Progress and native
runtime diagnostics go to stderr. `--output-dir` also writes each unmodified
response to `<image filename>.txt`. No JSON repair or receipt correction is
applied: the model can misread text and occasionally emit invalid JSON.

## Reuse as a service

From a Python module alongside `model-service/receipt_service.py`, with the repository root as the working directory:

```python
from receipt_service import ReceiptService

with ReceiptService(offline=True) as service:
    print(service.extract("samples/walmart.png"))
    print(service.extract("samples/marshalls.png"))
```


## Supplied receipt run

Both receipts completed successfully with the pinned model and runtime:

| Receipt | Articles | Tax | Total |
| --- | ---: | ---: | ---: |
| Walmart | 5 | 2.54 | 35.36 |
| Marshalls | 4 | 6.32 | 95.29 |

Both replies parsed as JSON and their article sums plus tax matched their totals.
Raw responses are saved locally in `outputs/walmart.png.txt` and
`outputs/marshalls.png.txt`. Some Walmart product text was misread by the model;
the raw output is preserved. Marshalls returned an empty date/time, consistent
with the supplied crop having no visible date.

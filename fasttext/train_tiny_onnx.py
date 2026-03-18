#!/usr/bin/env python3
"""
Train a tiny Russian transformer for chat moderation and export to ONNX.

Outputs:
  - fasttext/chatmod_tiny.onnx
  - fasttext/onnx_labels.json
  - fasttext/onnx_vocab.txt

Also copies exported artifacts into:
  src/main/resources/chatmod_defaults/
"""

from __future__ import annotations

import json
import os
import random
from dataclasses import dataclass
from pathlib import Path
from typing import List, Tuple

import numpy as np
import torch
from sklearn.model_selection import train_test_split
from torch.utils.data import Dataset
from transformers import (
    AutoModelForSequenceClassification,
    AutoTokenizer,
    Trainer,
    TrainingArguments,
)

ROOT = Path(__file__).resolve().parent
TRAIN_FILE = ROOT / "train_aug.txt"
OUT_DIR = ROOT / "tiny_onnx_out"
ONNX_FILE = ROOT / "chatmod_tiny.onnx"
LABELS_FILE = ROOT / "onnx_labels.json"
VOCAB_FILE = ROOT / "onnx_vocab.txt"
RESOURCES_DIR = ROOT.parent / "src" / "main" / "resources" / "chatmod_defaults"

MODEL_NAME = "cointegrated/rubert-tiny2"
MAX_LEN = 64
SEED = 42


@dataclass
class Sample:
    text: str
    label: int


class ChatDataset(Dataset):
    def __init__(self, encodings, labels):
        self.encodings = encodings
        self.labels = labels

    def __len__(self):
        return len(self.labels)

    def __getitem__(self, idx):
        item = {k: torch.tensor(v[idx]) for k, v in self.encodings.items()}
        item["labels"] = torch.tensor(self.labels[idx])
        return item


def parse_fasttext_line(line: str) -> Tuple[str, str] | None:
    line = line.strip()
    if not line:
        return None
    if not line.startswith("__label__"):
        return None
    parts = line.split(maxsplit=1)
    if len(parts) != 2:
        return None
    label = parts[0].replace("__label__", "")
    text = parts[1].strip()
    if not text:
        return None
    return label, text


def load_data(path: Path) -> List[Tuple[str, str]]:
    rows: List[Tuple[str, str]] = []
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            parsed = parse_fasttext_line(line)
            if parsed is not None:
                rows.append(parsed)
    return rows


def set_seed(seed: int):
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)
    torch.cuda.manual_seed_all(seed)


def save_vocab(tokenizer, vocab_path: Path):
    vocab = tokenizer.get_vocab()
    by_index = sorted(vocab.items(), key=lambda kv: kv[1])
    with vocab_path.open("w", encoding="utf-8") as f:
        for token, _ in by_index:
            f.write(token + "\n")


def main():
    set_seed(SEED)

    rows = load_data(TRAIN_FILE)
    if not rows:
        raise RuntimeError(f"No training data in {TRAIN_FILE}")

    labels = sorted({label for label, _ in rows})
    label2id = {label: i for i, label in enumerate(labels)}
    id2label = {i: label for label, i in label2id.items()}

    texts = [text for _, text in rows]
    y = [label2id[label] for label, _ in rows]

    x_train, x_val, y_train, y_val = train_test_split(
        texts,
        y,
        test_size=0.15,
        random_state=SEED,
        stratify=y,
    )

    tokenizer = AutoTokenizer.from_pretrained(MODEL_NAME)
    model = AutoModelForSequenceClassification.from_pretrained(
        MODEL_NAME,
        num_labels=len(labels),
        id2label={k: v for k, v in id2label.items()},
        label2id=label2id,
    )

    train_enc = tokenizer(x_train, truncation=True, padding="max_length", max_length=MAX_LEN)
    val_enc = tokenizer(x_val, truncation=True, padding="max_length", max_length=MAX_LEN)

    train_ds = ChatDataset(train_enc, y_train)
    val_ds = ChatDataset(val_enc, y_val)

    OUT_DIR.mkdir(parents=True, exist_ok=True)

    args = TrainingArguments(
        output_dir=str(OUT_DIR),
        num_train_epochs=3,
        per_device_train_batch_size=32,
        per_device_eval_batch_size=64,
        learning_rate=3e-5,
        weight_decay=0.01,
        logging_steps=50,
        eval_strategy="epoch",
        save_strategy="epoch",
        load_best_model_at_end=True,
        metric_for_best_model="eval_loss",
        report_to="none",
    )

    trainer = Trainer(
        model=model,
        args=args,
        train_dataset=train_ds,
        eval_dataset=val_ds,
    )

    trainer.train()
    metrics = trainer.evaluate()
    print("Eval metrics:", metrics)

    model.eval()
    dummy = tokenizer(
        ["пример сообщения"],
        return_tensors="pt",
        truncation=True,
        padding="max_length",
        max_length=MAX_LEN,
    )

    torch.onnx.export(
        model,
        args=(dummy["input_ids"], dummy["attention_mask"], dummy.get("token_type_ids", torch.zeros_like(dummy["input_ids"]))),
        f=str(ONNX_FILE),
        input_names=["input_ids", "attention_mask", "token_type_ids"],
        output_names=["logits"],
        dynamic_axes={
            "input_ids": {0: "batch", 1: "sequence"},
            "attention_mask": {0: "batch", 1: "sequence"},
            "token_type_ids": {0: "batch", 1: "sequence"},
            "logits": {0: "batch"},
        },
        opset_version=17,
    )

    with LABELS_FILE.open("w", encoding="utf-8") as f:
        json.dump(labels, f, ensure_ascii=False, indent=2)

    save_vocab(tokenizer, VOCAB_FILE)

    RESOURCES_DIR.mkdir(parents=True, exist_ok=True)
    for src in [ONNX_FILE, LABELS_FILE, VOCAB_FILE]:
        dst = RESOURCES_DIR / src.name
        dst.write_bytes(src.read_bytes())

    print(f"Exported ONNX model: {ONNX_FILE}")
    print(f"Exported labels: {LABELS_FILE}")
    print(f"Exported vocab: {VOCAB_FILE}")
    print(f"Copied artifacts to: {RESOURCES_DIR}")


if __name__ == "__main__":
    main()

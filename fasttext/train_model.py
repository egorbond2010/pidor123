#!/usr/bin/env python3
"""
Train a FastText model for chat moderation.
Augments training data and trains a supervised classifier.
"""
import fasttext
import random
import re
import os

TRAIN_FILE = os.path.join(os.path.dirname(__file__), "train.txt")
AUG_FILE = os.path.join(os.path.dirname(__file__), "train_aug.txt")
MODEL_FILE = os.path.join(os.path.dirname(__file__), "chatmod.bin")

def load_data(path):
    data = []
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            # Parse __label__xxx text
            m = re.match(r"(__label__\S+)\s+(.*)", line)
            if m:
                data.append((m.group(1), m.group(2)))
    return data

def augment(label, text):
    """Generate augmented versions of a training example."""
    results = [(label, text)]
    
    # 1. Random caps
    results.append((label, text.upper()))
    results.append((label, text.capitalize()))
    
    # 2. Random char repeat (evasion)
    if len(text) > 3:
        aug = ""
        for c in text:
            if random.random() < 0.2 and c.isalpha():
                aug += c * random.randint(2, 4)
            else:
                aug += c
        results.append((label, aug))
    
    # 3. Insert separators (evasion)
    if label != "__label__clean" and len(text) > 3:
        seps = [".", " ", "_", "*", "1"]
        sep = random.choice(seps)
        aug = sep.join(text)
        results.append((label, aug))
    
    # 4. Mixed case
    aug = "".join(c.upper() if random.random() < 0.3 else c for c in text)
    results.append((label, aug))
    
    # 5. Typo: swap adjacent chars
    if len(text) > 4:
        chars = list(text)
        i = random.randint(0, len(chars) - 2)
        chars[i], chars[i+1] = chars[i+1], chars[i]
        results.append((label, "".join(chars)))
    
    # 6. Extra spaces
    if len(text) > 3:
        aug = " ".join(text.split())
        words = aug.split()
        if len(words) > 1:
            i = random.randint(0, len(words) - 2)
            words[i] = words[i] + "  "
            results.append((label, " ".join(words)))
    
    return results

def main():
    random.seed(42)
    data = load_data(TRAIN_FILE)
    print(f"Original training examples: {len(data)}")
    
    # Count by label
    label_counts = {}
    for label, text in data:
        label_counts[label] = label_counts.get(label, 0) + 1
    
    print("\nLabel distribution (original):")
    for label, count in sorted(label_counts.items()):
        print(f"  {label}: {count}")
    
    # Augment
    augmented = []
    for label, text in data:
        # More augmentation for minority classes
        count = label_counts[label]
        if count < 15:
            reps = 8
        elif count < 30:
            reps = 5
        elif count < 50:
            reps = 3
        else:
            reps = 2
        
        for _ in range(reps):
            augmented.extend(augment(label, text))
    
    # Add original
    augmented.extend([(l, t) for l, t in data])
    
    # Shuffle
    random.shuffle(augmented)
    
    print(f"\nAugmented training examples: {len(augmented)}")
    
    # Write augmented file
    with open(AUG_FILE, "w", encoding="utf-8") as f:
        for label, text in augmented:
            # Clean text for fasttext (no newlines, normalize whitespace)
            clean = text.replace("\n", " ").replace("\r", " ").strip()
            if clean:
                f.write(f"{label} {clean}\n")
    
    # Count augmented
    aug_counts = {}
    for label, text in augmented:
        aug_counts[label] = aug_counts.get(label, 0) + 1
    
    print("\nLabel distribution (augmented):")
    for label, count in sorted(aug_counts.items()):
        print(f"  {label}: {count}")
    
    # Train model
    print("\nTraining FastText model...")
    model = fasttext.train_supervised(
        input=AUG_FILE,
        lr=0.5,
        epoch=50,
        wordNgrams=3,
        bucket=20000,
        dim=30,
        loss="softmax",
        minCount=1,
        minn=2,
        maxn=5,
    )
    
    # Save model
    model.save_model(MODEL_FILE)
    model_size_mb = os.path.getsize(MODEL_FILE) / (1024 * 1024)
    print(f"\nModel saved: {MODEL_FILE} ({model_size_mb:.1f} MB)")
    
    # Quantize to reduce size
    QUANT_FILE = os.path.join(os.path.dirname(__file__), "chatmod.ftz")
    model.quantize(input=AUG_FILE, retrain=True)
    model.save_model(QUANT_FILE)
    quant_size_mb = os.path.getsize(QUANT_FILE) / (1024 * 1024)
    print(f"Quantized model saved: {QUANT_FILE} ({quant_size_mb:.1f} MB)")
    
    # Test
    print("\n=== Test predictions ===")
    test_cases = [
        "привет всем",
        "как дела",
        "блядь сука",
        "пидор ебаный",
        "мамку твою ебал",
        "твою маму",
        "сервер говно",
        "админ дебил",
        "сдохни",
        "убей себя",
        "найду тебя",
        "чурка",
        "слава украине",
        "дай донат",
        "нажми alt f4",
        "дурак",
        "клоун",
        "соси хуй",
        "иди на хуй",
        "красивый дом",
        "го играть",
        "хуйло",
        "п.и.з.д.а",
        "х у й",
        "бббллляяядддь",
        "мq",
        "mk",
        "козел ты",
        "тупой",
        "тролль",
        "заткнись",
        "пошел в жопу",
    ]
    
    for text in test_cases:
        pred = model.predict(text, k=2)
        labels = pred[0]
        scores = pred[1]
        top = labels[0].replace("__label__", "")
        score = scores[0]
        second = labels[1].replace("__label__", "") if len(labels) > 1 else "-"
        score2 = scores[1] if len(scores) > 1 else 0
        print(f"  [{score:.3f}] {top:20s} [{score2:.3f}] {second:15s} | {text}")

if __name__ == "__main__":
    main()

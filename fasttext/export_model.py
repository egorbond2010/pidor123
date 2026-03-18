#!/usr/bin/env python3
"""
Export FastText model to a compact custom binary format readable by pure Java.

Format:
  [4 bytes] magic: "FT01"
  [4 bytes] dim (int32)
  [4 bytes] minn (int32)  
  [4 bytes] maxn (int32)
  [4 bytes] bucket (int32)
  [4 bytes] nlabels (int32)
  [4 bytes] nwords (int32)
  -- labels section --
  For each label:
    [4 bytes] label_len
    [label_len bytes] label UTF-8 string
  -- words section --
  For each word:
    [4 bytes] word_len
    [word_len bytes] word UTF-8 string
    [4 bytes] word_id (int32)
  -- input matrix: (nwords + bucket) x dim, float32 --
  -- output matrix: nlabels x dim, float32 --
"""
import fasttext
import struct
import numpy as np
import os

MODEL_PATH = os.path.join(os.path.dirname(__file__), "chatmod.bin")
OUTPUT_PATH = os.path.join(os.path.dirname(__file__), "chatmod.ft.bin")

def main():
    print("Loading model...")
    model = fasttext.load_model(MODEL_PATH)
    
    dim = model.get_dimension()
    labels = model.get_labels()
    words = model.get_words()
    
    # Get model args
    args = model.f.getArgs()
    minn = args.minn
    maxn = args.maxn
    bucket = args.bucket
    
    print(f"dim={dim}, minn={minn}, maxn={maxn}, bucket={bucket}")
    print(f"labels={len(labels)}, words={len(words)}")
    
    # Build word -> id map
    word_ids = {}
    for w in words:
        wid = model.get_word_id(w)
        if wid >= 0:
            word_ids[w] = wid
    
    print(f"Valid words: {len(word_ids)}")
    
    # Get matrices
    input_matrix = model.get_input_matrix()  # (nwords+bucket) x dim
    output_matrix = model.get_output_matrix()  # nlabels x dim
    
    print(f"Input matrix: {input_matrix.shape}")
    print(f"Output matrix: {output_matrix.shape}")
    
    with open(OUTPUT_PATH, "wb") as f:
        # Magic
        f.write(b"FT01")
        # Params
        f.write(struct.pack(">i", dim))
        f.write(struct.pack(">i", minn))
        f.write(struct.pack(">i", maxn))
        f.write(struct.pack(">i", bucket))
        f.write(struct.pack(">i", len(labels)))
        f.write(struct.pack(">i", len(word_ids)))
        f.write(struct.pack(">i", input_matrix.shape[0]))  # total input rows
        
        # Labels
        for label in labels:
            name = label.replace("__label__", "")
            name_bytes = name.encode("utf-8")
            f.write(struct.pack(">i", len(name_bytes)))
            f.write(name_bytes)
        
        # Words
        for word, wid in word_ids.items():
            word_bytes = word.encode("utf-8")
            f.write(struct.pack(">i", len(word_bytes)))
            f.write(word_bytes)
            f.write(struct.pack(">i", wid))
        
        # Input matrix (big-endian float32)
        for row in input_matrix:
            for val in row:
                f.write(struct.pack(">f", float(val)))
        
        # Output matrix
        for row in output_matrix:
            for val in row:
                f.write(struct.pack(">f", float(val)))
    
    size_mb = os.path.getsize(OUTPUT_PATH) / (1024 * 1024)
    print(f"\nExported: {OUTPUT_PATH} ({size_mb:.1f} MB)")

if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Build a small offline word-embedding table in Aurora's format."""
import argparse
import gzip
import re
import struct
import unicodedata
from pathlib import Path
import numpy as np

def load_words(path: Path, limit: int, extras: set[str]):
    words, seen, vectors = [], set(), []
    with gzip.open(path, 'rt', encoding='utf-8', errors='strict') as stream:
        assert stream.readline().split() == ['2000000', '300'], 'Unexpected vector source'
        while len(words) < limit or extras:
            try:
                line = next(stream)
            except (StopIteration, EOFError):
                break
            word, cut, values = line.partition(' ')
            if not cut:
                continue
            word = unicodedata.normalize('NFC', word)
            if (not re.fullmatch(r'[a-ząćęłńóśźż]{2,30}', word)) or word in seen:
                continue
            if len(words) >= limit and word not in extras:
                continue
            f = np.fromstring(values, dtype=np.float64, sep=' ')
            if f.shape != (300,) or not np.isfinite(f).all() or np.linalg.norm(f) < 1e-8:
                continue
            extras.discard(word)
            seen.add(word)
            words.append(word)
            vectors.append(f / np.linalg.norm(f))
    if len(words) < limit:
        raise RuntimeError(f'Only {len(words)} eligible words (wanted {limit})')
    if extras:
        print('Supplemental words absent from source prefix:', ' '.join(sorted(extras)))
    return words, np.stack(vectors)

def build(source: Path, output: Path, limit: int, dimensions: int):
    supplemental = Path(__file__).with_name('supplemental-terms.txt')
    terms = {w for l in supplemental.read_text(encoding='utf-8').splitlines() if not l.startswith('#') for w in l.split()}
    words, v = load_words(source, limit, terms)
    v -= v.mean(axis=0)
    _, basis = np.linalg.eigh(v.T @ v)
    # Drop the top common direction; keep the next informative dimensions.
    reduced = v @ basis[:, -(dimensions + 1):-1]
    # Give PCA components a stable sign on different BLAS builds.
    axes = basis[:, -(dimensions + 1):-1]
    signs = np.sign(axes[np.argmax(np.abs(axes), axis=0), np.arange(dimensions)])
    reduced *= signs
    reduced /= np.maximum(np.linalg.norm(reduced, axis=1, keepdims=True), 1e-9)
    # Uniform clipping and per-word normalization after decode.
    quantized = np.clip(np.round(reduced * 200), -127, 127).astype(np.int8)
    with output.open('wb') as out:
        out.write(struct.pack('>4sII', b'PLV1', dimensions, len(words)))
        for word, row in zip(words, quantized):
            key = word.encode('utf-8')
            out.write(bytes([len(key)]))
            out.write(key)
            out.write(row.tobytes())

if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('source', type=Path)
    p.add_argument('output', type=Path)
    p.add_argument('--words', type=int, default=30_000)
    p.add_argument('--dimensions', type=int, default=80)
    a = p.parse_args()
    build(a.source, a.output, a.words, a.dimensions)

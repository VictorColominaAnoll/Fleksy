#!/usr/bin/env python3
"""Builds the keyboard dictionaries (app/src/main/assets/dict/<lang>.txt).

Source: FrequencyWords by Hermit Dave (word frequencies from OpenSubtitles 2018),
https://github.com/hermitdave/FrequencyWords  (license CC-BY-SA 4.0).

Usage:
    curl -LO https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/es/es_full.txt
    (same for ca and en)
    python3 tools/build_dictionaries.py <folder with *_full.txt> app/src/main/assets/dict
"""
import os
import re
import sys

LETTERS = {
    "es": "abcdefghijklmnopqrstuvwxyzáéíóúüñ",
    "ca": "abcdefghijklmnopqrstuvwxyzàèéíïòóúüç·",
    "en": "abcdefghijklmnopqrstuvwxyz'",
}
SINGLE_LETTER_WORDS = {
    "es": set("aeouy"),
    "ca": set("aeio"),
    "en": set("ai"),
}
MAX_WORDS = {"es": 80000, "ca": 60000, "en": 80000}
MIN_COUNT = {"es": 3, "ca": 2, "en": 3}


def build(lang: str, src: str, dst: str) -> None:
    allowed = set(LETTERS[lang])
    words = []
    with open(src, encoding="utf-8") as f:
        for line in f:
            parts = line.split()
            if len(parts) != 2:
                continue
            word, count = parts[0].lower(), int(parts[1])
            if count < MIN_COUNT[lang]:
                break  # the file is sorted by frequency
            if not set(word) <= allowed:
                continue
            if len(word) == 1 and word not in SINGLE_LETTER_WORDS[lang]:
                continue
            if word.startswith("'") or word.endswith("'") or "''" in word:
                continue
            if lang == "ca" and "·" in word and not re.fullmatch(r"[^·]*l·l[^·]*", word):
                continue
            words.append((word, count))
            if len(words) >= MAX_WORDS[lang]:
                break
    with open(dst, "w", encoding="utf-8") as out:
        out.write(f"# {lang} - FrequencyWords (OpenSubtitles 2018), CC-BY-SA 4.0\n")
        for word, count in words:
            out.write(f"{word}\t{count}\n")
    print(f"{lang}: {len(words)} words -> {dst}")


def main() -> None:
    src_dir, dst_dir = sys.argv[1], sys.argv[2]
    os.makedirs(dst_dir, exist_ok=True)
    for lang in LETTERS:
        build(lang, os.path.join(src_dir, f"{lang}_full.txt"), os.path.join(dst_dir, f"{lang}.txt"))


if __name__ == "__main__":
    main()

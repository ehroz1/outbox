#!/usr/bin/env python3
"""
Builds compact binary frequency dictionaries (.dict, format KBD1) for ru, en, tg.

Raw downloads are stored in tools/dict/raw/ (gitignored).
Outputs are written to app/src/main/assets/dict/{ru,en,tg}.dict.

Format KBD1:
  - 4 bytes magic: b"KBD1"
  - 1 byte version: 1 (u8)
  - 4 bytes entry count (big-endian u32)
  - Entries sorted lexicographically by UTF-8 bytes:
      - 1 byte UTF-8 byte length (u8, 1..255)
      - N bytes UTF-8 word
      - 1 byte log-scaled frequency (u8, 1..255)
"""

import bz2
import collections
import html
import math
import os
import re
import struct
import sys
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent
RAW_DIR = ROOT / "raw"
OUT_DIR = ROOT.parent.parent / "app" / "src" / "main" / "assets" / "dict"

FREQ_WORDS_SHA = "525f9b560de45753a5ea01069454e72e9aa541c6"
RU_URL = f"https://raw.githubusercontent.com/hermitdave/FrequencyWords/{FREQ_WORDS_SHA}/content/2018/ru/ru_50k.txt"
EN_URL = f"https://raw.githubusercontent.com/hermitdave/FrequencyWords/{FREQ_WORDS_SHA}/content/2018/en/en_50k.txt"
TG_URL = "https://dumps.wikimedia.org/tgwiki/latest/tgwiki-latest-pages-articles.xml.bz2"

MAX_WORDS = 50_000
MAX_WORD_BYTES = 64

RU_RE = re.compile(r"^[а-яё-]+$")
EN_RE = re.compile(r"^[a-z']+$")
TG_TOKEN_RE = re.compile(r"[а-яёғӣқӯҳҷ]+(?:-[а-яёғӣқӯҳҷ]+)*", re.IGNORECASE)

TAG_RE = re.compile(r"<ref[^>]*>.*?</ref>|<ref[^/]*/>|<!--.*?-->|<[^>]+>", re.DOTALL | re.IGNORECASE)
URL_RE = re.compile(r"https?://\S+|www\.\S+", re.IGNORECASE)
FILE_LINK_RE = re.compile(r"\[\[(?:файл|акс|file|image|гурӯҳ|категория|category):[^\]]*\]\]", re.IGNORECASE)
WIKI_LINK_RE = re.compile(r"\[\[(?:[^|\]]*\|)?([^\]]+)\]\]")
EXT_LINK_LABEL_RE = re.compile(r"\[https?://\S+\s+([^\]]+)\]")
EXT_LINK_BARE_RE = re.compile(r"\[https?://\S+\]")


def download(url: str, dest: Path) -> str:
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    if dest.exists() and dest.stat().st_size > 0:
        print(f"[skip] {dest.name} already downloaded ({dest.stat().st_size} bytes)")
        return ""
    print(f"[download] {url} -> {dest}")
    req = urllib.request.Request(url, headers={"User-Agent": "tez-keyboard-dict-builder/1.0"})
    with urllib.request.urlopen(req, timeout=300) as resp:
        last_mod = resp.headers.get("Last-Modified", "")
        total = int(resp.headers.get("Content-Length", "0") or "0")
        done = 0
        tmp = dest.with_suffix(dest.suffix + ".part")
        with open(tmp, "wb") as f:
            while True:
                chunk = resp.read(256 * 1024)
                if not chunk:
                    break
                f.write(chunk)
                done += len(chunk)
                if total and done % (10 * 1024 * 1024) < 256 * 1024:
                    print(f"  {done / (1024*1024):.1f} / {total / (1024*1024):.1f} MB", flush=True)
        tmp.rename(dest)
        print(f"[done] {dest.name}: {dest.stat().st_size} bytes (Last-Modified: {last_mod})")
        return last_mod


def write_dict(words_freq: dict[str, int], out_path: Path) -> None:
    if not words_freq:
        raise ValueError(f"Empty dictionary for {out_path}")
    # Keep top MAX_WORDS by frequency, then tie-break alphabetically
    top = sorted(words_freq.items(), key=lambda kv: (-kv[1], kv[0]))[:MAX_WORDS]
    max_f = max(f for _, f in top)
    min_f = min(f for _, f in top)
    log_max = math.log1p(max_f)
    log_min = math.log1p(min_f)
    denom = max(log_max - log_min, 1e-9)

    encoded = []
    for word, freq in top:
        b = word.encode("utf-8")
        if 1 <= len(b) <= MAX_WORD_BYTES:
            scaled = 1 + int(round(254.0 * (math.log1p(freq) - log_min) / denom))
            scaled = max(1, min(255, scaled))
            encoded.append((b, scaled))

    # Sort lexicographically by UTF-8 bytes
    encoded.sort(key=lambda item: item[0])

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    with open(out_path, "wb") as f:
        f.write(b"KBD1")
        f.write(struct.pack(">BI", 1, len(encoded)))
        for b, scaled in encoded:
            f.write(struct.pack(">B", len(b)))
            f.write(b)
            f.write(struct.pack(">B", scaled))

    print(f"[write] {out_path}: {len(encoded)} words, {out_path.stat().st_size} bytes "
          f"(freq range {min_f}..{max_f})")


def build_freq_words(raw_path: Path, pattern: re.Pattern[str], out_path: Path) -> None:
    words: dict[str, int] = {}
    with open(raw_path, "r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parts = line.strip().split()
            if len(parts) < 2:
                continue
            w = parts[0].lower()
            try:
                cnt = int(parts[1])
            except ValueError:
                continue
            if cnt <= 0:
                continue
            if len(w) > 40 or not pattern.match(w):
                continue
            # Filter out stray hyphens/apostrophes at edges
            if w.startswith("-") or w.endswith("-") or w.startswith("'") or w.endswith("'"):
                continue
            if "--" in w or "''" in w:
                continue
            words[w] = words.get(w, 0) + cnt
    write_dict(words, out_path)


def strip_templates(text: str) -> str:
    """Iteratively removes {{...}} templates and {|...|} tables."""
    out = []
    depth_tpl = 0
    depth_tbl = 0
    i = 0
    n = len(text)
    while i < n:
        c = text[i]
        if c == "{" and i + 1 < n:
            nxt = text[i + 1]
            if nxt == "{":
                depth_tpl += 1
                i += 2
                continue
            elif nxt == "|":
                depth_tbl += 1
                i += 2
                continue
        elif c == "}" and i + 1 < n and text[i + 1] == "}":
            if depth_tpl > 0:
                depth_tpl -= 1
            i += 2
            continue
        elif c == "|" and i + 1 < n and text[i + 1] == "}":
            if depth_tbl > 0:
                depth_tbl -= 1
            i += 2
            continue
        if depth_tpl == 0 and depth_tbl == 0:
            out.append(c)
        i += 1
    return "".join(out)


def clean_wiki_text(text: str) -> str:
    text = html.unescape(text)
    text = strip_templates(text)
    text = TAG_RE.sub(" ", text)
    text = FILE_LINK_RE.sub(" ", text)
    text = URL_RE.sub(" ", text)
    text = EXT_LINK_LABEL_RE.sub(r" \1 ", text)
    text = EXT_LINK_BARE_RE.sub(" ", text)
    text = WIKI_LINK_RE.sub(r" \1 ", text)
    return text


def build_tg_wiki(raw_bz2: Path, out_path: Path) -> None:
    print(f"[parse] Streaming {raw_bz2} ...")
    counter: collections.Counter[str] = collections.Counter()
    pages = 0
    in_page = False
    ns = ""
    text_val = ""

    with bz2.open(raw_bz2, "rb") as f:
        context = ET.iterparse(f, events=("start", "end"))
        for event, elem in context:
            tag = elem.tag
            # Strip XML namespace prefix if present
            if "}" in tag:
                tag = tag.split("}", 1)[1]
            if event == "start" and tag == "page":
                in_page = True
                ns = ""
                text_val = ""
            elif event == "end":
                if in_page:
                    if tag == "ns":
                        ns = (elem.text or "").strip()
                    elif tag == "text":
                        text_val = elem.text or ""
                    elif tag == "page":
                        if ns == "0" and text_val and not text_val.lstrip().upper().startswith("#REDIRECT"):
                            cleaned = clean_wiki_text(text_val)
                            for m in TG_TOKEN_RE.finditer(cleaned):
                                w = m.group(0).lower()
                                if 1 <= len(w) <= 32:
                                    counter[w] += 1
                            pages += 1
                            if pages % 10_000 == 0:
                                print(f"  parsed {pages} articles, {len(counter)} unique tokens", flush=True)
                        in_page = False
                        text_val = ""
                elem.clear()

    print(f"[parse] Finished {pages} articles, {len(counter)} raw unique tokens")
    filtered = {w: c for w, c in counter.items() if c >= 3}
    print(f"[filter] Tokens with freq >= 3: {len(filtered)}")
    write_dict(filtered, out_path)


def main() -> int:
    targets = set(sys.argv[1:]) if len(sys.argv) > 1 else {"ru", "en", "tg"}
    if "ru" in targets:
        ru_raw = RAW_DIR / "ru_50k.txt"
        download(RU_URL, ru_raw)
        build_freq_words(ru_raw, RU_RE, OUT_DIR / "ru.dict")
    if "en" in targets:
        en_raw = RAW_DIR / "en_50k.txt"
        download(EN_URL, en_raw)
        build_freq_words(en_raw, EN_RE, OUT_DIR / "en.dict")
    if "tg" in targets:
        tg_raw = RAW_DIR / "tgwiki-latest-pages-articles.xml.bz2"
        download(TG_URL, tg_raw)
        build_tg_wiki(tg_raw, OUT_DIR / "tg.dict")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

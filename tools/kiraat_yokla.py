#!/usr/bin/env python3
"""Kur'an dinleme modu: Reciters.kt'deki her karinin EveryAyah klasorunu yoklar (CI, derleme.yml `kiraat` isi).

Her kari icin 3 dosya istenir (besmele 001001, Bakara 2:255 002255, Nas sonu 114006); sadece ilk bayt (Range) —
klasor yoksa / dosya eksikse 404. Yerelden everyayah.com kapali (proxy), o yuzden sadece CI'da.

Kullanim: python3 tools/kiraat_yokla.py [--strict]
  --strict: eksik varsa cikis 1 (varsayilan: sadece rapor — listeden cikarilacak kari elle secilir).
"""
import re
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RECITERS = ROOT / "tilavet-android/app/src/main/java/com/tilavet/takip/recite/Reciters.kt"
BASE = "https://everyayah.com/data"
FILES = ["001001.mp3", "002255.mp3", "114006.mp3"]
UA = "TilavetTakip-kiraat-yokla/1.0"


def reciter_ids():
    text = RECITERS.read_text(encoding="utf-8")
    return re.findall(r'Reciter\("([^"]+)",\s*"([^"]+)"', text)


def probe(url):
    """(durum, boyut) — boyut Content-Range'den (tum dosya), yoksa None."""
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Range": "bytes=0-0"})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                rng = r.headers.get("Content-Range", "")
                size = int(rng.rsplit("/", 1)[1]) if "/" in rng and rng.rsplit("/", 1)[1].isdigit() else None
                return r.status, size
        except urllib.error.HTTPError as e:
            if e.code in (404, 403, 410):
                return e.code, None
            err = f"HTTP {e.code}"
        except Exception as e:  # ag hatasi: tekrar dene
            err = type(e).__name__
        time.sleep(1.5 * (attempt + 1))
    return err, None


def main():
    strict = "--strict" in sys.argv
    ids = reciter_ids()
    print(f"{len(ids)} kari, {len(FILES)} dosya: {', '.join(FILES)}")
    missing = []
    for rid, name in ids:
        results = [probe(f"{BASE}/{rid}/{f}") for f in FILES]
        ok = all(st in (200, 206) for st, _ in results)
        sizes = " ".join(f"{(sz or 0) // 1024}K" for _, sz in results)
        status = " ".join(str(st) for st, _ in results)
        print(f"{'OK ' if ok else 'YOK'} {rid:48s} {status:16s} {sizes:18s} {name}")
        if not ok:
            missing.append(rid)
    print(f"\nKIRAAT_SONUC eksik={len(missing)} {' '.join(missing)}")
    return 1 if (strict and missing) else 0


if __name__ == "__main__":
    sys.exit(main())

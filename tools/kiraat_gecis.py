#!/usr/bin/env python3
"""Kur'an dinleme modu: EveryAyah ayet dosyalarinin gecis olcumu (CI, derleme.yml `kiraat` isi).

Kullanici (APK #165): "ayet arasi bekleme kapaliyken bile ayetler arasinda anlik bir kopma hissi". Uygulama ayetleri
ayri dosyalar olarak arka arkaya calar (Media3 calma listesi); gecis sesi dosyalarin kendisine bagli:
  - dosyanin basindaki / sonundaki sessizlik (kari kaydi ayet sinirinda kesilmis) → gecisteki toplam sessizlik,
  - ornekleme hizi / kanal sayisi dosyadan dosyaya degisirse oynatici ses cikisini (AudioTrack) yeniden kurar → kopma,
  - LAME / Xing basligi (kodlayici gecikmesi + dolgu): yoksa her dosya basinda / sonunda ~25-50 ms fazladan sessizlik.
Her kari icin ardisik ayetler indirilir (Fatiha, besmele → Ihlas, Bakara basi), cozulur, olculur.

Kullanim: python3 tools/kiraat_gecis.py [kari_id ...]   (verilmezse Reciters.kt'deki hepsi)
Cikti: kari basina satir + GECIS_SONUC satiri. Yerelden everyayah.com kapali — sadece CI.
"""
import io
import re
import statistics
import struct
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent.parent
RECITERS = ROOT / "tilavet-android/app/src/main/java/com/tilavet/takip/recite/Reciters.kt"
BASE = "https://everyayah.com/data"
UA = "TilavetTakip-kiraat-gecis/1.0"
# uygulamadaki calma sirasi: besmele = 001001 dosyasi (RecitePlan), sonra surenin ayetleri
SEQUENCES = [
    ["001001", "001002", "001003", "001004", "001005", "001006", "001007"],
    ["001001", "112001", "112002", "112003", "112004"],
    ["002001", "002002", "002003", "002004", "002005"],
]

BITRATES = {  # MPEG1 Layer III, MPEG2/2.5 Layer III (kbps)
    1: [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320],
    2: [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160],
}
RATES = {3: [44100, 48000, 32000], 2: [22050, 24000, 16000], 0: [11025, 12000, 8000]}


def reciter_ids():
    text = RECITERS.read_text(encoding="utf-8")
    return [rid for rid, _ in re.findall(r'Reciter\("([^"]+)",\s*"([^"]+)"', text)]


def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            if e.code in (404, 403, 410):
                return None
        except Exception:
            pass
        time.sleep(1.5 * (attempt + 1))
    return None


def mp3_header(data):
    """Ilk MP3 cercevesi: (ornekleme hizi, kanal, kbps, xing/info var mi, lame gecikme, lame dolgu)."""
    pos = 0
    if data[:3] == b"ID3" and len(data) > 10:
        sz = data[6:10]
        pos = 10 + ((sz[0] & 0x7F) << 21 | (sz[1] & 0x7F) << 14 | (sz[2] & 0x7F) << 7 | (sz[3] & 0x7F))
    n = len(data)
    while pos + 4 <= n:
        if data[pos] == 0xFF and (data[pos + 1] & 0xE0) == 0xE0:
            b1, b2, b3 = data[pos + 1], data[pos + 2], data[pos + 3]
            ver = (b1 >> 3) & 3        # 3 = MPEG1, 2 = MPEG2, 0 = MPEG2.5
            layer = (b1 >> 1) & 3      # 1 = Layer III
            bi, ri = b2 >> 4, (b2 >> 2) & 3
            if ver != 1 and layer == 1 and 0 < bi < 15 and ri < 3:
                rate = RATES[ver][ri]
                mode = b3 >> 6
                ch = 1 if mode == 3 else 2
                kbps = BITRATES[1 if ver == 3 else 2][bi]
                # Xing / Info: yan bilgiden sonra
                side = (17 if ch == 1 else 32) if ver == 3 else (9 if ch == 1 else 17)
                tag_at = pos + 4 + side
                tag = data[tag_at:tag_at + 4]
                xing = tag in (b"Xing", b"Info")
                delay = padding = None
                if xing:
                    flags = struct.unpack(">I", data[tag_at + 4:tag_at + 8])[0]
                    off = tag_at + 8 + (4 if flags & 1 else 0) + (4 if flags & 2 else 0) + (100 if flags & 4 else 0) + (4 if flags & 8 else 0)
                    lame = data[off:off + 9]
                    if lame[:4] in (b"LAME", b"Lavf", b"Lavc", b"GOGO"):
                        d = data[off + 21:off + 24]
                        if len(d) == 3:
                            delay = (d[0] << 4) | (d[1] >> 4)
                            padding = ((d[1] & 0x0F) << 8) | d[2]
                return rate, ch, kbps, xing, delay, padding
        pos += 1
    return None


def decode(data):
    """(ornekler (mono float), hiz) — soundfile (libsndfile mpg123; LAME basligi varsa bosluksuz cozer)."""
    import soundfile as sf
    x, sr = sf.read(io.BytesIO(data), dtype="float32", always_2d=True)
    return x.mean(axis=1), sr


def silence_ms(x, sr):
    """(bastaki, sondaki sessizlik ms): 10 ms pencere RMS; esik = max(-50 dBFS, tepe - 40 dB)."""
    win = max(1, sr // 100)
    m = len(x) // win
    if m == 0:
        return 0.0, 0.0
    rms = np.sqrt((x[: m * win].reshape(m, win) ** 2).mean(axis=1) + 1e-12)
    db = 20 * np.log10(rms)
    thr = max(-50.0, float(db.max()) - 40.0)
    loud = np.nonzero(db > thr)[0]
    if len(loud) == 0:
        return m * 10.0, 0.0
    return float(loud[0] * 10), float((m - 1 - loud[-1]) * 10)


def main():
    ids = sys.argv[1:] or reciter_ids()
    print(f"{len(ids)} kari; diziler: " + " | ".join(" ".join(s) for s in SEQUENCES))
    summary = []
    for rid in ids:
        cache = {}
        formats = set()
        lame = 0
        files = 0
        boundaries = []
        problems = []
        per_file = []
        for seq in SEQUENCES:
            prev = None
            for f in seq:
                if f not in cache:
                    data = fetch(f"{BASE}/{rid}/{f}.mp3")
                    if data is None:
                        cache[f] = None
                    else:
                        hdr = mp3_header(data)
                        try:
                            x, sr = decode(data)
                            lead, trail = silence_ms(x, sr)
                            dur = len(x) * 1000.0 / sr
                        except Exception as e:  # cozulemedi
                            problems.append(f"{f}: cozulemedi ({type(e).__name__})")
                            lead = trail = dur = None
                        cache[f] = (hdr, lead, trail, dur)
                        files += 1
                        per_file.append((f, hdr, data[:4]))
                        if hdr:
                            formats.add((hdr[0], hdr[1]))
                            if hdr[4] is not None:
                                lame += 1
                cur = cache[f]
                if cur is None:
                    problems.append(f"{f}: yok")
                    prev = None
                    continue
                if prev is not None and prev[2] is not None and cur[1] is not None:
                    gap = prev[2] + cur[1]
                    ph, ch = prev[0], cur[0]
                    fmt_change = ph and ch and (ph[0], ph[1]) != (ch[0], ch[1])
                    boundaries.append(gap)
                    if fmt_change:
                        problems.append(f"{prev_name}→{f}: bicim {ph[0]}/{ph[1]} → {ch[0]}/{ch[1]}")
                prev = cur
                prev_name = f
        fmts = ", ".join(f"{r} Hz/{c}k" for r, c in sorted(formats))
        if boundaries:
            med = statistics.median(boundaries)
            line = f"{rid:44s} dosya {files:2d}  bicim {fmts:24s} lame {lame}/{files}  gecis sessizligi ms medyan {med:4.0f} " \
                   f"en az {min(boundaries):4.0f} en cok {max(boundaries):4.0f}"
        else:
            med = None
            line = f"{rid:44s} dosya {files:2d}  (olculemedi)"
        print(line + ("  !! " + "; ".join(problems) if problems else ""))
        # karisik bicim (ornekleme hizi / kanal) ya da cozulemeyen dosya: dosya dosya (hangi sureler — sure gecisinde mi)
        if len(formats) > 1 or any(p.endswith(")") and "cozulemedi" in p for p in problems):
            for f, hdr, head in per_file:
                fmt = f"{hdr[0]} Hz {hdr[1]} kanal {hdr[2]} kbps" if hdr else "MP3 cercevesi yok"
                print(f"    {f}: {fmt}, ilk baytlar {head!r}")
        summary.append((rid, med, len(formats), problems))
    multi = [r for r, _, nf, _ in summary if nf > 1]
    meds = [m for _, m, _, _ in summary if m is not None]
    print(f"\nGECIS_SONUC kari={len(summary)} bicim_degisen={len(multi)} {' '.join(multi)} "
          f"gecis_medyan_ms={statistics.median(meds) if meds else 'yok'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

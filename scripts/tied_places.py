"""
Bir eslesmenin Kuran'daki esit yerleri — state machine'in izleri icin (build_state_machine_fixture.py / server/app.py TRAIL_DELTA).

aligner.py'den ayri dosya: CI'nin hizalama onbellegi aligner.py'nin icerigine bagli (tests.yml), burasi onu gecersiz kilmaz.
"""
from typing import Dict, List, Tuple

from rapidfuzz import fuzz

from aligner import AlignmentMatch, QuranCorpus, normalize_arabic, strip_bismillah_prefix


def word_positions(corpus: QuranCorpus) -> Dict[str, List[int]]:
    """Normalize kelime → gectigi pozisyonlar (artan); korpus nesnesinde bir kez kurulur."""
    if getattr(corpus, "_word_positions", None) is None:
        d: Dict[str, List[int]] = {}
        for i, w in enumerate(corpus.normalized_tokens):
            d.setdefault(w, []).append(i)
        corpus._word_positions = d
    return corpus._word_positions


def tied_places(transcription: str, match: AlignmentMatch, corpus: QuranCorpus, delta: float,
                limit: int) -> List[Tuple[int, int]]:
    """
    Metnin Kuran'da `match` kadar iyi (ham skor en cok `delta` kotu) oturdugu butun yerler, match'in kendisi dahil:
    [(ilk kelime, son kelime)], mushaf sirasiyla. `limit`'ten coksa [] (ifade ozel degil).

    Capa: eslesen parcanin, metinde de gecen en seyrek kelimesi. Capanin gectigi her yerde ayni uzunlukta pencere (±1 kelime)
    olculur. Kotlin: Aligner.tiedPlaces.
    """
    tokens = strip_bismillah_prefix([t for t in (normalize_arabic(t) for t in transcription.split()) if t])
    if not tokens:
        return []
    query = " ".join(tokens)
    qset = set(tokens)
    words = corpus.normalized_tokens
    pos = word_positions(corpus)
    st, length = match.start_word_idx, match.end_word_idx - match.start_word_idx + 1
    anchor = None
    for i in range(st, match.end_word_idx + 1):
        if any(p in qset for p in words[i].split(" ")) and (anchor is None or len(pos[words[i]]) < len(pos[words[anchor]])):
            anchor = i
    if anchor is None:
        return []
    out: List[Tuple[int, int, float]] = []
    for p in pos[words[anchor]]:
        best = None
        for ln in (length - 1, length, length + 1):
            for d in (-1, 0, 1):
                b = p - (anchor - st) + d
                if ln < 1 or b < 0 or b + ln > len(words):
                    continue
                window = " ".join(words[b:b + ln])
                raw = 0.6 * fuzz.partial_ratio(query, window) + 0.4 * fuzz.token_sort_ratio(query, window)
                if best is None or raw > best[2] + 1e-9:
                    best = (b, b + ln - 1, raw)
        if best is None or best[2] < match.score - delta:
            continue
        if out and best[0] <= out[-1][1]:       # ayni yer (capa kelimesi pencerede iki kez)
            if best[2] > out[-1][2] + 1e-9:
                out[-1] = best
        else:
            out.append(best)
    return [] if len(out) > limit else [(b, e) for b, e, _ in out]

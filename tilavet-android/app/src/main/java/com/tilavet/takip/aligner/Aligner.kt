package com.tilavet.takip.aligner

import android.util.Log

/**
 * Kuran metni hizalama — aligner.py align_transcription Kotlin port'u: ayni aday kurali, ayni tarama sirasi, ayni sonuc.
 *
 * Hiz: her pencerenin skorunun ust siniri tek bir bit-parallel LCS taramasiyla bulunur (Fuzzy.LcsScanner, string
 * uretmeden); sinir en iyi skoru gecemiyorsa partial_ratio / token_sort_ratio hic hesaplanmaz. Sonuc tam taramayla birebir.
 */
class Aligner(private val index: QuranIndex) {

    /** Runtime'da degistirilebilen pencere genisligi. Default 2 (production hizi icin). */
    @Volatile
    var defaultWindowSlack: Int = 2

    /**
     * Son hizalamalarin onbellegi (saf fonksiyon: ayni metin + pencere + ayar → ayni sonuc). Bir parcada ayni metin
     * birden cok kez hizalanabiliyor (tum Kuran / ikinci yer / gecis aramasi); JVM test kapisinda (tests/jvm) ayni
     * parca metinleri bilesik senaryolarda tekrar ediyor → buyuk tutulur. 0 = kapali.
     */
    var cacheSize: Int = 32
    private val cache = object : LinkedHashMap<String, AlignmentMatch?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AlignmentMatch?>?): Boolean =
            size > cacheSize
    }

    companion object {
        private const val TAG = "Aligner"

        const val DEFAULT_WINDOW_SLACK = 5
        const val DEFAULT_MIN_SCORE_THRESHOLD = 40.0
        const val EARLY_EXIT_SCORE = 98.0  // Python ile birebir
        const val PARTIAL_WEIGHT = 0.6
        const val SORT_WEIGHT = 0.4
        /** Ust sinir elemesinde kayan nokta payi. */
        private const val BOUND_EPS = 1e-6
        /** Alt sinir icin once olculen pencere sayisi. */
        private const val TOP_BOUNDS = 40

        private val WHITESPACE = Regex("\\s+")
        private val BISMILLAH_TOKENS = setOf("بسم", "الله", "الرحمن", "الرحيم")
    }

    /**
     * @param excludeRange bu kelime araligina degen pencereler atlanir — "en iyi eslesmenin disindaki en iyi ikinci
     *        yer" (StateMachine.UNIQUE_LOCK_*, fark payi ile tek parcada kilit). aligner.py exclude_range ile birebir.
     */
    fun align(
        transcription: String,
        preferredRange: IntRange? = null,
        windowSlack: Int = -1,  // -1 = auto (5, Python default)
        minScoreThreshold: Double = DEFAULT_MIN_SCORE_THRESHOLD,
        excludeRange: IntRange? = null,
    ): AlignmentMatch? {
        // Auto windowSlack: defaultWindowSlack (instance field, runtime'da degisir)
        val effectiveWindowSlack = if (windowSlack >= 0) windowSlack else defaultWindowSlack
        if (cacheSize <= 0) {
            return alignUncached(transcription, preferredRange, effectiveWindowSlack, minScoreThreshold, excludeRange)
        }
        val key = "$transcription|$preferredRange|$effectiveWindowSlack|$minScoreThreshold|$excludeRange"
        synchronized(cache) {
            if (cache.containsKey(key)) return cache[key]
        }
        val r = alignUncached(transcription, preferredRange, effectiveWindowSlack, minScoreThreshold, excludeRange)
        synchronized(cache) { cache[key] = r }
        return r
    }

    /** Son metnin trigram sayaclari: ayni parca farkli pencerelerde (kilit penceresi, Fatiha, tum Kuran, izler) hizalaniyor. */
    @Volatile
    private var lastHits: Pair<String, IntArray>? = null

    private fun trigramHits(joined: String, tokens: List<String>): IntArray {
        lastHits?.let { if (it.first == joined) return it.second }
        return index.trigramHits(tokens).also { lastHits = joined to it }
    }

    private fun alignUncached(
        transcription: String,
        preferredRange: IntRange?,
        effectiveWindowSlack: Int,
        minScoreThreshold: Double,
        excludeRange: IntRange?,
    ): AlignmentMatch? {
        val tStart = System.nanoTime()

        // 1. Tokenize ve normalize
        val recitedTokens = transcription.split(WHITESPACE)
            .map { Normalizer.normalize(it) }
            .filter { it.isNotEmpty() }

        if (recitedTokens.isEmpty()) return null

        // 2. Sadece besmele ise eşleşme yok
        if (isBismillahOnly(recitedTokens)) return null

        // 3. Başlangıçta besmele varsa atla
        val processedTokens = stripBismillahPrefix(recitedTokens)
        if (processedTokens.isEmpty()) return null

        val recitedJoined = processedTokens.joinToString(" ")
        val n = processedTokens.size
        val corpusSize = index.wordCount

        // 4. Aday pozisyonları bul (Python find_candidate_positions ile birebir): her kelimede en az max(2, n/2) farkli
        // sorgu trigrami; hic yoksa 1. Eskiden adaylar 3000'i asinca esik yukseltiliyordu (telefonda saf DP cok yavasti) →
        // sik kelimeli metinlerde dogru yer hic denenmiyordu: yatsi 01.01 "إن الله يعلم ما في السماوات وما في" 5:97 / 58:7
        // (87.3) yerine 49:16 (83.7). Ust sinir elemesi (asagida) sayesinde artik gerek yok.
        val lo = maxOf(0, preferredRange?.first ?: 0)
        val hi = minOf(corpusSize - 1, preferredRange?.last ?: (corpusSize - 1))
        if (hi < lo) return null
        val hits = trigramHits(recitedJoined, processedTokens)
        val desiredHits = maxOf(2, n / 2)
        var minHits = desiredHits
        if ((lo..hi).none { hits[it] >= minHits }) minHits = 1

        // 5. ±2 genisleme — trigram tam baslangic kelimesini yakalamayabilir
        val isStart = BooleanArray(hi - lo + 1)
        var candidateCount = 0
        for (p in lo..hi) {
            if (hits[p] < minHits) continue
            for (s in maxOf(lo, p - 2)..minOf(hi, p + 2)) {
                if (isStart[s - lo] || (excludeRange != null && s in excludeRange)) continue
                isStart[s - lo] = true
                candidateCount++
            }
        }
        if (candidateCount == 0) return null
        val starts = IntArray(candidateCount)
        var c = 0
        for (s in lo..hi) if (isStart[s - lo]) starts[c++] = s

        // 6. Ust sinir: LCS(metin, pencere) tek gecişte (bit-parallel, string uretmeden; ayni baslangicin tum pencere
        // boylari ayni taramada). partial_ratio hicbir alt pencerede 200·L / (m + L)'yi gecemez (m: kisa metnin boyu, L: tum
        // pencereyle LCS), token_sort_ratio en fazla 100 → bu sinir en iyi skoru gecemiyorsa pencere hic olculmez. Sonuc
        // tam tarama (aligner.py) ile birebir ayni.
        val minWindow = maxOf(1, n - effectiveWindowSlack)
        val sizes = n + effectiveWindowSlack - minWindow + 1
        val text = index.corpusText
        val bounds = DoubleArray(candidateCount * sizes) { -1.0 }   // pencere yok / aralik disi: -1
        val scanner = Fuzzy.LcsScanner(recitedJoined)
        for (k in 0 until candidateCount) {
            val i = starts[k]
            scanner.reset()
            var from = text.offsets[i]
            for (z in 0 until sizes) {
                val end = i + minWindow + z - 1          // pencerenin son kelimesi
                if (end > hi) break
                if (excludeRange != null && i <= excludeRange.last && end >= excludeRange.first) break
                val to = text.offsets[end + 1] - 1       // son bosluk haric
                scanner.feed(text.chars, from, to)
                from = to
                val l = scanner.lcs()
                val m = minOf(recitedJoined.length, to - text.offsets[i])
                bounds[k * sizes + z] = PARTIAL_WEIGHT * (200.0 * l / (m + l)) + BOUND_EPS
            }
        }

        // 7. Alt sinir: siniri en yuksek birkac pencerenin gercek skoru (EARLY_EXIT_SCORE ile sinirli — ilk >= 98 pencere sirayla
        // bulunmali)
        var floor = -1.0
        for (b in topBounds(bounds)) {
            val k = b / sizes
            val win = text.window(starts[k], minWindow + b % sizes)
            val raw = PARTIAL_WEIGHT * Fuzzy.partialRatio(recitedJoined, win) + SORT_WEIGHT * Fuzzy.tokenSortRatio(recitedJoined, win)
            if (raw > floor) floor = raw
        }
        floor = minOf(floor, EARLY_EXIT_SCORE)

        // 8. Python sirasiyla (pencere boyu, baslangic) — esitlikte ilk, >= 98'de hemen
        var bestScore = -1.0
        var bestStart = 0
        var bestEnd = 0
        var measured = 0
        search@ for (z in 0 until sizes) {
            for (k in 0 until candidateCount) {
                val b = bounds[k * sizes + z]
                if (b < 0.0) continue
                val ub = b + SORT_WEIGHT * 100.0
                if (ub < floor || ub <= bestScore) continue
                val win = text.window(starts[k], minWindow + z)
                val sorted = Fuzzy.tokenSortRatio(recitedJoined, win)
                val ub2 = b + SORT_WEIGHT * sorted
                if (ub2 < floor || ub2 <= bestScore) continue
                measured++
                val rawScore = PARTIAL_WEIGHT * Fuzzy.partialRatio(recitedJoined, win) + SORT_WEIGHT * sorted
                if (rawScore > bestScore) {
                    bestScore = rawScore
                    bestStart = starts[k]
                    bestEnd = starts[k] + minWindow + z - 1
                    if (rawScore >= EARLY_EXIT_SCORE) break@search
                }
            }
        }

        val ms = (System.nanoTime() - tStart) / 1_000_000L
        Log.d(TAG, "align ${ms}ms: n=$n, baslangic=$candidateCount, olculen=$measured, best=$bestScore @ $bestStart-$bestEnd")

        if (bestScore < minScoreThreshold) return null

        return AlignmentMatch(bestStart, bestEnd, bestScore, transcription)
    }

    /**
     * Metnin Kuran'da [match] kadar iyi (ham skor en cok [delta] kotu) oturdugu butun yerler, match'in kendisi dahil; kelime
     * araliklari, mushaf sirasiyla. [limit]'ten coksa bos (ifade ozel degil). Capa: eslesen parcanin, metinde de gecen en seyrek
     * kelimesi; gectigi her yerde ayni uzunlukta pencere (±1 kelime) olculur. scripts/tied_places.py ile birebir.
     */
    fun tiedPlaces(transcription: String, match: AlignmentMatch, delta: Double, limit: Int): List<IntRange> {
        val tokens = stripBismillahPrefix(
            transcription.trim().split(WHITESPACE).map { Normalizer.normalize(it) }.filter { it.isNotEmpty() },
        )
        if (tokens.isEmpty()) return emptyList()
        val query = tokens.joinToString(" ")
        val qset = tokens.toHashSet()
        val pos = index.wordPositions
        val text = index.corpusText
        val st = match.startWordIdx
        val length = match.endWordIdx - st + 1
        var anchor = -1
        var places = IntArray(0)
        for (i in st..match.endWordIdx) {
            val w = index.getNormalized(i)
            if (w.split(' ').none { it in qset }) continue
            val p = pos[w] ?: continue
            if (anchor < 0 || p.size < places.size) {
                anchor = i
                places = p
            }
        }
        if (anchor < 0) return emptyList()
        val out = ArrayList<IntRange>()
        var lastScore = 0.0
        for (p in places) {
            var bestRange: IntRange? = null
            var best = 0.0
            for (ln in length - 1..length + 1) for (d in -1..1) {
                val b = p - (anchor - st) + d
                if (ln < 1 || b < 0 || b + ln > index.wordCount) continue
                val win = text.window(b, ln)
                val raw = PARTIAL_WEIGHT * Fuzzy.partialRatio(query, win) + SORT_WEIGHT * Fuzzy.tokenSortRatio(query, win)
                if (bestRange == null || raw > best + 1e-9) {
                    bestRange = b..(b + ln - 1)
                    best = raw
                }
            }
            if (bestRange == null || best < match.score - delta) continue
            if (out.isNotEmpty() && bestRange.first <= out.last().last) {   // ayni yer (capa kelimesi pencerede iki kez)
                if (best > lastScore + 1e-9) {
                    out[out.size - 1] = bestRange
                    lastScore = best
                }
            } else {
                out.add(bestRange)
                lastScore = best
            }
        }
        return if (out.size > limit) emptyList() else out
    }

    /** Siniri en yuksek [TOP_BOUNDS] pencerenin indeksleri (sirasiz). */
    private fun topBounds(bounds: DoubleArray): List<Int> {
        val heap = java.util.PriorityQueue<Int>(TOP_BOUNDS + 1, compareBy { bounds[it] })
        for (i in bounds.indices) {
            if (bounds[i] < 0.0) continue
            if (heap.size < TOP_BOUNDS) heap.add(i)
            else if (bounds[i] > bounds[heap.peek()!!]) {
                heap.poll()
                heap.add(i)
            }
        }
        return heap.toList()
    }

    /**
     * aligner.py is_bismillah_only ile birebir. Basta tam besmele varsa karar, besmeleden sonra
     * kalan kelime sayisina gore verilir ("بسم الله الرحمن الرحيم قل هو الله" sure basi artik
     * reddedilmiyor — eskiden الله de besmele sayildigi icin 5/7 oranla reddediliyordu).
     */
    private fun isBismillahOnly(normalizedTokens: List<String>): Boolean {
        if (normalizedTokens.isEmpty()) return false
        val rest = stripBismillahPrefix(normalizedTokens)
        if (rest.size < normalizedTokens.size) return rest.size < 2
        // Basta tam besmele yok (eksik/bozuk okunmus olabilir) → oran kurali
        var bismillahCount = 0
        for (t in normalizedTokens) {
            if (t in BISMILLAH_TOKENS) bismillahCount++
        }
        return bismillahCount >= 3 &&
                bismillahCount.toDouble() / normalizedTokens.size >= 0.6
    }

    private fun stripBismillahPrefix(normalizedTokens: List<String>): List<String> {
        if (normalizedTokens.size < 4) return normalizedTokens
        var bismillahInFirstFour = 0
        for (i in 0 until 4) {
            if (normalizedTokens[i] in BISMILLAH_TOKENS) bismillahInFirstFour++
        }
        return if (bismillahInFirstFour >= 3) {
            normalizedTokens.subList(4, normalizedTokens.size)
        } else {
            normalizedTokens
        }
    }

    fun formatMatch(match: AlignmentMatch?): String {
        if (match == null) return "(eşleşme yok)"
        val startWord = index.getWord(match.startWordIdx)
        val endWord = index.getWord(match.endWordIdx)
        val loc = if (startWord.surah == endWord.surah && startWord.ayah == endWord.ayah) {
            "Sure ${startWord.surah}:${startWord.ayah} (kelime ${startWord.wordIdxInAyah + 1}-${endWord.wordIdxInAyah + 1})"
        } else {
            "Sure ${startWord.surah}:${startWord.ayah} → ${endWord.surah}:${endWord.ayah}"
        }
        val sb = StringBuilder()
        for (i in match.startWordIdx..match.endWordIdx) {
            if (i > match.startWordIdx) sb.append(' ')
            sb.append(index.getWord(i).text)
        }
        return "$loc\n  ${sb}\n  (skor: ${"%.1f".format(match.score)}/100)"
    }
}

data class AlignmentMatch(
    val startWordIdx: Int,
    val endWordIdx: Int,
    val score: Double,
    val recitedText: String,
)

package com.tilavet.takip.recite

import java.util.Locale

/**
 * Calma sirasindaki bir oge: ayet ya da sure basinda okunan besmele ([ayah] = 0). Besmele dosyasi Fatiha 1:1'in
 * dosyasi (EveryAyah'ta surelerin 1. ayet dosyalarinda besmele yok; Fatiha'da 1:1 zaten besmele).
 */
data class ReciteItem(val surah: Int, val ayah: Int) {
    val isBasmala: Boolean get() = ayah == 0

    /** EveryAyah dosya adi (SSSAAA.mp3); besmele = 001001.mp3. */
    val fileName: String get() = if (isBasmala) BASMALA_FILE else fileOf(surah, ayah)

    /** MediaSession / MediaController arasinda oge kimligi: "sure:ayet" (besmele "sure:0"). */
    val mediaId: String get() = "$surah:$ayah"

    /**
     * Ayetten sonraki sayfa beklemesi ogesi (sessizlik; G2 SAYFALAMA: SAYFA SÜRESİ — sayfalar bitmeden sonraki ayete
     * gecilmesin, bkz. ReciteController.ensureHold): "sure:ayet#sayfa".
     */
    val holdMediaId: String get() = mediaId + HOLD_SUFFIX

    companion object {
        const val BASMALA_FILE = "001001.mp3"
        const val HOLD_SUFFIX = "#sayfa"

        fun isHoldId(id: String?): Boolean = id != null && id.endsWith(HOLD_SUFFIX)

        /** Ayet ya da onun sayfa beklemesi ogesi → ayet. */
        fun fromAnyMediaId(id: String?): ReciteItem? = fromMediaId(if (isHoldId(id)) id!!.removeSuffix(HOLD_SUFFIX) else id)

        fun fileOf(surah: Int, ayah: Int): String = String.format(Locale.ROOT, "%03d%03d.mp3", surah, ayah)

        /** [mediaId] → oge; bicim / aralik disi → null. */
        fun fromMediaId(id: String?): ReciteItem? {
            val parts = id?.split(':') ?: return null
            if (parts.size != 2) return null
            val s = parts[0].toIntOrNull() ?: return null
            val a = parts[1].toIntOrNull() ?: return null
            if (s !in 1..RecitePlan.SURAH_COUNT || a < 0 || a > RecitePlan.ayahCount(s)) return null
            if (a == 0 && !RecitePlan.hasBasmala(s)) return null
            return ReciteItem(s, a)
        }
    }
}

/**
 * Dinleme modunun calma plani: hangi ogeler hangi sirayla (sure sonuna kadar, sonra sonraki sure), indirme listeleri,
 * adresler. Android'siz — JVM'de test edilir (tests/jvm, recite; ayet sayilari quran.bin ile karsilastirilir).
 */
object RecitePlan {
    const val SURAH_COUNT = 114
    const val TOTAL_AYAHS = 6236

    /** Surelerin ayet sayilari (Hafs; [0] kullanilmaz). Toplam 6236. */
    private val AYAH_COUNTS = intArrayOf(
        0,
        7, 286, 200, 176, 120, 165, 206, 75, 129, 109,
        123, 111, 43, 52, 99, 128, 111, 110, 98, 135,
        112, 78, 118, 64, 77, 227, 93, 88, 69, 60,
        34, 30, 73, 54, 45, 83, 182, 88, 75, 85,
        54, 53, 89, 59, 37, 35, 38, 29, 18, 45,
        60, 49, 62, 55, 78, 96, 29, 22, 24, 13,
        14, 11, 11, 18, 12, 12, 30, 52, 52, 44,
        28, 28, 20, 56, 40, 31, 50, 40, 46, 42,
        29, 19, 36, 25, 22, 17, 19, 26, 30, 20,
        15, 21, 11, 8, 8, 19, 5, 8, 8, 11,
        11, 8, 3, 9, 5, 4, 7, 3, 6, 3,
        5, 4, 5, 6,
    )

    fun ayahCount(surah: Int): Int = if (surah in 1..SURAH_COUNT) AYAH_COUNTS[surah] else 0

    /** Sure basinda besmele okunur mu: Fatiha'da 1. ayet zaten besmele, Tevbe besmelesiz. */
    fun hasBasmala(surah: Int): Boolean = surah in 1..SURAH_COUNT && surah != 1 && surah != 9

    /** Gecerli bir ayet mi (besmele ogesi dahil). */
    fun isValid(item: ReciteItem): Boolean =
        item.surah in 1..SURAH_COUNT && (item.ayah in 1..ayahCount(item.surah) || (item.ayah == 0 && hasBasmala(item.surah)))

    /**
     * [surah] suresinde [fromAyah]'dan sure sonuna kadar ogeler. [fromAyah] 1 (ya da 0) ve [basmala] ise once besmele
     * (sure besmeleli ise). [fromAyah] 0: besmeleden baslar (besmelesiz surede 1. ayetten).
     */
    fun surahItems(surah: Int, fromAyah: Int = 1, basmala: Boolean = true): List<ReciteItem> {
        val n = ayahCount(surah)
        if (n == 0) return emptyList()
        val start = fromAyah.coerceIn(0, n)
        val out = ArrayList<ReciteItem>(n - start + 2)
        if (start <= 1 && basmala && hasBasmala(surah)) out.add(ReciteItem(surah, 0))
        for (a in maxOf(1, start)..n) out.add(ReciteItem(surah, a))
        return out
    }

    /** Sonraki sure (Nas'tan sonra yok). */
    fun nextSurah(surah: Int): Int? = if (surah in 1 until SURAH_COUNT) surah + 1 else null

    /**
     * Bir sonraki ayet (sure biterse sonraki surenin besmelesi / 1. ayeti); Kur'an sonunda null. Besmele ogesinden
     * sonra o surenin 1. ayeti.
     */
    fun next(item: ReciteItem, basmala: Boolean = true): ReciteItem? {
        if (item.ayah < ayahCount(item.surah)) return ReciteItem(item.surah, item.ayah + 1)
        val ns = nextSurah(item.surah) ?: return null
        return if (basmala && hasBasmala(ns)) ReciteItem(ns, 0) else ReciteItem(ns, 1)
    }

    /** Bir onceki oge (besmele dahil); Fatiha 1:1'den once null. */
    fun previous(item: ReciteItem, basmala: Boolean = true): ReciteItem? {
        if (item.ayah > 1) return ReciteItem(item.surah, item.ayah - 1)
        if (item.ayah == 1 && basmala && hasBasmala(item.surah)) return ReciteItem(item.surah, 0)
        val ps = item.surah - 1
        if (ps < 1) return null
        return ReciteItem(ps, ayahCount(ps))
    }

    /** Ayetin dosyasi indirilirken: besmele ogesi Fatiha 1:1'in dosyasi. */
    fun filesOf(items: List<ReciteItem>): List<String> = items.map { it.fileName }.distinct()

    /** Bir surenin indirilecek dosyalari: ayetler + (besmeleli surede) besmele dosyasi. */
    fun surahFiles(surah: Int): List<String> {
        val n = ayahCount(surah)
        val out = ArrayList<String>(n + 1)
        if (hasBasmala(surah)) out.add(ReciteItem.BASMALA_FILE)
        for (a in 1..n) out.add(ReciteItem.fileOf(surah, a))
        return out.distinct()
    }

    /** Tum Kur'an'in dosyalari (6236; besmele Fatiha 1:1'in dosyasi). */
    fun allFiles(): List<String> {
        val out = ArrayList<String>(TOTAL_AYAHS)
        for (s in 1..SURAH_COUNT) for (a in 1..ayahCount(s)) out.add(ReciteItem.fileOf(s, a))
        return out
    }

    /** Dosyanin internetteki adresi. */
    fun url(reciterId: String, fileName: String, baseUrl: String = Reciters.BASE_URL): String =
        "${baseUrl.trimEnd('/')}/$reciterId/$fileName"
}

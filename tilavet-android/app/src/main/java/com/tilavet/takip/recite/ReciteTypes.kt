package com.tilavet.takip.recite

import com.tilavet.takip.glasses.GlassesState
import kotlin.math.roundToInt

/**
 * Dinleme sayfasinda (ve G2 gozlukte) ne gosterilir: Arapca, meal ya da ikisi. Degerler Ayarlar → EKRANDA METİN'in
 * (data.TextMode) degerleriyle ayni; dinleme sayfasinin kendi ayari (Ayarlar → EKRANDA METİN ana ekran icin kalir).
 */
object ReciteDisplay {
    const val BOTH = "ar_tr"
    const val ARABIC = "ar"
    const val MEAL = "tr"
    val ALL = listOf(ARABIC, MEAL, BOTH)

    fun showArabic(mode: String) = mode != MEAL
    fun showMeal(mode: String) = mode != ARABIC

    /** Ekrandaki ad. */
    fun label(mode: String) = when (mode) {
        ARABIC -> "ARAPÇA"
        MEAL -> "MEAL"
        else -> "İKİSİ"
    }

    fun of(mode: String?): String = mode?.takeIf { it in ALL } ?: BOTH
}

/** Dinleme modunun oynatici durumu (ReciteController → MainViewModel → ekran / gozluk). */
data class ReciteUi(
    /** Dinleme sayfasi acik. */
    val open: Boolean = false,
    /** Oynatici servisine (PlaybackService) baglanildi. */
    val connected: Boolean = false,
    /** Calma listesi var (caliyor ya da duraklatildi) — sayfa kapali olsa da gozluk dinlenen ayeti gosterir. */
    val active: Boolean = false,
    val playing: Boolean = false,
    /** Ses internetten yukleniyor. */
    val buffering: Boolean = false,
    /** Calan ya da (calmiyorsa) secili oge. */
    val item: ReciteItem = ReciteItem(1, 1),
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** Calan oge telefondaki dosyadan (indirilmis). */
    val fromLocal: Boolean = false,
    /** Son hata ("İnternet yok — bu ayet indirilmemiş" gibi); null = yok. */
    val error: String? = null,
    /** Calan ogenin sonundaki ayet arasi bekleme (ms; [durationMs]'e dahil — bkz. ReciteGap). */
    val gapMs: Long = 0,
    /**
     * Ayetten sonraki sayfa beklemesi caliyor (G2 sayfalari bitmeden sonraki ayete gecilmesin — GlassesPaging): [item] biten
     * ayet, [positionMs] / [durationMs] onun (cubuk sonda), [holdPosMs] beklemedeki konum.
     */
    val holding: Boolean = false,
    val holdPosMs: Long = 0,
) {
    /** Ayetin sesinin suresi (bekleme haric). */
    val audioMs: Long get() = ReciteGap.audioMs(durationMs, gapMs)

    /** Ses bitti, ayet arasi / sayfa beklemesinde (ekranda / gozlukte biten ayet kalir). */
    val inGap: Boolean get() = active && (holding || ReciteGap.inGap(positionMs, durationMs, gapMs))

    /** Ayet baslayali gecen calma suresi (sayfa beklemesi dahil; duraklatinca durur) — gozlukte sureyle sayfalama. */
    val pageElapsedMs: Long get() = if (holding) durationMs + holdPosMs else positionMs
}

/**
 * Ayet arasi bekleme (Ayarlar → KUR'AN DİNLEME: AYET ARASI BEKLEME, 0-10 sn, 0.1 adim). Kullanici (20.12): "her ayet arasi
 * ornegin 1 saniye beklesin, meale yetisemiyorsa duraklamalar sayesinde okumasini yetistirsin". Oynatici serviste her ayetin
 * sesinin arkasina sessizlik eklenir (PlaybackService → GapMediaSourceFactory; ayni oge — ayet / mediaId degismez, bekleme
 * boyunca ekranda ve gozlukte biten ayet kalir, ekran kapaliyken de calisir). Bekleme her ogenin istegine yazilir
 * (RequestMetadata extras [EXTRA_GAP_MS]); ayar degisince siradaki ogeler yeni beklemeyle yeniden eklenir.
 */
object ReciteGap {
    const val EXTRA_GAP_MS = "tilavet.recite.gap_ms"
    /** Sayfa beklemesi ogesinin suresi (ReciteItem.holdMediaId; ses yok, sadece sessizlik). */
    const val EXTRA_HOLD_MS = "tilavet.recite.hold_ms"
    const val MAX_TENTHS = 100

    fun ms(tenths: Int): Long = tenths.coerceIn(0, MAX_TENTHS) * 100L

    /** Ayarlardaki deger: "KAPALI" / "1,5 sn". */
    fun label(tenths: Int): String {
        val t = tenths.coerceIn(0, MAX_TENTHS)
        return if (t == 0) "KAPALI" else "${t / 10},${t % 10} sn"
    }

    /** Oynaticinin ogesi = ses + bekleme: sesin suresi (sure henuz bilinmiyorsa / beklemeden kisaysa oldugu gibi). */
    fun audioMs(durationMs: Long, gapMs: Long): Long = if (gapMs > 0 && durationMs > gapMs) durationMs - gapMs else durationMs

    fun inGap(positionMs: Long, durationMs: Long, gapMs: Long): Boolean =
        gapMs > 0 && durationMs > gapMs && positionMs >= durationMs - gapMs
}

/** Kiraat indirme durumu (ReciteDownloadService). */
data class DownloadUi(
    val running: Boolean = false,
    val reciterId: String = "",
    /** "Bakara suresi", "Tüm kıraat", "Bakara: 255". */
    val what: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    val bytes: Long = 0,
    /** Bitis / hata mesaji (bir sure gosterilir). */
    val message: String? = null,
)

object ReciteGlasses {
    /**
     * Gozlukteki ilerleme (uzun mealde / Arapcada sayfa secimi): 1/20 adimla — her 250 ms'de yeni durum gitmesin.
     * [durationMs] oynaticinin ogesi (ses + [gapMs] bekleme). [spreadGap] (meal gorunuyor): bekleme sayfalara paylasilir —
     * ilerleme ses + bekleme uzerinden, her meal sayfasi esit okuma suresi alir; Arapca tek basina: sesle birlikte (son sayfa
     * beklemede kalir).
     */
    fun progress(positionMs: Long, durationMs: Long, gapMs: Long = 0, spreadGap: Boolean = false): Double {
        val total = if (spreadGap) durationMs else ReciteGap.audioMs(durationMs, gapMs)
        if (total <= 0 || positionMs <= 0) return 0.0
        val p = (positionMs.toDouble() / total).coerceIn(0.0, 1.0)
        return (p * 20).roundToInt() / 20.0
    }

    /**
     * Dinleme modunda gozluk durumu: [base] (Ayarlar → G2 ayarlari: yazi boyutu, font, ust bilgi...) + dinlenen ayet.
     * [display]: Arapca → eklentide tam ekran Arapca (arabicOnly), meal → meal (buyuk yazi / gozluk yazisi ayardan),
     * ikisi → Arapca bandi + meal. Besmele ogesinde ayet 0 (eklenti basligi "Bakara · Besmele").
     */
    fun state(
        base: GlassesState,
        item: ReciteItem,
        surahName: String,
        surahAyahCount: Int,
        meal: String,
        arabic: String,
        display: String,
        playing: Boolean,
        progress: Double,
    ): GlassesState {
        val showArabic = ReciteDisplay.showArabic(display)
        val showMeal = ReciteDisplay.showMeal(display)
        return base.copy(
            listening = true,
            sim = false,
            status = if (playing) "Kur'an dinleniyor" else "Duraklatıldı",
            surah = item.surah,
            ayah = item.ayah,
            surahName = surahName,
            surahAyahCount = surahAyahCount,
            tentative = false,
            progress = progress,
            meal = if (showMeal) meal else "",
            arabic = if (showArabic) arabic else "",
            showArabic = showArabic,
            arabicOnly = showArabic && !showMeal,
            blank = false,
            rakat = "",
            noteTitle = "",
            noteReading = "",
            noteTurkish = "",
        )
    }
}

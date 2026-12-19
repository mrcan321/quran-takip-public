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
)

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
    /** Gozlukteki ilerleme (uzun mealde / Arapcada sayfa secimi): 1/20 adimla — her 250 ms'de yeni durum gitmesin. */
    fun progress(positionMs: Long, durationMs: Long): Double {
        if (durationMs <= 0 || positionMs <= 0) return 0.0
        val p = (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0)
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

package com.tilavet.takip.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.tilavet.takip.audio.TextHold
import com.tilavet.takip.glasses.GlassesPaging
import com.tilavet.takip.glasses.GlassesState
import com.tilavet.takip.recite.RecitePlan
import com.tilavet.takip.recite.ReciteDisplay
import com.tilavet.takip.recite.ReciteGap
import com.tilavet.takip.recite.Reciters
import com.tilavet.takip.report.ReportHtml
import com.tilavet.takip.ui.theme.AppTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "tilavet_settings")

/**
 * Ayarlar → EKRANDA METİN: ayet satirlarinda ne gosterilir (kullanici 04.11: yatay ekranda Arapca ve Turkce ayni anda
 * sigmayabilir). Sadece telefon ekrani; G2 gozluk ve rapor kendi ayarlarinda.
 */
object TextMode {
    const val BOTH = "ar_tr"
    const val ARABIC = "ar"
    const val TURKISH = "tr"
    val ALL = listOf(BOTH, ARABIC, TURKISH)

    fun showArabic(mode: String) = mode != TURKISH
    fun showMeal(mode: String) = mode != ARABIC
}

data class AppSettings(
    val theme: AppTheme = AppTheme.DEFAULT,
    val arabicSize: Int = 26,
    val mealSize: Int = 21,
    // Ayarlar → EKRANDA METİN (TextMode) ve EKRANA SIĞDIR: okunan ayet sigmazsa Arapca + meal puntosu ayni oranda kuculur
    // (ui/components/MushafView.rememberFitScale) — ayetin tamami kaydirmadan okunur
    val textMode: String = TextMode.BOTH,
    val fitToScreen: Boolean = false,
    // Ayarlar → MEAL: secili meal (data/MealCatalog, scripts/build_meals.py; varsayilan Ali Bulac)
    val mealId: String = MealCatalog.DEFAULT_ID,
    val motion: Float = 1f,        // 0, 0.5, 1
    val idleOpacity: Int = 42,     // 0-80
    // Takip ayni surede birden fazla ayet ileri atlayinca (ör. 1:2 → 1:5) aradaki her ayetin ekranda
    // kalma suresi, 0.1 sn biriminde (0-20 → 0-2 sn; 0 = kapali, dogrudan atlar)
    val skippedAyahTenths: Int = 5,
    // Even Realities G2 gozluk koprusu (127.0.0.1:18765, bkz. glasses/GlassesBridge) ve gozlukte Arapca goruntu
    val glassesEnabled: Boolean = false,
    val glassesArabic: Boolean = false,
    // Gozlukte sadece meal, mumkun oldugunca buyuk yazi (eklenti cizer); false = gozluk fontu (baslik + 9 satir)
    val glassesBigText: Boolean = true,
    // Buyuk yazida en kucuk punto (px, 30-80): kisa metin daha buyuk cizilir, sigmayan meal sayfalara bolunur
    val glassesTextPx: Int = GlassesState.DEFAULT_TEXT_PX,
    // Gozlukte ustte sure / ayet adi + rekat (gozlugun kendi yazisiyla, aninda degisir) — butun yazi duzenlerinde
    val glassesBigHeader: Boolean = true,
    // Ust bilgi yuzunden buyuk yazi kuculecekse / sayfa artacaksa o ekranda ust bilgi yok (GlassesState.headerAutoHide)
    val glassesHeaderAutoHide: Boolean = false,
    // Ust bilgide rekat / durus gizli: sadece "Sure: ayet"
    val glassesHideRakat: Boolean = false,
    // Buyuk yazida sabit punto (glassesTextPx): kisa metin buyutulmez, uzun meal kucultulmez — sayfalara bolunur
    val glassesFixedSize: Boolean = false,
    // Buyuk yazinin fontu + kalinligi (sadece gozluk; GlassesState.FONTS / WEIGHTS)
    val glassesFont: String = GlassesState.DEFAULT_FONT,
    val glassesFontWeight: Int = GlassesState.DEFAULT_WEIGHT,
    // Buyuk yazida uzun meal sayfalanmaz, punto gerektigi kadar kuculur (GlassesState.onePage)
    val glassesOnePage: Boolean = false,
    // Tek ekranda en kucuk punto (px, 12-40): bunda da sigmayan meal sayfalanir
    val glassesOnePageMinPx: Int = GlassesState.DEFAULT_ONE_PAGE_PX,
    // Ayarlar → G2 SAYFALAMA: SAYFA SÜRESİ — uzun ayet sayfalaninca her sayfa bu kadar gozlukte (0.1 sn birimi, 0-100 = 0-10 sn;
    // 0 = kapali: sayfa imamin / sesin ilerlemesiyle). Namazda ve Kur'an dinlerken (bkz. glasses/GlassesPaging)
    val glassesPageTenths: Int = 0,
    // Ses kesilince (bos gozluk ekrani) ustteki rekat / durus satirini da gizle (GlassesState.blankHeader = !bu);
    // varsayilan gizli (kullanici: "ekran bos kaldiginda ust bilgi durmasin")
    val glassesHideBlankHeader: Boolean = true,
    // Gozlukte "Dinleme kapalı" / "Dinleniyor" gibi durum yazilari yerine bos ekran (GlassesState.hideStatus)
    val glassesHideStatus: Boolean = false,
    // Gozlukte mealin basinda / sonunda ayet adi ("Bakara: 33"): GlassesState.MEAL_LABELS ("off" / "start" / "end")
    val glassesMealLabel: String = GlassesState.MEAL_LABEL_OFF,
    // Ayet adi satir / sayfa ekleyecekse de ekle (KAPALI: o zaman eklenmez)
    val glassesMealLabelGrow: Boolean = false,
    // Ses kesildikten sonra okunan ayet metni bu kadar (onda bir sn, 0-100) ekranda kalir — bkz. audio/TextHold
    val textHoldTenths: Int = TextHold.DEFAULT_TENTHS,
    // Ayarlar → MUTE ON RECORDING: mikrofonla dinlerken telefon sessizde (bitince eski haline) — bkz. util/PhoneControl
    val muteOnRecording: Boolean = false,
    // Ayarlar → NAMAZ BİTİNCE DİNLEMEYİ DURDUR: selamdan sonra namaz sonu duasi karti kapaninca mikrofon durur
    // (MainViewModel.autoStopAfterNamaz; kullanici 30.10)
    val autoStopAfterNamaz: Boolean = true,
    // Ayarlar → RAPORDAKİ NAMAZ SAYISI: 📄 raporu en son kac namazi gosterir (1-7; ReportHtml.lastNamaz)
    val reportNamazCount: Int = ReportHtml.DEFAULT_NAMAZ,
    // 📤 Kayitlari paylas: kullanicinin bir kez sectigi Download/Tilavet Takip klasoru (SAF agaci; "" = secilmedi) —
    // uygulama yeniden kurulunca eski kayitlar MediaStore'da gorunmuyor (util/RecordingCatalog)
    val recordingsFolder: String = "",
    // Ayarlar → GELİŞMİŞ TEST MODU: ust barda 🔬 ASR testi (varsayilan gizli)
    val advancedTestMode: Boolean = false,
    // === KUR'AN DİNLEME MODU (recite/) ===
    // Secili kari (EveryAyah klasoru, Reciters), sayfadaki / gozlukteki gorunum (ReciteDisplay: Arapca / meal / ikisi),
    // en son dinlenen / secilen ayet (sayfa acilinca oradan devam; besmele = 0)
    val reciteReciter: String = Reciters.DEFAULT_ID,
    val reciteDisplay: String = ReciteDisplay.BOTH,
    val reciteSurah: Int = 1,
    val reciteAyah: Int = 1,
    // Ayarlar → AYET ARASI BEKLEME: her ayetin sesinden sonra bu kadar sessizlik (0.1 sn birimi, 0-100 = 0-10 sn; 0 = kapali).
    // Kullanici: meale yetisemeyen okuma icin (bkz. ReciteGap)
    val reciteGapTenths: Int = 0,
    // === TUNER (debug) ===
    val minConfidence: Int = 55,           // 0-100, normal match esik (kilitli iken); 27.10 ayar denemesi 50 → 55
    val minConfidenceFirstLock: Int = 70,  // 0-100, ilk kilit / kilit-terk esik
    val windowSlack: Int = 2,              // 0-5, aligner pencere genisligi (yukseldikce yavas)
    val asrDecoder: String = "RNNT",       // "RNNT" | "CTC" — AsrDecoder.fromKey
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        // APK #30: yeni varsayilan tema (Zumrut) eski kurulumlarda da bir kere gelsin diye yeni anahtar —
        // eski "theme" anahtari (secilmis eski tema) okunmuyor; kullanici ayarlardan istedigi temaya donebilir.
        val THEME = stringPreferencesKey("theme_v2")
        val ARABIC_SIZE = intPreferencesKey("arabic_size")
        val MEAL_SIZE = intPreferencesKey("meal_size")
        val TEXT_MODE = stringPreferencesKey("text_mode")
        val FIT_TO_SCREEN = booleanPreferencesKey("fit_to_screen")
        val MEAL_ID = stringPreferencesKey("meal_id")
        val MOTION = floatPreferencesKey("motion")
        val IDLE_OPACITY = intPreferencesKey("idle_opacity")
        val SKIPPED_AYAH_TENTHS = intPreferencesKey("skipped_ayah_tenths")
        val GLASSES_ENABLED = booleanPreferencesKey("glasses_enabled")
        val GLASSES_ARABIC = booleanPreferencesKey("glasses_arabic")
        val GLASSES_BIG_TEXT = booleanPreferencesKey("glasses_big_text")
        val GLASSES_TEXT_PX = intPreferencesKey("glasses_text_px")
        val GLASSES_BIG_HEADER = booleanPreferencesKey("glasses_big_header")
        val GLASSES_HEADER_AUTO_HIDE = booleanPreferencesKey("glasses_header_auto_hide")
        val GLASSES_FIXED_SIZE = booleanPreferencesKey("glasses_fixed_size")
        val GLASSES_FONT = stringPreferencesKey("glasses_font")
        val GLASSES_FONT_WEIGHT = intPreferencesKey("glasses_font_weight")
        val GLASSES_HIDE_RAKAT = booleanPreferencesKey("glasses_hide_rakat")
        val GLASSES_ONE_PAGE = booleanPreferencesKey("glasses_one_page")
        val GLASSES_ONE_PAGE_MIN_PX = intPreferencesKey("glasses_one_page_min_px")
        val GLASSES_PAGE_TENTHS = intPreferencesKey("glasses_page_tenths")
        val GLASSES_HIDE_BLANK_HEADER = booleanPreferencesKey("glasses_hide_blank_header")
        val GLASSES_HIDE_STATUS = booleanPreferencesKey("glasses_hide_status")
        val GLASSES_MEAL_LABEL = stringPreferencesKey("glasses_meal_label")
        val GLASSES_MEAL_LABEL_GROW = booleanPreferencesKey("glasses_meal_label_grow")
        val TEXT_HOLD_TENTHS = intPreferencesKey("text_hold_tenths")
        val MUTE_ON_RECORDING = booleanPreferencesKey("mute_on_recording")
        val REPORT_NAMAZ_COUNT = intPreferencesKey("report_namaz_count")
        val AUTO_STOP_AFTER_NAMAZ = booleanPreferencesKey("auto_stop_after_namaz")
        val RECORDINGS_FOLDER = stringPreferencesKey("recordings_folder")
        val ADVANCED_TEST_MODE = booleanPreferencesKey("advanced_test_mode")
        // _v2: eski kurulumlarda kayitli 50 bir kez birakilsin, yeni varsayilan (55) gelsin (theme_v2 gibi)
        val MIN_CONFIDENCE = intPreferencesKey("min_confidence_v2")
        val MIN_CONFIDENCE_FIRST_LOCK = intPreferencesKey("min_confidence_first_lock")
        val WINDOW_SLACK = intPreferencesKey("window_slack")
        val ASR_DECODER = stringPreferencesKey("asr_decoder")
        val RECITE_RECITER = stringPreferencesKey("recite_reciter")
        val RECITE_DISPLAY = stringPreferencesKey("recite_display")
        val RECITE_SURAH = intPreferencesKey("recite_surah")
        val RECITE_AYAH = intPreferencesKey("recite_ayah")
        val RECITE_GAP_TENTHS = intPreferencesKey("recite_gap_tenths")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            theme = AppTheme.fromKey(prefs[Keys.THEME]),
            arabicSize = prefs[Keys.ARABIC_SIZE] ?: 26,
            mealSize = prefs[Keys.MEAL_SIZE] ?: 21,
            textMode = prefs[Keys.TEXT_MODE]?.takeIf { it in TextMode.ALL } ?: TextMode.BOTH,
            fitToScreen = prefs[Keys.FIT_TO_SCREEN] ?: false,
            mealId = prefs[Keys.MEAL_ID] ?: MealCatalog.DEFAULT_ID,
            motion = prefs[Keys.MOTION] ?: 1f,
            idleOpacity = prefs[Keys.IDLE_OPACITY] ?: 42,
            skippedAyahTenths = prefs[Keys.SKIPPED_AYAH_TENTHS] ?: 5,
            glassesEnabled = prefs[Keys.GLASSES_ENABLED] ?: false,
            glassesArabic = prefs[Keys.GLASSES_ARABIC] ?: false,
            glassesBigText = prefs[Keys.GLASSES_BIG_TEXT] ?: true,
            glassesTextPx = prefs[Keys.GLASSES_TEXT_PX] ?: GlassesState.DEFAULT_TEXT_PX,
            glassesBigHeader = prefs[Keys.GLASSES_BIG_HEADER] ?: true,
            glassesHeaderAutoHide = prefs[Keys.GLASSES_HEADER_AUTO_HIDE] ?: false,
            glassesFixedSize = prefs[Keys.GLASSES_FIXED_SIZE] ?: false,
            glassesFont = prefs[Keys.GLASSES_FONT]?.takeIf { it in GlassesState.FONTS } ?: GlassesState.DEFAULT_FONT,
            glassesFontWeight = prefs[Keys.GLASSES_FONT_WEIGHT]?.takeIf { it in GlassesState.WEIGHTS }
                ?: GlassesState.DEFAULT_WEIGHT,
            glassesHideRakat = prefs[Keys.GLASSES_HIDE_RAKAT] ?: false,
            glassesOnePage = prefs[Keys.GLASSES_ONE_PAGE] ?: false,
            glassesOnePageMinPx = prefs[Keys.GLASSES_ONE_PAGE_MIN_PX] ?: GlassesState.DEFAULT_ONE_PAGE_PX,
            glassesPageTenths = (prefs[Keys.GLASSES_PAGE_TENTHS] ?: 0).coerceIn(0, GlassesPaging.MAX_TENTHS),
            glassesHideBlankHeader = prefs[Keys.GLASSES_HIDE_BLANK_HEADER] ?: true,
            glassesHideStatus = prefs[Keys.GLASSES_HIDE_STATUS] ?: false,
            glassesMealLabel = prefs[Keys.GLASSES_MEAL_LABEL]?.takeIf { it in GlassesState.MEAL_LABELS }
                ?: GlassesState.MEAL_LABEL_OFF,
            glassesMealLabelGrow = prefs[Keys.GLASSES_MEAL_LABEL_GROW] ?: false,
            textHoldTenths = prefs[Keys.TEXT_HOLD_TENTHS] ?: TextHold.DEFAULT_TENTHS,
            muteOnRecording = prefs[Keys.MUTE_ON_RECORDING] ?: false,
            reportNamazCount = (prefs[Keys.REPORT_NAMAZ_COUNT] ?: ReportHtml.DEFAULT_NAMAZ)
                .coerceIn(ReportHtml.MIN_NAMAZ, ReportHtml.MAX_NAMAZ),
            advancedTestMode = prefs[Keys.ADVANCED_TEST_MODE] ?: false,
            autoStopAfterNamaz = prefs[Keys.AUTO_STOP_AFTER_NAMAZ] ?: true,
            recordingsFolder = prefs[Keys.RECORDINGS_FOLDER] ?: "",
            minConfidence = prefs[Keys.MIN_CONFIDENCE] ?: 55,
            minConfidenceFirstLock = prefs[Keys.MIN_CONFIDENCE_FIRST_LOCK] ?: 70,
            windowSlack = prefs[Keys.WINDOW_SLACK] ?: 2,
            asrDecoder = prefs[Keys.ASR_DECODER] ?: "RNNT",
            reciteReciter = Reciters.byId(prefs[Keys.RECITE_RECITER]).id,
            reciteDisplay = ReciteDisplay.of(prefs[Keys.RECITE_DISPLAY]),
            reciteSurah = (prefs[Keys.RECITE_SURAH] ?: 1).coerceIn(1, RecitePlan.SURAH_COUNT),
            reciteAyah = (prefs[Keys.RECITE_AYAH] ?: 1).let { a ->
                val s = (prefs[Keys.RECITE_SURAH] ?: 1).coerceIn(1, RecitePlan.SURAH_COUNT)
                a.coerceIn(if (RecitePlan.hasBasmala(s)) 0 else 1, RecitePlan.ayahCount(s))
            },
            reciteGapTenths = (prefs[Keys.RECITE_GAP_TENTHS] ?: 0).coerceIn(0, ReciteGap.MAX_TENTHS),
        )
    }

    suspend fun setTheme(theme: AppTheme) {
        context.dataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setArabicSize(size: Int) {
        context.dataStore.edit { it[Keys.ARABIC_SIZE] = size }
    }

    suspend fun setMealSize(size: Int) {
        context.dataStore.edit { it[Keys.MEAL_SIZE] = size }
    }

    suspend fun setTextMode(mode: String) {
        context.dataStore.edit { it[Keys.TEXT_MODE] = mode.takeIf { m -> m in TextMode.ALL } ?: TextMode.BOTH }
    }

    suspend fun setFitToScreen(value: Boolean) {
        context.dataStore.edit { it[Keys.FIT_TO_SCREEN] = value }
    }

    suspend fun setMealId(id: String) {
        context.dataStore.edit { it[Keys.MEAL_ID] = id }
    }

    suspend fun setMotion(motion: Float) {
        context.dataStore.edit { it[Keys.MOTION] = motion }
    }

    suspend fun setIdleOpacity(opacity: Int) {
        context.dataStore.edit { it[Keys.IDLE_OPACITY] = opacity }
    }

    suspend fun setSkippedAyahTenths(value: Int) {
        context.dataStore.edit { it[Keys.SKIPPED_AYAH_TENTHS] = value.coerceIn(0, 20) }
    }

    suspend fun setGlassesEnabled(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_ENABLED] = value }
    }

    suspend fun setGlassesArabic(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_ARABIC] = value }
    }

    suspend fun setGlassesBigText(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_BIG_TEXT] = value }
    }

    suspend fun setGlassesTextPx(value: Int) {
        context.dataStore.edit {
            it[Keys.GLASSES_TEXT_PX] = value.coerceIn(GlassesState.MIN_TEXT_PX, GlassesState.MAX_TEXT_PX)
        }
    }

    suspend fun setGlassesBigHeader(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_BIG_HEADER] = value }
    }

    suspend fun setGlassesFixedSize(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_FIXED_SIZE] = value }
    }

    suspend fun setGlassesFont(id: String) {
        context.dataStore.edit { it[Keys.GLASSES_FONT] = id }
    }

    suspend fun setGlassesFontWeight(weight: Int) {
        context.dataStore.edit { it[Keys.GLASSES_FONT_WEIGHT] = weight }
    }

    suspend fun setGlassesHideRakat(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_HIDE_RAKAT] = value }
    }

    suspend fun setGlassesOnePage(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_ONE_PAGE] = value }
    }

    suspend fun setGlassesPageTenths(value: Int) {
        context.dataStore.edit { it[Keys.GLASSES_PAGE_TENTHS] = value.coerceIn(0, GlassesPaging.MAX_TENTHS) }
    }

    suspend fun setGlassesOnePageMinPx(value: Int) {
        context.dataStore.edit {
            it[Keys.GLASSES_ONE_PAGE_MIN_PX] = value.coerceIn(GlassesState.MIN_ONE_PAGE_PX, GlassesState.MAX_ONE_PAGE_PX)
        }
    }

    suspend fun setGlassesHideBlankHeader(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_HIDE_BLANK_HEADER] = value }
    }

    suspend fun setGlassesHideStatus(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_HIDE_STATUS] = value }
    }

    suspend fun setGlassesMealLabel(value: String) {
        context.dataStore.edit {
            it[Keys.GLASSES_MEAL_LABEL] = value.takeIf { v -> v in GlassesState.MEAL_LABELS } ?: GlassesState.MEAL_LABEL_OFF
        }
    }

    suspend fun setGlassesHeaderAutoHide(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_HEADER_AUTO_HIDE] = value }
    }

    suspend fun setGlassesMealLabelGrow(value: Boolean) {
        context.dataStore.edit { it[Keys.GLASSES_MEAL_LABEL_GROW] = value }
    }

    suspend fun setMuteOnRecording(value: Boolean) {
        context.dataStore.edit { it[Keys.MUTE_ON_RECORDING] = value }
    }

    suspend fun setReportNamazCount(value: Int) {
        context.dataStore.edit { it[Keys.REPORT_NAMAZ_COUNT] = value.coerceIn(ReportHtml.MIN_NAMAZ, ReportHtml.MAX_NAMAZ) }
    }

    suspend fun setRecordingsFolder(value: String) {
        context.dataStore.edit { it[Keys.RECORDINGS_FOLDER] = value }
    }

    suspend fun setAutoStopAfterNamaz(value: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_STOP_AFTER_NAMAZ] = value }
    }

    suspend fun setAdvancedTestMode(value: Boolean) {
        context.dataStore.edit { it[Keys.ADVANCED_TEST_MODE] = value }
    }

    suspend fun setTextHoldTenths(value: Int) {
        context.dataStore.edit { it[Keys.TEXT_HOLD_TENTHS] = value.coerceIn(0, TextHold.MAX_TENTHS) }
    }

    suspend fun setMinConfidence(value: Int) {
        context.dataStore.edit { it[Keys.MIN_CONFIDENCE] = value }
    }

    suspend fun setMinConfidenceFirstLock(value: Int) {
        context.dataStore.edit { it[Keys.MIN_CONFIDENCE_FIRST_LOCK] = value }
    }

    suspend fun setWindowSlack(value: Int) {
        context.dataStore.edit { it[Keys.WINDOW_SLACK] = value }
    }

    suspend fun setAsrDecoder(value: String) {
        context.dataStore.edit { it[Keys.ASR_DECODER] = value }
    }

    suspend fun setReciteReciter(id: String) {
        context.dataStore.edit { it[Keys.RECITE_RECITER] = Reciters.byId(id).id }
    }

    suspend fun setReciteDisplay(mode: String) {
        context.dataStore.edit { it[Keys.RECITE_DISPLAY] = ReciteDisplay.of(mode) }
    }

    suspend fun setReciteGapTenths(v: Int) {
        context.dataStore.edit { it[Keys.RECITE_GAP_TENTHS] = v.coerceIn(0, ReciteGap.MAX_TENTHS) }
    }

    /** En son dinlenen / secilen ayet (besmele = 0). */
    suspend fun setReciteLast(surah: Int, ayah: Int) {
        context.dataStore.edit {
            it[Keys.RECITE_SURAH] = surah
            it[Keys.RECITE_AYAH] = ayah
        }
    }
}

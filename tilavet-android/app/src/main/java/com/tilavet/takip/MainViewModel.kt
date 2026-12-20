package com.tilavet.takip

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.annotation.RequiresPermission
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tilavet.takip.aligner.Aligner
import com.tilavet.takip.aligner.QuranIndex
import com.tilavet.takip.asr.AsrDecoder
import com.tilavet.takip.asr.AsrState
import com.tilavet.takip.asr.OnnxAsrEngine
import com.tilavet.takip.audio.AudioPipeline
import com.tilavet.takip.audio.FrameSource
import com.tilavet.takip.audio.PipelineEvent
import com.tilavet.takip.audio.PipelineResult
import com.tilavet.takip.audio.TextHold
import com.tilavet.takip.audio.VoiceTick
import com.tilavet.takip.audio.AudioRecorder
import com.tilavet.takip.audio.WavFileSource
import com.tilavet.takip.audio.WavReader
import com.tilavet.takip.data.AppSettings
import com.tilavet.takip.data.MealCatalog
import com.tilavet.takip.data.MealLoader
import com.tilavet.takip.data.MushafData
import com.tilavet.takip.data.SettingsRepository
import com.tilavet.takip.glasses.GlassesBridge
import com.tilavet.takip.glasses.GlassesPaging
import com.tilavet.takip.glasses.PageClock
import com.tilavet.takip.glasses.GlassesState
import com.tilavet.takip.recite.DownloadUi
import com.tilavet.takip.recite.PlaybackService
import com.tilavet.takip.recite.ReciteController
import com.tilavet.takip.recite.ReciteDisplay
import com.tilavet.takip.recite.ReciteDownloadService
import com.tilavet.takip.recite.ReciteGap
import com.tilavet.takip.recite.ReciteGlasses
import com.tilavet.takip.recite.ReciteItem
import com.tilavet.takip.recite.RecitePlan
import com.tilavet.takip.recite.ReciteUi
import com.tilavet.takip.recite.Reciters
import com.tilavet.takip.session.ChunkResult
import com.tilavet.takip.session.ChunkStatus
import com.tilavet.takip.session.EzanEvent
import com.tilavet.takip.session.EzanTracker
import com.tilavet.takip.session.EzanView
import com.tilavet.takip.session.NamazState
import com.tilavet.takip.session.NamazZikri
import com.tilavet.takip.session.RakatTracker
import com.tilavet.takip.session.ZikirTracker
import com.tilavet.takip.ui.AyahStepper
import com.tilavet.takip.ui.theme.AppTheme
import com.tilavet.takip.util.AssetSync
import com.tilavet.takip.util.ListenService
import com.tilavet.takip.util.LogExporter
import com.tilavet.takip.util.NamazReportBuilder
import com.tilavet.takip.util.PhoneControl
import com.tilavet.takip.util.PublicRecordings
import com.tilavet.takip.util.RecordingCatalog
import com.tilavet.takip.util.SessionRecording
import com.tilavet.takip.util.SessionAudioWriter
import com.tilavet.takip.util.SessionLog
import com.tilavet.takip.util.ZammMemory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream

/** Simulasyon menusundeki uygulama ici oturum kaydi (cacheDir/sessions). */
data class SimRecording(val file: File, val durationSec: Int)

data class UiState(
    /** Pipeline calisiyor (mikrofon ya da simulasyon). */
    val isListening: Boolean = false,
    /** Simulasyon modu: calan dosyanin adi (null = mikrofon / bos). */
    val simFile: String? = null,
    /** Simulasyonda dosyadaki konum ve toplam sure (sn). */
    val simPositionSec: Int = 0,
    val simDurationSec: Int = 0,
    /** Simulasyon menusu: uygulamanin tuttugu son oturum kayitlari (en yeni once). */
    val simRecordings: List<SimRecording> = emptyList(),
    val statusText: String = "Hazır",
    // === Mushaf (tum Kuran listesi) ===
    val mushaf: MushafData? = null,
    /** Okunan ayet (global indeks) — kilitli eslesme veya aday; null = henuz yok. */
    val currentAyah: Int? = null,
    /** true: state machine henuz dogrulamadi (PENDING aday), false: kilitli eslesme. */
    val tentative: Boolean = false,
    /** Vurgulanan global kelime araligi [hlStart, hlEnd], yoksa -1. */
    val hlStart: Int = -1,
    val hlEnd: Int = -1,
    val currentLabel: String = "",     // "Rahman: 5" (MushafData.ayahTag)
    val confidence: Int? = null,
    /** Son parcanin sonundan ekrana gelene kadar gecen sure (ms) — durum satirinda gosterilir. */
    val lastLatencyMs: Long? = null,
    val audioLevel: Float = 0f,
    /** Ses kesildi: okunan ayetin metni ekrandan kalkti (vurgu yok, G2 bos + rekat) — bkz. TextHold. */
    val textHidden: Boolean = false,
    val settings: AppSettings = AppSettings(),
    /** Ayarlar → MEAL listesi (asr/meals/index.tsv; bos = henuz yuklenmedi). */
    val meals: List<MealCatalog.MealEdition> = emptyList(),
    val showSettingsSheet: Boolean = false,
    val surahEnded: Boolean = false,
    val asrState: String = "",
    val asrLastResult: String = "",
    val asrTimingInfo: String = "",
    val asrInProgress: Boolean = false,
    val pipelineStatus: String = "",  // "[FATIHA] (3/5 chunk match)"
    /** Ezan / kamet penceresi (null = kapali). Bkz. EzanTracker. */
    val ezan: EzanView? = null,
    /** Namaz zikri karti (tekbir, semiallah, selam...; null = kapali). Bkz. ZikirTracker. */
    val zikir: NamazZikri? = null,
    /** Rekat + kaba durus ("2. REKÂT · KIYAM"); null = gosterme. Bkz. RakatTracker. */
    val rakatLabel: String? = null,
    /** G2 gozluk koprusu durumu (ayarlarda): null = kapali, "bağlı", "eklenti bekleniyor · istek yok / son istek N sn önce",
     *  "açılamadı". */
    val glassesLink: String? = null,
    /**
     * Android mikrofonu susturdu (kayda tam sifir geliyor): uygulama ekranda degil ve on plan servisi yok, ya da baska
     * uygulama mikrofonu aldi. Telefonda durum satirinda, G2'de kart olarak uyari. Bkz. AudioRecorder.onSilenced.
     */
    val micSilenced: Boolean = false,
    /** Ayarlar → G2 DEMO (0 = kapali, 1-4): gozlukte cerceveli deneme yazisi; ayarlar kapaninca / dinleme baslayinca 0. */
    val glassesDemo: Int = 0,
    /** Namaz raporu (ana ekran → 📄): hazir HTML dosyasi (gosteriliyor) / hazirlaniyor. */
    val reportFile: File? = null,
    /** 📤 Kayitlari paylas penceresi acik; [shareList] null = liste hazirlaniyor (util/RecordingCatalog). */
    val shareOpen: Boolean = false,
    val shareList: List<SessionRecording>? = null,
    /** Paylas penceresinin tani satiri (hangi kaynakta kac dosya); klasor secildi mi (RecordingCatalog). */
    val shareInfo: String? = null,
    val shareFolderLinked: Boolean = false,
    val reportBusy: Boolean = false,
    /** Pil kisitlamasindan muaf (arka planda surekli calisabilir) — Ayarlar → ARKA PLANDA ÇALIŞMA. */
    val bgUnrestricted: Boolean = true,
    /** Rahatsiz Etmeyin erisimi (MUTE ON RECORDING tam sessiz icin). */
    val dndAccess: Boolean = false,
    // === Kur'an dinleme modu (recite/, ui/screens/ReciteScreen) ===
    /** Oynatici durumu: sayfa acik mi, calan / secili ayet, konum. */
    val recite: ReciteUi = ReciteUi(),
    /** Kiraat indirme (ReciteDownloadService). */
    val reciteDownload: DownloadUi = DownloadUi(),
    /** Secili kariden telefonda olan dosya sayisi / boyutu (indirme menusu; -1 = henuz bakilmadi). */
    val reciteLocalFiles: Int = -1,
    val reciteLocalBytes: Long = 0,
    /**
     * Gozlukte sureyle sayfalama (Ayarlar → G2 SAYFALAMA: SAYFA SÜRESİ): sayfa saatinin ayeti ("sure:ayet") ve gosterilecek
     * sayfa — MainViewModel.tickGlassesPage her 200 ms'de; ayar kapaliyken "" (sayfa ilerlemeyle).
     */
    val glassesPageKey: String = "",
    val glassesPage: Int = 0,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "MainViewModel"
        /** Gozlukte sureyle sayfalama saatinin turu (sayfa en fazla bu kadar gec degisir). */
        private const val PAGE_TICK_MS = 200L
        /** Sayfa sayisi bilinmezken sayfa numarasi buyumesin (eklenti zaten son sayfada durur). */
        private const val MAX_TIMED_PAGE = 99
        private const val QURAN_BIN = "quran.bin"
        /** Eklentinin buyuk yazi fontlari kopruden /g2font-<id>.ttf (layout.js BIG_FONTS). */
        private const val G2_FONT_PREFIX = "g2font-"
        /** Ezan/kamet son cumlesi ("لا إله إلا الله") taninca pencere bu kadar gorunup kapanir. */
        private const val EZAN_FINAL_SHOW_MS = 2500L
        /** Zikir karti (son zikir) bu kadar gorunur; ayni parcada birden fazla zikir varsa aradakiler ZIKIR_STEP_MS. */
        private const val ZIKIR_SHOW_MS = 6000L
        private const val ZIKIR_STEP_MS = 2500L
        /** G2 eklentisinin bagli olup olmadigina bu aralikla bakilir (ayarlardaki durum + log). */
        private const val GLASSES_LINK_POLL_MS = 3000L
        /** Ara ayet gozlukte en fazla bu kadar beklenir (4 karo aktarimi telefonda 0.4-1.9 sn, yatsi 27.10). */
        private const val G2_DRAWN_TIMEOUT_MS = 3000L
        private const val G2_PUBLISH_TIMEOUT_MS = 500L

        /** Ayet sonu numarasi: KFGQPC fontu Arapca rakami susle cerceveli ayet isareti olarak ciziyor. */
        private fun arabicDigits(n: Int): String = n.toString().map { '٠' + (it - '0') }.joinToString("")
    }

    private val settingsRepo = SettingsRepository(application)
    private val recorder = AudioRecorder(application)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var pipelineJob: Job? = null
    private var asrJob: Job? = null

    // Ezan / kamet penceresi: takip her parcada, pencere kullanici kapattiysa o ezan/kamet bitene kadar acilmaz
    private val ezanTracker = EzanTracker()
    // Rekat sayaci + kaba durus (UI): Fatiha / semiallah / selam sinyallerinden
    private val rakatTracker = RakatTracker()
    private var ezanCloseJob: Job? = null
    private var ezanDismissed = false
    // Namaz zikirleri karti (tekbir, semiallah, rabbena, selam, dua): birkac saniye gorunur
    private val zikirTracker = ZikirTracker()
    private var zikirJob: Job? = null
    /**
     * Namaz sonu duasi karti gosterildi: kart kapaninca (suresi dolunca ya da dokununca) mikrofon durur (Ayarlar →
     * NAMAZ BİTİNCE DİNLEMEYİ DURDUR). Kuran okumasi yeniden kilitlenirse iptal (dua yanlis algilandi / namaz suruyor).
     */
    private var stopAfterDua = false

    // Atlanan ara ayetler (ör. 1:2 → 1:5): ekran aradaki ayetlerde sirayla durur, sonra okunan ayete gecer
    private val ayahStepper = AyahStepper(viewModelScope)

    private val asrEngine: OnnxAsrEngine by lazy { OnnxAsrEngine(application) }

    // Even Realities G2 gozluk koprusu (ayarlardan acilir): ekrandaki okunan ayet + meal 127.0.0.1'den eklentiye
    @Volatile
    private var glasses: GlassesBridge? = null
    private var glassesLinkJob: Job? = null
    /** Namazda gozlukteki ayetin ne zamandir gorundugu (sureyle sayfalama; dinlemede calma konumu kullanilir). */
    private val pageClock = PageClock()
    /** Ayet arasi bekleme ayari kaydirilirken calma listesi her adimda yeniden kurulmasin (bkz. applyReciteGap). */
    private var reciteGapJob: Job? = null
    private val glassesFileCache = HashMap<String, ByteArray>()
    private val glassesMutex = Mutex()

    @Volatile
    private var quranIndex: QuranIndex? = null

    @Volatile
    private var aligner: Aligner? = null

    @Volatile
    private var pipeline: AudioPipeline? = null
    /** util/ZammMemory'ye son yazilan zamm konumu (her parcada tekrar yazilmasin). */
    private var lastSavedZamm: Pair<Int, Int>? = null

    @Volatile
    private var mealLoader: MealLoader? = null

    /** Acik mealin id'si (Ayarlar → MEAL; MealCatalog). */
    @Volatile
    private var mealLoaderId: String? = null

    // QuranIndex/MealLoader hem acilista (Mushaf) hem pipeline'da yuklenir — iki kere acilmasin
    private val loadMutex = Mutex()

    // Kur'an dinleme modu: oynatici ayri serviste (PlaybackService, arka planda / ekran kapaliyken calar), indirme
    // ReciteDownloadService'te. Kullanici (19.12): "ses tanima kullanmadan yolda yururken Kur'an dinleyip takip etsin".
    private val recite = ReciteController(application, viewModelScope)
    /** Son dinlenen ayet ayarlardan geri yuklendi (once yuklenmeden 1:1 kaydedilmesin). */
    private var reciteRestored = false

    init {
        recorder.onSilenced = { silenced, why -> onMicSilenced(silenced, why) }
        // Uygulama dinlerken kapandiysa (MUTE ON RECORDING) telefon sessizde kalmasin
        PhoneControl.restore(application)?.let { SessionLog.d(TAG, "[ses] acilis: $it") }
        refreshPhoneState()
        // Onceki oturumlardan disari kopyalanmamis kayit kaldiysa (uygulama oturum ortasinda kapandi) simdi kopyala
        viewModelScope.launch(Dispatchers.IO) { PublicRecordings.publishPending(getApplication()) }

        viewModelScope.launch {
            settingsRepo.settings.collect { s ->
                _state.update { it.copy(settings = s) }
                // Tuner ayarlari Aligner, StateMachine ve ASR decoder'i etkiler.
                // Pipeline calisiyorsa, bir sonraki chunk yeni degerleri kullanir.
                aligner?.defaultWindowSlack = s.windowSlack
                asrEngine.preferredDecoder = AsrDecoder.fromKey(s.asrDecoder)
                pipeline?.updateTunerConfig(
                    minConfidence = s.minConfidence.toDouble(),
                    minConfidenceFirstLock = s.minConfidenceFirstLock.toDouble(),
                )
                applyGlasses(s.glassesEnabled)
                applyMeal(s.mealId)
                recite.setReciter(Reciters.byId(s.reciteReciter), restart = false)
                applyReciteGap(ReciteGap.ms(s.reciteGapTenths))
            }
        }

        // Kur'an dinleme modu: oynatici / indirme durumu → ekran + gozluk; dinlenen ayet ayarlara (sayfa acilinca oradan)
        recite.titleOf = ::reciteTitle
        viewModelScope.launch {
            recite.ui.collect { r -> _state.update { it.copy(recite = r) } }
        }
        viewModelScope.launch {
            recite.ui.map { it.item }.distinctUntilChanged().collect { item ->
                if (reciteRestored) settingsRepo.setReciteLast(item.surah, item.ayah)
            }
        }
        viewModelScope.launch {
            var wasRunning = false
            ReciteDownloadService.status.collect { d ->
                _state.update { it.copy(reciteDownload = d) }
                if (wasRunning && !d.running) refreshReciteLocal()
                wasRunning = d.running
            }
        }
        // Uygulama kapatilmisken arka planda calmaya devam eden oynatici: yeniden baglan, dinleme sayfasini ac
        if (PlaybackService.running) {
            reciteRestored = true
            recite.setOpen(true)
        }

        // Gozlukte sureyle sayfalama: sayfa saati (ayar kapaliyken bir sey yapmaz)
        viewModelScope.launch {
            while (true) {
                tickGlassesPage()
                delay(PAGE_TICK_MS)
            }
        }

        // Gozluk: ekran durumu → GlassesState (ses seviyesi gibi alakasiz degisiklikler ayni durumu uretir, gitmez)
        viewModelScope.launch {
            _state.map { if (it.settings.glassesEnabled) glassesStateOf(it) else GlassesState() }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
                .collect { glasses?.update(it) }
        }

        viewModelScope.launch {
            asrEngine.state.collect { asrState ->
                val text = when (asrState) {
                    AsrState.Idle -> ""
                    AsrState.LoadingAssets -> "Modeli kopyalıyorum (~445 MB)..."
                    AsrState.InitializingModel -> "Modeli yüklüyorum..."
                    AsrState.Ready -> "Hazır"
                    is AsrState.Error -> "Hata: ${asrState.message}"
                }
                _state.update { it.copy(asrState = text) }
            }
        }

        // Mushaf'i acilista yukle — dinlemeye baslamadan once de Kuran okunabilsin/kaydirilabilsin.
        // Ilk kurulumda AssetSync modeli de kopyalar (~445 MB), o yuzden biraz surebilir.
        viewModelScope.launch {
            try {
                _state.update { it.copy(statusText = "Kuran yükleniyor...") }
                ensureMushaf()
                _state.update { if (it.statusText == "Kuran yükleniyor...") it.copy(statusText = "Hazır") else it }
            } catch (e: Throwable) {
                SessionLog.e(TAG, "Mushaf yuklenemedi", e)
                _state.update { it.copy(statusText = "Kuran yüklenemedi: ${e.message}") }
            }
        }
    }

    // ============================================================
    // GERCEK PIPELINE — mock kaldirildi
    // ============================================================
    fun toggleListening() {
        if (_state.value.isListening) {
            stopPipeline()
        } else {
            // kiraat calarken mikrofon onu da duyar: Kur'an dinleme durur
            if (_state.value.recite.active) recite.stop()
            startPipeline(recorder)
        }
    }

    // ============================================================
    // SIMULASYON — kayitli WAV'i mikrofon gibi gercek zamanli oynat
    // ============================================================

    /** Simulasyon menusu acilirken uygulama ici oturum kayitlarini tazele. */
    fun refreshSimRecordings() {
        viewModelScope.launch(Dispatchers.IO) {
            val dir = getApplication<Application>().cacheDir
            val list = SessionAudioWriter.list(dir).map { SimRecording(it, SessionAudioWriter.durationSec(it)) }
            _state.update { it.copy(simRecordings = list) }
        }
    }

    /** Uygulamanin kendi oturum kaydini simule et (cacheDir/sessions — dosya seciciden gorunmuyor). */
    fun startSimulation(file: File) {
        startSimulation(file.name) { file.inputStream() }
    }

    /** Telefondan secilen dosyayi (SAF Uri) simule et. */
    fun startSimulation(uri: Uri) {
        val cr = getApplication<Application>().contentResolver
        val name = try {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Throwable) {
            null
        } ?: uri.lastPathSegment ?: "dosya"
        startSimulation(name) {
            cr.openInputStream(uri) ?: throw java.io.IOException("Dosya acilamadi")
        }
    }

    private fun startSimulation(name: String, open: () -> InputStream) {
        if (_state.value.recite.active) recite.stop()
        if (_state.value.isListening) stopPipeline()
        viewModelScope.launch {
            // Baslik once okunur: WAV degilse / bozuksa pipeline hic baslamaz, hata ekranda
            val info = try {
                withContext(Dispatchers.IO) { WavReader(open()).use { it.info } }
            } catch (e: Throwable) {
                SessionLog.e(TAG, "Simulasyon dosyasi okunamadi: $name", e)
                _state.update { it.copy(statusText = "Simülasyon: ${e.message ?: "dosya okunamadı"}") }
                return@launch
            }
            SessionLog.d(TAG, "Simulasyon basliyor: $name ($info)")
            startPipeline(WavFileSource(name, open), simFile = name, simDurationSec = info.durationSec.toInt())
        }
    }

    private fun startPipeline(source: FrameSource, simFile: String? = null, simDurationSec: Int = 0) {
        if (_state.value.isListening) return
        resetEzan()
        rakatTracker.reset()
        ayahStepper.cancel()   // onceki oturumun ara ayet adimlamasi yeni oturumun ekranini bozmasin

        // On plan servisi HEMEN (kullanici dokundu, uygulama ekranda): model yuklenirken Even uygulamasina gecilirse servis
        // arka planda baslatilamiyor ve mikrofon susuyordu (yatsi 23.10, APK #116 — 8 dk tam sifir ses). Bkz. ListenService.
        ListenService.start(getApplication(), listenText(simFile))
        // Ayarlar → MUTE ON RECORDING: mikrofonla dinlerken telefon sessizde (simulasyonda degil)
        val muteNote = if (simFile == null && _state.value.settings.muteOnRecording) PhoneControl.mute(getApplication()) else null

        _state.update { it.copy(
            isListening = true,
            micSilenced = false,
            glassesDemo = 0,
            simFile = simFile,
            simPositionSec = 0,
            simDurationSec = simDurationSec,
            statusText = "Hazırlanıyor...",
            currentAyah = null,
            tentative = false,
            hlStart = -1,
            hlEnd = -1,
            currentLabel = "",
            confidence = null,
            lastLatencyMs = null,
            surahEnded = false,
            pipelineStatus = "",
            ezan = null,
            zikir = null,
            rakatLabel = null,
            // Durum satiri dinleme bilgisini gostersin (onceki ASR testi sonucu kalmasin)
            asrLastResult = "",
            asrTimingInfo = "",
        ) }

        pipelineJob = viewModelScope.launch {
            try {
                // 1. ASR yukle
                if (asrEngine.state.value !is AsrState.Ready) {
                    _state.update { it.copy(statusText = "ASR yükleniyor...") }
                    asrEngine.initialize()
                }
                if (asrEngine.state.value !is AsrState.Ready) {
                    ListenService.stop(getApplication())
                    restorePhone()
                    _state.update { it.copy(
                        isListening = false,
                        statusText = "ASR yüklenemedi",
                    ) }
                    return@launch
                }

                // 2. Aligner + Index + Meal yukle
                _state.update { it.copy(statusText = "Index yükleniyor...") }
                ensureAligner()
                ensureMushaf()

                // 3. Pipeline olustur (duyulan ses cacheDir/sessions/ altina WAV + oturum log'u olarak da kaydedilir;
                //    oturum bitince Download/Tilavet Takip'e kopyalanir — bkz. PublicRecordings)
                val app = getApplication<Application>()
                // Onceki namazin son zamm konumu (hatim: kaldigi yerden devam) — simulasyonda kullanilmaz
                val prevZamm = if (simFile == null) ZammMemory.load(app) else null
                lastSavedZamm = prevZamm?.first
                val p = AudioPipeline(source, asrEngine, quranIndex!!, aligner!!, sessionDir = app.cacheDir,
                    onSessionEnd = { onSessionEnd(app) }, initialZamm = prevZamm?.first)
                pipeline = p

                // Tuner ayarlarini settings'ten yukle
                val s = _state.value.settings
                aligner?.defaultWindowSlack = s.windowSlack
                p.updateTunerConfig(
                    minConfidence = s.minConfidence.toDouble(),
                    minConfidenceFirstLock = s.minConfidenceFirstLock.toDouble(),
                )

                // 4. Akislari bagla
                launch {
                    p.levelFlow.collect { level ->
                        _state.update { it.copy(audioLevel = level) }
                    }
                }
                launch { p.voiceTicks.collect { checkTextHold(it) } }
                if (simFile != null) {
                    launch {
                        p.audioSeconds.collect { sec -> _state.update { it.copy(simPositionSec = sec) } }
                    }
                }
                launch {
                    // Sirali olaylar: son parcanin sonucu "bitti"den once islenir
                    p.events.collect { ev ->
                        when (ev) {
                            is PipelineEvent.Chunk -> handleChunkResult(ev.pr)
                            is PipelineEvent.Ended -> onSourceEnded(ev.chunks)
                        }
                    }
                }

                // 5. Baslat
                p.start()
                _state.update { it.copy(statusText = if (simFile != null) "Simülasyon" else "Dinleniyor") }
                // Ekran kilitlenince / baska uygulamaya (G2 icin Even) gecince de dinleme sursun: servis dokunma aninda
                // acildi; acilamadiysa uygulama ekrandaysa simdi tekrar dene (arka plandaysa one gelince — onAppForeground)
                SessionLog.d(TAG, "[mic] on plan servisi: ${if (ListenService.active) "acik" else "KAPALI"}")
                muteNote?.let { SessionLog.d(TAG, "[ses] mute on recording: $it") }
                if (!ListenService.active && appInForeground) ListenService.start(app, listenText(simFile))

            } catch (e: Throwable) {
                SessionLog.e(TAG, "Pipeline baslat hatasi", e)
                ListenService.stop(getApplication())
                restorePhone()
                _state.update { it.copy(
                    isListening = false,
                    statusText = "Hata: ${e.message}",
                ) }
            }
        }
    }

    private fun listenText(simFile: String?) = if (simFile != null) "Simülasyon: $simFile" else "Dinleniyor"

    /** Uygulama ekranda mi (MainActivity onStart / onStop). */
    @Volatile
    private var appInForeground = true

    /**
     * Uygulama one geldi: dinlenirken on plan servisi kapaliysa (arka planda baslatilamadi) simdi ac — yoksa uygulama
     * ekrandan cikinca Android mikrofonu yine susturur.
     */
    fun onAppForeground() {
        appInForeground = true
        refreshPhoneState()
        // G2 koprusu acikken servis (arka planda canli kalsin); arka planda baslatilamadiysa simdi
        if (_state.value.settings.glassesEnabled) ListenService.setGlasses(getApplication(), true)
        val s = _state.value
        if (s.isListening && !ListenService.active) {
            SessionLog.w(TAG, "[mic] on plan servisi kapali — yeniden baslatiliyor")
            ListenService.start(getApplication(), listenText(s.simFile))
        }
    }

    fun onAppBackground() {
        appInForeground = false
        val s = _state.value
        if (s.isListening && s.simFile == null) {
            SessionLog.d(TAG, "[mic] uygulama arka planda, on plan servisi ${if (ListenService.active) "acik" else "KAPALI — mikrofon susabilir"}")
        }
    }

    /** Pil izni / Rahatsiz Etmeyin erisimi (kullanici sistem ayarlarindan donunce de). */
    fun refreshPhoneState() {
        val app = getApplication<Application>()
        val bg = PhoneControl.isBackgroundUnrestricted(app)
        val dnd = PhoneControl.hasDndAccess(app)
        if (bg != _state.value.bgUnrestricted || dnd != _state.value.dndAccess) {
            _state.update { it.copy(bgUnrestricted = bg, dndAccess = dnd) }
        }
    }

    /** MUTE ON RECORDING: telefonu eski zil moduna dondur (sessize biz aldiysak). */
    private fun restorePhone() {
        PhoneControl.restore(getApplication())?.let { SessionLog.d(TAG, "[ses] mute on recording: $it") }
    }

    /** AudioRecorder: Android kayda sifir veriyor / tekrar ses geldi. */
    private fun onMicSilenced(silenced: Boolean, why: String) {
        val s = _state.value
        if (!s.isListening || s.simFile != null) return
        SessionLog.w(TAG, if (silenced) "[mic] MIKROFON SUSTURULDU ($why) — on plan servisi ${if (ListenService.active) "acik (baska uygulama mikrofonu almis olabilir)" else "KAPALI"}, uygulama ${if (appInForeground) "ekranda" else "arka planda"}"
            else "[mic] mikrofon tekrar acik ($why)")
        _state.update { it.copy(micSilenced = silenced) }
    }

    private fun stopPipeline() {
        SessionLog.d(TAG, "Pipeline durduruluyor")
        pipelineJob?.cancel()
        pipeline?.stop()
        pipeline = null
        ListenService.stop(getApplication())
        restorePhone()
        resetEzan()
        _state.update { it.copy(
            isListening = false,
            micSilenced = false,
            simFile = null,
            statusText = "Durduruldu",
            audioLevel = 0f,
            textHidden = false,
            ezan = null,
            zikir = null,
            rakatLabel = null,
        ) }
    }

    /**
     * Mikrofon oturumu bitti (ses ve parcalar islendi, oturum log'u kapandi): kaydi + log'u dosya yoneticisinden
     * alinabilen klasore kopyala; durum satirinda nerede oldugu gorunsun. IO thread'inde cagrilir.
     */
    private fun onSessionEnd(app: Application) {
        val n = PublicRecordings.publishPending(app)
        if (n > 0) {
            val where = PublicRecordings.describe(app)
            _state.update { if (it.isListening) it else it.copy(statusText = "${it.statusText} · kayıt: $where") }
        }
    }

    /** Kaynak kendiliginden bitti: simulasyonda dosya sonu, mikrofonda kayit acilamadi/koptu. */
    private fun onSourceEnded(chunks: Int) {
        val sim = _state.value.simFile != null
        SessionLog.d(TAG, if (sim) "Simulasyon bitti ($chunks parca)" else "Mikrofon kaynagi kapandi ($chunks parca)")
        pipeline?.stop()
        pipeline = null
        ListenService.stop(getApplication())
        restorePhone()
        resetEzan()
        _state.update { it.copy(
            isListening = false,
            micSilenced = false,
            simFile = null,
            statusText = if (sim) "Simülasyon bitti" else "Mikrofon kapandı",
            audioLevel = 0f,
            textHidden = false,
            ezan = null,
            zikir = null,
            rakatLabel = null,
        ) }
        pipelineJob?.cancel()   // olay toplayicilari (bu coroutine dahil) biter
    }

    /**
     * Ezan / kamet penceresi (EzanTracker): kamet/ezan sinyaliyle acilir, okunan cumleyi gosterir; son cumle
     * taninca EZAN_FINAL_SHOW_MS sonra, zaman asiminda ya da Kuran'a kilitlenince hemen kapanir.
     */
    private fun handleEzan(pr: PipelineResult): EzanEvent {
        val r = pr.result
        val quranLocked = r.status == ChunkStatus.MATCHED && (r.state == NamazState.FATIHA || r.state == NamazState.ZAMM)
        val event = ezanTracker.onChunk(r.text, r.kamet, quranLocked, pr.audioEndSec)
        when (event) {
            EzanEvent.NONE -> Unit
            EzanEvent.OPEN -> {
                ezanCloseJob?.cancel()
                ezanDismissed = false
                showEzan(ezanTracker.view)
            }
            EzanEvent.CHANGED -> showEzan(ezanTracker.view)
            EzanEvent.END_FINAL -> {
                showEzan(ezanTracker.view)
                ezanCloseJob?.cancel()
                ezanCloseJob = viewModelScope.launch {
                    delay(EZAN_FINAL_SHOW_MS)
                    _state.update { it.copy(ezan = null) }
                }
            }
            EzanEvent.END_TIMEOUT, EzanEvent.END_QURAN -> {
                ezanCloseJob?.cancel()
                _state.update { it.copy(ezan = null) }
            }
        }
        return event
    }

    /**
     * Namaz zikri karti (ZikirTracker): tekbir / semiallah / rabbena / selam / namaz sonu duasi duyulunca Arapca + okunus
     * + Turkce anlami birkac saniye gosterilir. Ezan/kamet penceresi acikken (ya da bu parcada ezan olayi varken)
     * gosterilmez — kametteki tekbirler ezan penceresinde. Kuran okumasi kilitlenince kart hemen kapanir.
     */
    private fun handleZikir(pr: PipelineResult, ezanEvent: EzanEvent) {
        val r = pr.result
        val zs = zikirTracker.onChunk(r, pr.audioEndSec, pr.duaProbe)
        val quranLocked = r.status == ChunkStatus.MATCHED && (r.state == NamazState.FATIHA || r.state == NamazState.ZAMM)
        if (quranLocked) {
            stopAfterDua = false
            if (_state.value.zikir != null) closeZikir()
        }
        if (zs.isEmpty() || ezanEvent != EzanEvent.NONE || _state.value.ezan != null) return
        SessionLog.d(TAG, "[zikir] t=${"%.1f".format(pr.audioEndSec)}s ${zs.joinToString(",")}")
        if (NamazZikri.DUA in zs) stopAfterDua = true
        zikirJob?.cancel()
        zikirJob = viewModelScope.launch {
            for ((i, z) in zs.withIndex()) {
                _state.update { it.copy(zikir = z) }
                delay(if (i < zs.lastIndex) ZIKIR_STEP_MS else ZIKIR_SHOW_MS)
            }
            _state.update { it.copy(zikir = null) }
            if (stopAfterDua) autoStopAfterNamaz()
        }
    }

    /** Kullanici zikir kartini kapatti (dokunma / carpi): namaz sonu duasiysa kart kapanmis sayilir. */
    fun dismissZikir() {
        closeZikir()
        if (stopAfterDua) autoStopAfterNamaz()
    }

    private fun closeZikir() {
        zikirJob?.cancel()
        _state.update { it.copy(zikir = null) }
    }

    /**
     * Namaz sonu duasinin karti kapandi → mikrofon dinlemesi durur, durdur dugmesine basilmis gibi (kayit / log
     * kopyalanir, servis kapanir). Kullanici (30.10). Sadece mikrofonda ve ayar aciksa; simulasyon dosya sonuna kadar
     * oynar.
     */
    private fun autoStopAfterNamaz() {
        stopAfterDua = false
        val s = _state.value
        if (!s.isListening || !s.settings.autoStopAfterNamaz) return
        if (s.simFile != null) {
            SessionLog.d(TAG, "[otomatik] namaz sonu duasi bitti (simulasyonda dinleme durdurulmaz)")
            return
        }
        SessionLog.d(TAG, "[otomatik] namaz sonu duasi bitti → dinleme durduruldu (Ayarlar → NAMAZ BİTİNCE DİNLEMEYİ DURDUR)")
        stopPipeline()
        _state.update { it.copy(statusText = "Namaz bitti · dinleme durduruldu") }
    }

    private fun showEzan(v: EzanView?) {
        if (!ezanDismissed) _state.update { it.copy(ezan = v) }
    }

    /** Kullanici pencereyi kapatti (carpi / yana surukleme): bu ezan/kamet bitene kadar tekrar acilmaz. */
    fun dismissEzan() {
        ezanDismissed = true
        ezanCloseJob?.cancel()
        _state.update { it.copy(ezan = null) }
    }

    private fun resetEzan() {
        ezanTracker.reset()
        ezanCloseJob?.cancel()
        ezanDismissed = false
        zikirTracker.reset()
        zikirJob?.cancel()
        stopAfterDua = false
    }

    /**
     * StateMachine'den gelen sonucu UI'a yansit.
     *
     * Mushaf'ta konum: MATCHED → kilitli ayet; PENDING → aday ayet (tentative, dogrulama bekleniyor —
     * kullanici ilk chunk'tan itibaren nerede oldugunu gorur, yanlis adayda bir sonraki chunk duzeltir).
     * Okunan ayet = eslesmenin son kelimesinin ayeti (imam o an orada).
     *
     * Sonraki ayete on-kaydirma (APK #11-24: son kelime duyulunca ekran sonraki ayete gecerdi) KALDIRILDI:
     * kullanici "onceki ayet okunmadan sonrakine geciyor" dedi; ekran hep okunan ayette kalir, sonraki ayet
     * okununca (hizli algilama ile) kilitlenir. eval'deki "on-kaydirma" sutunlari sadece tani amacli.
     *
     * Kilitliyken gelen sure gecisi adayi (jumpCandidate) ekrani KAYDIRMAZ: dogrulanmamis aday bozuk bir
     * parcadan da gelebiliyor (telefon testi: "شعور وما لا" → ekran Kureys'ten 22:12'ye zipliyordu) ve
     * kullanici bunu yanlis kilit olarak goruyor. Gercek gecis bir sonraki parcada dogrulanip kayar.
     * Kilit oncesi (BEKLEME) ve kilit kaybi sonrasi adaylar gosterilmeye devam eder; ama belirsiz aday
     * (`ambiguous`: ikinci yer neredeyse ayni iyi, "قل أعوذ برب" 113:1 / 114:1) gosterilmez — yazi tura atmak olur,
     * ekran yanlis sureye kayiyordu. Dogrulaninca (sonraki parca) kayar.
     *
     * Atlanan ayetler (AyahStepper): kilitli eslesme ayni surede birden fazla ayet ileri giderse (ör. 1:2 → 1:5)
     * ya da yeni sureye basindan birkac ayet sonra kilitlendiyse (ör. Fatiha → 103:3) atlanan ayetler sirayla ayar
     * kadar (`skippedAyahTenths`, 0-2 sn) gosterilir, sonra okunan ayete gecilir.
     */
    /** Ekrandaki ayetin son guncellenme ani (oturumdaki sn) — bkz. TextHold. */
    private var shownAtSec = 0.0

    private fun markShown() {
        shownAtSec = pipeline?.voiceTicks?.value?.nowSec ?: 0.0
    }

    /**
     * Ses kesilince okunan ayetin metnini kaldir (telefonda vurgu + alt bar etiketi, G2'de bos ekran + ust satirda rekat).
     * Hem son konusmadan hem ayetin son guncellenmesinden Ayarlar → SES KESİLİNCE METİN suresi gecince; yeni okuma
     * eslesince metin geri gelir. Bkz. VoiceActivity / TextHold.
     */
    private fun checkTextHold(tick: VoiceTick) {
        val s = _state.value
        if (s.textHidden || s.currentAyah == null || !s.isListening) return
        val holdSec = s.settings.textHoldTenths.coerceIn(0, TextHold.MAX_TENTHS) / 10.0
        if (!TextHold.shouldHide(tick.nowSec, tick.lastVoiceSec, shownAtSec, holdSec)) return
        SessionLog.d(TAG, "[metin] t=${"%.1f".format(tick.nowSec)}s ses kesildi (son ses " +
            (if (tick.lastVoiceSec.isFinite()) "%.1f".format(tick.lastVoiceSec) else "-") +
            "s), metin kalkti (bekleme ${"%.1f".format(holdSec)} sn)")
        _state.update { it.copy(textHidden = true) }
    }

    private fun handleChunkResult(pr: PipelineResult) {
        val result = pr.result
        // Son zamm konumu bir sonraki namaz icin (simulasyonda yazilmaz)
        if (_state.value.simFile == null && pr.zamm != null && pr.zamm != lastSavedZamm) {
            lastSavedZamm = pr.zamm
            ZammMemory.save(getApplication(), pr.zamm)
        }
        handleZikir(pr, handleEzan(pr))
        rakatTracker.onChunk(result, pr.audioEndSec)?.let { SessionLog.d(TAG, "[rekat] t=${"%.1f".format(pr.audioEndSec)}s $it") }
        val rakatLabel = rakatTracker.label(pr.audioEndSec)
        if (rakatLabel != _state.value.rakatLabel) _state.update { it.copy(rakatLabel = rakatLabel) }
        val latencyMs = (System.nanoTime() - pr.audioEndNanos) / 1_000_000L
        val candidateKind = when {
            result.jumpCandidate -> "gecis adayi"
            result.ambiguous -> "belirsiz aday"
            else -> "aday"
        }
        val statusText = when (result.status) {
            ChunkStatus.MATCHED -> "[${result.state.name}]"
            ChunkStatus.PENDING -> "[${result.state.name}] $candidateKind: ${result.pendingSurah}:${result.pendingAyah}"
            ChunkStatus.LOW_CONFIDENCE -> "[${result.state.name}] dusuk guven"
            ChunkStatus.SILENT -> "[${result.state.name}] sessiz"
            ChunkStatus.EMPTY -> "[${result.state.name}] " + when {
                result.kamet -> "kamet: Fatiha bekleniyor"
                result.tilavetEnd -> "tilavet sonu"
                else -> "bos"
            }
            ChunkStatus.TOO_SHORT -> "[${result.state.name}] kisa"
        }

        val mushaf = _state.value.mushaf
        val start = result.matchStartWordIdx
        val end = result.matchEndWordIdx
        val positioned = mushaf != null && start != null && end != null &&
                (result.status == ChunkStatus.MATCHED ||
                    (result.status == ChunkStatus.PENDING && !result.jumpCandidate && !result.ambiguous))

        if (result.kamet || result.tilavetEnd) {
            // Kamet: onceki (kametten once olusmus, muhtemelen yanlis) kilidin vurgusu silinir; liste yerinde kalir.
            // Tilavet sonu ("صدق الله العظيم"): okuma bitti, son ayet ekranda asili kalmasin (asr 21.10: 59:24)
            ayahStepper.cancel()
            _state.update { cur ->
                cur.copy(
                    statusText = statusText,
                    pipelineStatus = result.status.name,
                    currentAyah = null,
                    tentative = false,
                    hlStart = -1,
                    hlEnd = -1,
                    currentLabel = "",
                    confidence = null,
                    lastLatencyMs = latencyMs,
                )
            }
            return
        }
        if (!positioned) {
            // Konum yok (bos / kisa / dusuk guven / gecis adayi / belirsiz aday): ekran ve suren adimlama oldugu gibi kalir
            _state.update { it.copy(statusText = statusText, pipelineStatus = result.status.name, lastLatencyMs = latencyMs) }
            return
        }

        val m = mushaf!!
        val ayah = m.ayahOfWord(end!!)
        val tentative = result.status == ChunkStatus.PENDING
        val atTarget: (UiState) -> UiState = { cur ->
            markShown()
            cur.copy(
                currentAyah = ayah,
                tentative = tentative,
                hlStart = start!!,
                hlEnd = end,
                currentLabel = m.ayahTag(ayah),
                textHidden = false,
            )
        }

        _state.update { it.copy(
            statusText = statusText,
            pipelineStatus = result.status.name,
            confidence = result.confidence?.toInt(),
            lastLatencyMs = latencyMs,
        ) }
        // Ekrandaki ayetten (adimlama surerken ekrandaki ara ayet) hedefe; ara ayet tamami vurgulu
        // (imam okudu, biz duyamadik ya da tek parcada gecti)
        val stepMs = _state.value.settings.skippedAyahTenths.coerceIn(0, 20) * 100L
        val skipped = ayahStepper.moveTo(
            mushaf = m,
            shown = _state.value.currentAyah,
            target = ayah,
            locked = result.status == ChunkStatus.MATCHED,
            stepMs = stepMs,
            showSkipped = { a ->
                markShown()
                _state.update { it.copy(
                    currentAyah = a,
                    tentative = false,
                    hlStart = m.firstShownWord(a),
                    hlEnd = m.lastWordOf(a),
                    currentLabel = m.ayahTag(a),
                    textHidden = false,
                ) }
            },
            showTarget = { _state.update(atTarget) },
            awaitShown = { awaitGlassesDrawn(m) },
        )
        if (!skipped.isEmpty()) {
            SessionLog.d(TAG, "ara ayetler: ${m.label(skipped.first)} .. ${m.label(skipped.last)} → ${m.label(ayah)} " +
                    "(${stepMs}ms/ayet)")
        }
    }

    // ============================================================
    // ASR Test
    // ============================================================
    fun runAsrTest() {
        if (_state.value.asrInProgress) return
        asrJob?.cancel()
        asrJob = viewModelScope.launch {
            try {
                _state.update { it.copy(asrInProgress = true, asrLastResult = "", asrTimingInfo = "") }
                if (asrEngine.state.value !is AsrState.Ready) asrEngine.initialize()

                _state.update { it.copy(asrLastResult = "5 saniye kayıt...") }
                val audio = recordAudio5Seconds()
                if (audio == null) {
                    _state.update { it.copy(asrInProgress = false, asrLastResult = "Kayıt başarısız") }
                    return@launch
                }

                _state.update { it.copy(asrLastResult = "Çözümleniyor...") }
                val result = asrEngine.transcribe(audio)

                _state.update { it.copy(
                    asrInProgress = false,
                    asrLastResult = if (result.text.isBlank()) "(boş çıktı)" else result.text,
                    // Durum satirinda tek satir: kisa bicim (decoder + sure)
                    asrTimingInfo = "${result.decoder} ${result.inferenceMs}ms",
                ) }
            } catch (e: Throwable) {
                SessionLog.e(TAG, "ASR test hatasi", e)
                _state.update { it.copy(asrInProgress = false, asrLastResult = "Hata: ${e.message}") }
            }
        }
    }

    @RequiresPermission(android.Manifest.permission.RECORD_AUDIO)
    private suspend fun recordAudio5Seconds(): FloatArray? = withContext(Dispatchers.IO) {
        if (!recorder.hasPermission()) return@withContext null
        val sampleRate = 16000
        val totalSamples = sampleRate * 5

        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufferSize = maxOf(minBuffer, sampleRate * 2)

        val record = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize)
        } catch (e: SecurityException) { return@withContext null }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release(); return@withContext null
        }

        try {
            record.startRecording()
            val pcm = ShortArray(totalSamples)
            var read = 0
            while (read < totalSamples) {
                val n = record.read(pcm, read, totalSamples - read)
                if (n <= 0) break
                read += n
            }
            record.stop()
            val out = FloatArray(read)
            for (i in 0 until read) out[i] = pcm[i].toFloat() / 32768f
            return@withContext out
        } finally { record.release() }
    }

    // ============================================================
    // Kuran indeksi / aligner yukleme
    // ============================================================
    private suspend fun ensureQuranIndex() = withContext(Dispatchers.IO) {
        loadMutex.withLock {
            if (quranIndex != null) return@withLock
            // Yeni APK'daki quran.bin'i (ve degistiyse modeli) filesDir'e senkronla
            val asrDir = AssetSync.sync(getApplication<Application>())
            quranIndex = QuranIndex.load(File(asrDir, QURAN_BIN).absolutePath)
        }
    }

    private suspend fun ensureAligner() {
        if (aligner != null) return
        ensureQuranIndex()
        aligner = Aligner(quranIndex!!)
    }

    private suspend fun ensureMealLoader() = withContext(Dispatchers.IO) {
        loadMutex.withLock {
            if (mealLoader == null) openMealLocked(settingsRepo.settings.first().mealId)
        }
    }

    /**
     * Ayarlar → MEAL: secili mealin dosyasini ac (bilinmeyen id / dosyasi yok → varsayilan, Ali Bulac). loadMutex altinda,
     * IO'da. Yeni loader acildiysa onu, ayni meal zaten aciksa null doner. Eski loader kapanir — meal metinleri HashMap'te,
     * eski MushafData kopyasi okumaya devam etse de sorun yok.
     */
    private fun openMealLocked(id: String): MealLoader? {
        val asrDir = AssetSync.sync(getApplication<Application>())
        val catalog = MealCatalog.load(asrDir)
        var edition = catalog.resolve(id, asrDir)
        _state.update { it.copy(meals = catalog.editions) }
        if (mealLoader != null && edition.id == mealLoaderId) return null
        val loader = try {
            MealLoader.load(File(asrDir, edition.file).absolutePath)
        } catch (e: Exception) {
            // bozuk / eksik meal dosyasi: Kuran listesi yine acilsin (varsayilan meal)
            val fallback = catalog.editions.first()
            if (edition.id == fallback.id) throw e
            SessionLog.e(TAG, "Meal acilamadi: ${edition.id}, varsayilan meal", e)
            edition = fallback
            if (mealLoader != null && edition.id == mealLoaderId) return null
            MealLoader.load(File(asrDir, edition.file).absolutePath)
        }
        val old = mealLoader
        mealLoader = loader
        mealLoaderId = edition.id
        old?.close()
        SessionLog.d(TAG, "[meal] ${edition.name} (${edition.id})")
        return loader
    }

    /** Ayar degisti: yeni meal IO'da acilir, Mushaf listesi ayni dizilerle yeni meale gecer (kaydirma yeri korunur). */
    private fun applyMeal(id: String) {
        if (mealLoader == null || id == mealLoaderId) return   // ilk yukleme ensureMushaf'ta
        viewModelScope.launch {
            try {
                val loader = withContext(Dispatchers.IO) { loadMutex.withLock { openMealLocked(id) } } ?: return@launch
                _state.update { st -> st.copy(mushaf = st.mushaf?.withMeals(loader)) }
            } catch (e: Throwable) {
                SessionLog.e(TAG, "Meal yuklenemedi: $id", e)
            }
        }
    }

    /** QuranIndex + MealLoader → MushafData (UI'daki tum Kuran listesi). */
    private suspend fun ensureMushaf() {
        if (_state.value.mushaf != null) return
        ensureQuranIndex()
        ensureMealLoader()
        val data = withContext(Dispatchers.IO) {
            loadMutex.withLock {
                _state.value.mushaf ?: MushafData.build(quranIndex!!, mealLoader)
            }
        }
        _state.update { if (it.mushaf == null) it.copy(mushaf = data) else it }
    }

    fun openSettings() { _state.update { it.copy(showSettingsSheet = true) } }
    // demo ayarlarla birlikte kapanir: namazda gozlukte unutulmasin
    fun closeSettings() { _state.update { it.copy(showSettingsSheet = false, glassesDemo = 0) } }
    fun setGlassesDemo(level: Int) { _state.update { it.copy(glassesDemo = level.coerceIn(0, 4)) } }
    fun setMuteOnRecording(value: Boolean) {
        viewModelScope.launch { settingsRepo.setMuteOnRecording(value) }
        val s = _state.value
        if (s.isListening && s.simFile == null) {
            if (value) SessionLog.d(TAG, "[ses] mute on recording: ${PhoneControl.mute(getApplication())}") else restorePhone()
        }
    }
    fun setTheme(theme: AppTheme) { viewModelScope.launch { settingsRepo.setTheme(theme) } }
    fun setArabicSize(size: Int) { viewModelScope.launch { settingsRepo.setArabicSize(size) } }
    fun setMealSize(size: Int) { viewModelScope.launch { settingsRepo.setMealSize(size) } }
    fun setMealId(id: String) { viewModelScope.launch { settingsRepo.setMealId(id) } }
    fun setTextMode(mode: String) { viewModelScope.launch { settingsRepo.setTextMode(mode) } }
    fun setFitToScreen(value: Boolean) { viewModelScope.launch { settingsRepo.setFitToScreen(value) } }
    fun setMotion(motion: Float) { viewModelScope.launch { settingsRepo.setMotion(motion) } }
    fun setIdleOpacity(opacity: Int) { viewModelScope.launch { settingsRepo.setIdleOpacity(opacity) } }
    fun setSkippedAyahTenths(value: Int) { viewModelScope.launch { settingsRepo.setSkippedAyahTenths(value) } }
    fun setGlassesEnabled(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesEnabled(value) } }
    fun setGlassesArabic(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesArabic(value) } }
    fun setGlassesBigText(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesBigText(value) } }
    fun setGlassesTextPx(value: Int) { viewModelScope.launch { settingsRepo.setGlassesTextPx(value) } }
    fun setGlassesBigHeader(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesBigHeader(value) } }
    fun setGlassesFixedSize(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesFixedSize(value) } }
    fun setGlassesHideRakat(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesHideRakat(value) } }
    fun setGlassesFont(id: String) { viewModelScope.launch { settingsRepo.setGlassesFont(id) } }
    fun setGlassesFontWeight(weight: Int) { viewModelScope.launch { settingsRepo.setGlassesFontWeight(weight) } }
    fun setGlassesOnePage(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesOnePage(value) } }
    fun setGlassesPageTenths(value: Int) { viewModelScope.launch { settingsRepo.setGlassesPageTenths(value) } }
    fun setGlassesOnePageMinPx(value: Int) { viewModelScope.launch { settingsRepo.setGlassesOnePageMinPx(value) } }
    fun setGlassesHideBlankHeader(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesHideBlankHeader(value) } }
    fun setGlassesHideStatus(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesHideStatus(value) } }
    fun setGlassesMealLabel(value: String) { viewModelScope.launch { settingsRepo.setGlassesMealLabel(value) } }
    fun setGlassesMealLabelGrow(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesMealLabelGrow(value) } }
    fun setGlassesHeaderAutoHide(value: Boolean) { viewModelScope.launch { settingsRepo.setGlassesHeaderAutoHide(value) } }
    fun setTextHoldTenths(value: Int) { viewModelScope.launch { settingsRepo.setTextHoldTenths(value) } }
    fun setReciteGapTenths(value: Int) { viewModelScope.launch { settingsRepo.setReciteGapTenths(value) } }
    fun setReportNamazCount(value: Int) { viewModelScope.launch { settingsRepo.setReportNamazCount(value) } }
    fun setAutoStopAfterNamaz(value: Boolean) { viewModelScope.launch { settingsRepo.setAutoStopAfterNamaz(value) } }
    fun setAdvancedTestMode(value: Boolean) { viewModelScope.launch { settingsRepo.setAdvancedTestMode(value) } }
    fun setMinConfidence(value: Int) { viewModelScope.launch { settingsRepo.setMinConfidence(value) } }
    fun setMinConfidenceFirstLock(value: Int) { viewModelScope.launch { settingsRepo.setMinConfidenceFirstLock(value) } }
    fun setWindowSlack(value: Int) { viewModelScope.launch { settingsRepo.setWindowSlack(value) } }
    fun setAsrDecoder(value: String) { viewModelScope.launch { settingsRepo.setAsrDecoder(value) } }

    /**
     * Logcat'i dosyaya yaz, son oturumun ses kaydiyla (WAV) birlikte share intent ac.
     * WAV + log → data/'ya konunca eval_pipeline.py ile telefonsuz tekrar oynatilabilir.
     */
    /**
     * 📤 Kayitlari paylas penceresi: en yeniden eskiye son 30 oturum (ses + log), coklu secim (ui/components/ShareDialog).
     * Kullanici (30.10): "yalnizca son kaydin logu ve ses kaydi paylasiliyor; popupta 30 kayit, istedigini secebilsin".
     * Once bitmis ama kopyalanmamis oturumlar genel klasore kopyalanir (liste tek yerden gelsin).
     */
    fun openShare() {
        if (_state.value.shareOpen) return
        _state.update { it.copy(shareOpen = true, shareList = null, shareInfo = null) }
        loadShareList()
    }

    private fun loadShareList() {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val folder = _state.value.settings.recordingsFolder.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }
            val listing = try {
                PublicRecordings.publishPending(app)
                RecordingCatalog.list(app, folder)
            } catch (e: Throwable) {
                SessionLog.e(TAG, "Kayit listesi hazirlanamadi", e)
                null
            }
            _state.update {
                if (!it.shareOpen) it
                else it.copy(
                    shareList = listing?.recordings ?: emptyList(),
                    shareInfo = listing?.info ?: "Kayıtlar okunamadı",
                    shareFolderLinked = listing?.folderFiles != null,
                )
            }
        }
    }

    /**
     * 📤 penceresinde "KLASÖRÜ SEÇ": kullanici Download/Tilavet Takip'i bir kez secer → kalici okuma izni → listede
     * klasordeki tum kayitlar (uygulama yeniden kurulmus olsa da). Kullanici (01.11): 30 yerine 3 kayit gorundu.
     */
    fun setRecordingsFolder(tree: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            if (!RecordingCatalog.takeAccess(app, tree)) {
                _state.update { it.copy(shareInfo = "Klasör izni alınamadı") }
                return@launch
            }
            settingsRepo.setRecordingsFolder(tree.toString())
            SessionLog.d(TAG, "[paylas] kayit klasoru secildi: $tree")
            _state.update { it.copy(shareList = null, settings = it.settings.copy(recordingsFolder = tree.toString())) }
            loadShareList()
        }
    }

    fun closeShare() {
        _state.update { it.copy(shareOpen = false, shareList = null, shareInfo = null) }
    }

    /** Secilen oturumlarin sesi + log'u (+ istenirse logcat) tek paylasimla. */
    fun shareRecordings(selected: List<SessionRecording>, includeLogcat: Boolean) {
        closeShare()
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val uris = ArrayList<Uri>()
            val names = ArrayList<String>()
            if (includeLogcat) {
                LogExporter.export(app)?.takeIf { it.exists() }?.let { f ->
                    try {
                        uris += LogExporter.uriOf(app, f)
                        names += f.name
                    } catch (e: Throwable) {
                        SessionLog.e(TAG, "logcat paylasilamadi", e)
                    }
                }
            }
            for (r in selected) for (e in r.files) {
                uris += e.ref
                names += e.name
            }
            SessionLog.d(TAG, "[paylas] ${selected.size} kayit, ${uris.size} dosya${if (includeLogcat) " (+logcat)" else ""}")
            if (uris.isEmpty()) {
                _state.update { it.copy(statusText = "Paylaşılacak dosya yok") }
                return@launch
            }
            withContext(Dispatchers.Main) { LogExporter.shareUris(app, uris, names) }
        }
    }

    /**
     * Namaz raporu: en son N namazda (Ayarlar → RAPORDAKİ NAMAZ SAYISI, 1-7) okunan ayetler (Arapca + secili meal + tefsir)
     * → HTML, uygulama icinde gosterilir (util/NamazReportBuilder, report/). Kullanici (27.10): "son 3 kayda ait namazda
     * okunan ayetleri guzel bir rapor html sunsun"; 30.10: sayi ayardan, az namaz varsa olan kadar.
     */
    fun openReport() {
        val s = _state.value
        if (s.reportBusy) return
        val m = s.mushaf ?: run {
            _state.update { it.copy(statusText = "Rapor: Kuran verisi henüz yüklenmedi") }
            return
        }
        val mealName = s.meals.firstOrNull { it.id == mealLoaderId }?.name ?: s.meals.firstOrNull()?.name ?: ""
        _state.update { it.copy(reportBusy = true) }
        viewModelScope.launch {
            val app = getApplication<Application>()
            val file = withContext(Dispatchers.IO) {
                try {
                    NamazReportBuilder.build(app, m, mealName, AssetSync.sync(app), s.settings.reportNamazCount)
                } catch (e: Exception) {
                    SessionLog.e(TAG, "Rapor hazirlanamadi", e)
                    null
                }
            }
            _state.update {
                if (file == null) it.copy(reportBusy = false, statusText = "Rapor hazırlanamadı")
                else it.copy(reportBusy = false, reportFile = file)
            }
        }
    }

    fun closeReport() {
        _state.update { it.copy(reportFile = null) }
    }

    fun shareReport() {
        val f = _state.value.reportFile ?: return
        LogExporter.share(getApplication(), f)
    }

    // ============================================================
    // KUR'AN DINLEME MODU — bkz. recite/, ui/screens/ReciteScreen
    // ============================================================

    /** Dinleme sayfasini ac: son dinlenen ayet secili gelir (calmiyorsa). Mikrofon dinliyorsa oynat'a basinca durur. */
    fun openRecite() {
        recite.setOpen(true)
        if (!reciteRestored) {
            viewModelScope.launch {
                val s = settingsRepo.settings.first()
                recite.setReciter(Reciters.byId(s.reciteReciter), restart = false)
                if (!_state.value.recite.active) recite.select(ReciteItem(s.reciteSurah, s.reciteAyah))
                reciteRestored = true
            }
        }
        refreshReciteLocal()
    }

    /** Sayfayi kapat (calma surer — bildirimden / sayfadan durdurulur; calmiyorsa gozluk normal ekrana doner). */
    fun closeRecite() {
        recite.setOpen(false)
        ReciteDownloadService.clearMessage()
    }

    /** Listede ayete dokunuldu (global ayet indeksi). */
    fun reciteSelectAyah(globalAyah: Int) {
        val m = _state.value.mushaf ?: return
        recite.select(ReciteItem(m.surahOf(globalAyah), m.ayahNumber(globalAyah)))
    }

    /** Sure listesinden sure secildi: surenin basi (besmeleli surede besmele). */
    fun reciteSelectSurah(surah: Int) {
        if (surah !in 1..RecitePlan.SURAH_COUNT) return
        recite.select(ReciteItem(surah, if (RecitePlan.hasBasmala(surah)) 0 else 1))
    }

    fun reciteTogglePlay() {
        if (!_state.value.recite.playing && _state.value.isListening) stopPipeline()
        recite.togglePlay()
    }

    /**
     * Ayet arasi bekleme ayari → oynatici. Calma listesi yoksa hemen; varsa kaydirici durunca (400 ms) — her adimda
     * siradaki ayetler yeniden eklenmesin.
     */
    private fun applyReciteGap(ms: Long) {
        reciteGapJob?.cancel()
        if (ms == recite.gapMs) return
        if (!_state.value.recite.active) {
            recite.setGap(ms)
            return
        }
        reciteGapJob = viewModelScope.launch {
            delay(400)
            recite.setGap(ms)
        }
    }

    fun reciteStop() = recite.stop()
    fun reciteNext() = recite.next()
    fun recitePrevious() = recite.previous()
    fun reciteSeek(ms: Long) = recite.seekTo(ms)

    fun setReciteReciter(id: String) {
        val r = Reciters.byId(id)
        recite.setReciter(r)
        viewModelScope.launch { settingsRepo.setReciteReciter(r.id) }
        refreshReciteLocal(r.id)
    }

    fun setReciteDisplay(mode: String) {
        viewModelScope.launch { settingsRepo.setReciteDisplay(mode) }
    }

    /** Indir: [kind] ReciteDownloadService.KIND_AYAH (secili ayet) / KIND_SURAH (secili sure) / KIND_ALL. */
    fun reciteDownload(kind: String) {
        val st = _state.value
        val item = st.recite.item
        val name = st.mushaf?.surahNameTr(item.surah) ?: "Sure ${item.surah}"
        val what = when (kind) {
            ReciteDownloadService.KIND_ALL -> "Tüm Kur'an"
            ReciteDownloadService.KIND_SURAH -> "$name suresi"
            else -> if (item.isBasmala) "Besmele" else "$name: ${item.ayah}"
        }
        ReciteDownloadService.start(getApplication(), recite.reciter.id, kind, item.surah, item.ayah, what)
    }

    fun reciteCancelDownload() = ReciteDownloadService.cancel()

    fun reciteClearDownloadMessage() = ReciteDownloadService.clearMessage()

    /** Secili karinin indirilmis dosyalarini sil (calan dosya varsa calma internetten surer — sonraki ayetten). */
    fun reciteDeleteDownloads() {
        val id = recite.reciter.id
        viewModelScope.launch(Dispatchers.IO) {
            val freed = recite.downloader.delete(id)
            SessionLog.d(TAG, "[dinle] indirilenler silindi: $id ${freed / 1024} KB")
            refreshReciteLocal(id)
        }
    }

    private fun refreshReciteLocal(id: String = recite.reciter.id) {
        viewModelScope.launch(Dispatchers.IO) {
            val n = recite.downloader.downloadedFiles(id).size
            val b = recite.downloader.sizeBytes(id)
            _state.update { it.copy(reciteLocalFiles = n, reciteLocalBytes = b) }
        }
    }

    /** Bildirim / kilit ekrani basligi: "Bakara 2:255", "Yâsîn · Besmele". */
    private fun reciteTitle(item: ReciteItem): String {
        val name = _state.value.mushaf?.surahNameTr(item.surah) ?: "Sure ${item.surah}"
        return if (item.isBasmala) "$name · Besmele" else "$name ${item.surah}:${item.ayah}"
    }

    /** Dinleme modunda gozluk: calan ayet + meal / Arapca (dinleme sayfasindaki gorunum), G2 ayarlari [base]'den. */
    private fun reciteGlassesState(s: UiState, base: GlassesState): GlassesState? {
        val m = s.mushaf ?: return null
        val r = s.recite
        val item = r.item
        // besmele ogesi: Fatiha 1:1'in metni / meali
        val a = m.ayahIndex(if (item.isBasmala) 1 else item.surah, if (item.isBasmala) 1 else item.ayah) ?: return null
        val display = s.settings.reciteDisplay
        val arabic = m.words(a).joinToString(" ") + if (item.isBasmala) "" else " " + arabicDigits(item.ayah)
        return ReciteGlasses.state(
            base = base,
            item = item,
            surahName = m.surahNameTr(item.surah),
            surahAyahCount = m.surahAyahCount(item.surah),
            meal = m.meal(a) ?: "",
            arabic = arabic,
            display = display,
            playing = r.playing,
            // meal gorunuyorsa bekleme sayfalara paylasilir (her meal sayfasi esit sure); sadece Arapca: sesle birlikte
            progress = if (r.active) {
                ReciteGlasses.progress(r.positionMs, r.durationMs, r.gapMs, spreadGap = ReciteDisplay.showMeal(display))
            } else 0.0,
        )
    }

    // ============================================================
    // G2 GOZLUK — bkz. glasses/GlassesBridge, assets/g2 (Even Hub eklentisi)
    // ============================================================

    /**
     * Ekrandaki ayet gozlukte cizilene kadar bekle (en cok [G2_DRAWN_TIMEOUT_MS]): AyahStepper ara ayetin suresini
     * gozlukte gorundugu andan sayar. Gozluk bagli degilse / eklenti cizim bildirmiyorsa hemen doner. Durum gozluge ayri
     * bir akista (Default) gider: once bu ayetin durumunun yayinlanmasi (seq), sonra eklentinin o seq'i cizmesi beklenir.
     */
    private suspend fun awaitGlassesDrawn(m: MushafData) {
        val b = glasses ?: return
        if (!_state.value.settings.glassesEnabled || !b.reportsDrawing()) return
        val a = _state.value.currentAyah ?: return
        val surah = m.surahOf(a)
        val ayah = m.ayahNumber(a)
        // gozlukte bu ayet degil baska bir sey (zikir karti, uyari) gosteriliyorsa durum hic gelmez → beklenmez
        val seq = withTimeoutOrNull(G2_PUBLISH_TIMEOUT_MS) {
            var s = -1L
            while (s < 0) {
                val (q, st) = b.current()
                if (st.surah == surah && st.ayah == ayah) s = q else delay(20)
            }
            s
        } ?: return
        withTimeoutOrNull(G2_DRAWN_TIMEOUT_MS) {
            while (b.drawnSeq < seq) delay(30)
        } ?: SessionLog.d(TAG, "[g2] ara ayet ${m.label(a)} gozlukte ${G2_DRAWN_TIMEOUT_MS} ms'de cizilmedi")
    }

    /** Ayardaki G2 anahtari: kopruyu ac / kapat (ayni durumdaysa bir sey yapmaz). Soket isi ana thread'de olmasin. */
    private fun applyGlasses(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { glassesMutex.withLock { applyGlassesLocked(enabled) } }
    }

    private fun applyGlassesLocked(enabled: Boolean) {
        if (enabled && glasses == null) {
            val b = GlassesBridge(files = ::glassesFile, log = { SessionLog.d(TAG, "[g2] $it") })
            if (!b.start()) {
                _state.update { it.copy(glassesLink = "açılamadı (port ${GlassesBridge.DEFAULT_PORT} kullanımda)") }
                return
            }
            b.update(glassesStateOf(_state.value))
            glasses = b
            // uygulama arka planda da canli kalsin: eklenti mikrofona basilmasini beklemeden baglanir
            ListenService.setGlasses(getApplication(), true)
            glassesLinkJob?.cancel()
            glassesLinkJob = viewModelScope.launch {
                var was = false
                while (true) {
                    val now = b.clientConnected()
                    if (now != was) SessionLog.d(TAG, if (now) "[g2] eklenti baglandi" else "[g2] eklenti baglantisi yok")
                    was = now
                    // tani: eklentiden kopruye hic istek gelmiyorsa engel Even uygulamasinda (bkz. GlassesBridge /ping.png)
                    val text = when {
                        // eski .ehpk kodu ciziyor (2: kopru adresine gecip hata sayfasinda kaliyor, 0: yazi boyutu yok)
                        now && b.clientVersion in 0 until GlassesBridge.PLUGIN_VERSION ->
                            "bağlı · eski eklenti (.ehpk'yi güncelleyin)"
                        now -> "bağlı" + screenLabel(b.clientScreen) +
                            (b.clientPackage.takeIf { it.isNotEmpty() }?.let { " · eklenti $it" } ?: "")
                        b.requestCount == 0 -> "eklenti bekleniyor · istek yok"
                        else -> "eklenti bekleniyor · son istek " +
                            "${(System.currentTimeMillis() - b.lastRequestMs) / 1000} sn önce"
                    }
                    if (_state.value.glassesLink != text) _state.update { it.copy(glassesLink = text) }
                    delay(GLASSES_LINK_POLL_MS)
                }
            }
        } else if (!enabled && glasses != null) {
            glassesLinkJob?.cancel()
            glasses?.stop()
            glasses = null
            ListenService.setGlasses(getApplication(), false)
            _state.update { it.copy(glassesLink = null) }
        } else if (!enabled && _state.value.glassesLink != null) {
            _state.update { it.copy(glassesLink = null) }
        }
    }

    /** Eklentinin bildirdigi duzen → ayarlardaki baglanti satirina ek: " · büyük yazı 48 px" (bilinmiyorsa bos). */
    private fun screenLabel(desc: String): String {
        val parts = desc.split(' ')
        // demo (Ayarlar → G2 DEMO): "demo4 buyuk 48px sabit manrope 700 4satir" / "demo2 normal"
        if (parts[0].startsWith("demo")) {
            val lines = parts.firstOrNull { it.endsWith("satir") }?.removeSuffix("satir")
            return " · demo ${parts[0].removePrefix("demo")}" +
                screenLabel(parts.drop(1).filterNot { it.endsWith("satir") }.joinToString(" ")) +
                (lines?.let { " · $it satır" } ?: "")
        }
        return when (parts[0]) {
            "buyuk" -> " · büyük yazı" + (parts.getOrNull(1)?.removeSuffix("px")?.toIntOrNull()?.let { " $it px" } ?: "") +
                (if ("sabit" in parts.drop(2)) " sabit" else "") + (if ("tek" in parts.drop(2)) " tek sayfa" else "") +
                // eklentinin cizdigi font + kalinlik ("... lexend 300"; APK #105 sonrasi)
                (parts.drop(2).firstNotNullOfOrNull { GlassesState.FONTS[it] }?.let { " · ${it.substringBefore(' ').uppercase(java.util.Locale.ROOT)}" } ?: "") +
                (parts.drop(2).firstNotNullOfOrNull { it.toIntOrNull()?.let { w -> GlassesState.WEIGHTS[w] } }
                    ?.let { " $it" } ?: "")
            "normal" -> " · normal yazı"
            "arapca" -> " · arapça + meal"
            // Kur'an dinleme: tam ekran Arapca ("arapcab 48px")
            "arapcab" -> " · büyük arapça" + (parts.getOrNull(1)?.removeSuffix("px")?.toIntOrNull()?.let { " $it px" } ?: "")
            else -> ""
        }
    }

    /** Eklenti dosyalari (assets/g2) + fontlar (Arapca goruntu, buyuk yazi); bir kez okunup tutulur. */
    private fun glassesFile(name: String): ByteArray? {
        synchronized(glassesFileCache) {
            glassesFileCache[name]?.let { return it }
            val app = getApplication<Application>()
            val data = try {
                when (name) {
                    // eklenti fontlari: Arapca goruntu (KFGQPC) ve eski eklenti kodunun buyuk yazisi (Manrope 700)
                    "kfgqpc.ttf" -> app.resources.openRawResource(R.font.kfgqpc_hafs).use { it.readBytes() }
                    "manrope.ttf" -> app.resources.openRawResource(R.font.manrope_700).use { it.readBytes() }
                    // buyuk yazi fontlari (Ayarlar → G2 YAZI TİPİ): assets/g2fonts/<id>.ttf — .ehpk paketine girmez
                    else -> if (name.startsWith(G2_FONT_PREFIX)) {
                        app.assets.open("g2fonts/" + name.removePrefix(G2_FONT_PREFIX)).use { it.readBytes() }
                    } else {
                        app.assets.open("g2/$name").use { it.readBytes() }
                    }
                }
            } catch (e: Exception) {
                null
            }
            if (data != null) glassesFileCache[name] = data
            return data
        }
    }

    /** Ekran durumu → gozluk durumu: okunan ayet (adimlanan ara ayet dahil), meal, rekat, zikir / ezan karti. */
    /**
     * Sureyle sayfalama (Ayarlar → G2 SAYFALAMA: SAYFA SÜRESİ, bkz. GlassesPaging): gozlukteki ayetin sayfasi gecen sureye
     * gore. Namazda: ayet gozlukte gorundugunden beri (PageClock; imam sonraki ayete gecince sifirdan). Kur'an dinlerken: calma
     * konumu (duraklatinca durur) ve sayfalar bitmeden sonraki ayete gecilmez — calan ayetin arkasina sessizlik
     * (ReciteController.ensureHold). Sayfa sayisini eklenti bildirir (GlassesBridge.pagesOf); bilinmiyorsa sayfa yine ilerler,
     * eklenti son sayfada durur.
     */
    private fun tickGlassesPage() {
        val s = _state.value
        val pageMs = GlassesPaging.ms(s.settings.glassesPageTenths)
        val b = glasses
        val reciteMode = !s.isListening && (s.recite.open || s.recite.active)
        val linked = b != null && s.settings.glassesEnabled && b.clientConnected()
        if (pageMs <= 0 || !linked) {
            if (s.glassesPageKey.isNotEmpty()) _state.update { it.copy(glassesPageKey = "", glassesPage = 0) }
            pageClock.elapsed("", 0L)
            // ayar kapandi / gozluk yok: bekleyen sayfa beklemesi kaldirilir
            if (reciteMode && s.recite.active && !s.recite.holding) recite.ensureHold(s.recite.item, 0L)
            return
        }
        val key: String
        val elapsed: Long
        if (reciteMode) {
            val r = s.recite
            key = "${r.item.surah}:${r.item.ayah}"
            elapsed = if (r.active) r.pageElapsedMs else 0L
            pageClock.elapsed("", 0L)
        } else {
            val m = s.mushaf
            val a = s.currentAyah
            val shown = s.isListening && m != null && a != null && !s.textHidden && !s.micSilenced &&
                s.ezan == null && s.zikir == null
            key = if (shown) "${m!!.surahOf(a!!)}:${m.ayahNumber(a)}" else ""
            elapsed = pageClock.elapsed(key, System.currentTimeMillis())
        }
        val pages = if (key.isEmpty()) 0 else b!!.pagesOf(key)
        val idx = GlassesPaging.index(elapsed, pageMs, pages).coerceAtMost(MAX_TIMED_PAGE)
        if (key != s.glassesPageKey || idx != s.glassesPage) _state.update { it.copy(glassesPageKey = key, glassesPage = idx) }
        // Kur'an dinlerken: sayfalar bitmeden sonraki ayete gecilmesin
        if (reciteMode && s.recite.active && !s.recite.holding) {
            recite.ensureHold(s.recite.item, GlassesPaging.holdMs(pageMs, pages, s.recite.durationMs))
        }
    }

    /** Gozluk durumuna sureyle sayfayi yaz (ayar kapali / ayet yok / not karti: -1 — sayfa ilerlemeyle). */
    private fun withTimedPage(s: UiState, g: GlassesState): GlassesState {
        if (s.settings.glassesPageTenths <= 0 || g.surah == 0 || g.blank || g.noteTitle.isNotEmpty()) return g
        val key = "${g.surah}:${g.ayah}"
        // sayfa saati bu ayete henuz gecmediyse (en fazla 200 ms) ilk sayfa
        return g.copy(pageIndex = if (s.glassesPageKey == key) s.glassesPage else 0)
    }

    private fun glassesStateOf(s: UiState): GlassesState = withTimedPage(s, glassesStateBase(s))

    private fun glassesStateBase(s: UiState): GlassesState {
        val ezan = s.ezan
        val zikir = s.zikir
        val (noteTitle, noteReading, noteTurkish) = when {
            ezan != null -> Triple(ezan.title, ezan.current?.reading ?: "", ezan.current?.turkish ?: "")
            zikir != null -> Triple(zikir.title, zikir.reading, zikir.turkish)
            else -> Triple("", "", "")
        }
        val status = when {
            !s.isListening -> s.statusText
            s.statusText.contains("kamet") -> "Kamet · Fatiha bekleniyor"
            s.statusText.startsWith("[") -> if (s.simFile != null) "Simülasyon" else "Dinleniyor"
            else -> s.statusText
        }
        val base = GlassesState(
            listening = s.isListening,
            sim = s.simFile != null,
            status = status,
            showArabic = s.settings.glassesArabic,
            bigText = s.settings.glassesBigText,
            textPx = s.settings.glassesTextPx,
            bigHeader = s.settings.glassesBigHeader,
            headerAutoHide = s.settings.glassesHeaderAutoHide,
            hideRakat = s.settings.glassesHideRakat,
            fixedSize = s.settings.glassesFixedSize,
            bigFont = s.settings.glassesFont,
            bigWeight = s.settings.glassesFontWeight,
            onePage = s.settings.glassesOnePage,
            onePageMinPx = s.settings.glassesOnePageMinPx,
            blankHeader = !s.settings.glassesHideBlankHeader,
            hideStatus = s.settings.glassesHideStatus,
            rakat = s.rakatLabel ?: "",
            noteTitle = noteTitle,
            noteReading = noteReading,
            noteTurkish = noteTurkish,
            demo = s.glassesDemo,
            mealLabel = s.settings.glassesMealLabel,
            mealLabelGrow = s.settings.glassesMealLabelGrow,
        )
        // Mikrofon susturuldu: gozlukte uyari karti (namazda kullanicinin baktigi yer gozluk; telefon cepte)
        if (s.micSilenced && s.isListening) {
            return base.copy(noteTitle = "MİKROFON SUSTURULDU", noteReading = "",
                noteTurkish = "Mikrofon kapandı. Telefonda Tilavet Takip'i açın.")
        }
        // Ses kesildi: ayet metni yok, gozlukte bos ekran / ust satirda rekat (zikir / ezan karti varsa o gosterilir)
        if (s.textHidden && s.isListening) return base.copy(blank = true)
        // Kur'an dinleme modu (mikrofon kapaliyken): calan / secili ayet, gorunum dinleme sayfasindan
        if (!s.isListening && (s.recite.open || s.recite.active)) reciteGlassesState(s, base)?.let { return it }
        val m = s.mushaf ?: return base
        val a = s.currentAyah ?: return base
        val surah = m.surahOf(a)
        val first = m.firstShownWord(a)
        val last = m.lastWordOf(a)
        val progress = if (s.hlEnd in first..last) (s.hlEnd - first + 1).toDouble() / (last - first + 1) else 0.0
        return base.copy(
            surah = surah,
            ayah = m.ayahNumber(a),
            surahName = m.surahNameTr(surah),
            surahAyahCount = m.surahAyahCount(surah),
            tentative = s.tentative,
            progress = progress,
            meal = m.meal(a) ?: "",
            arabic = if (s.settings.glassesArabic) m.words(a).joinToString(" ") + " " + arabicDigits(m.ayahNumber(a)) else "",
        )
    }

    override fun onCleared() {
        super.onCleared()
        glassesLinkJob?.cancel()
        glasses?.stop()
        glasses = null
        ListenService.setGlasses(getApplication(), false)
        // oynatici serviste calmaya devam eder (arka planda dinleme); sadece baglanti birakilir
        recite.release()
        stopPipeline()
        recorder.stop()
        asrEngine.close()
        quranIndex?.close()
        mealLoader?.close()
    }
}

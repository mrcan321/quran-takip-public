package com.tilavet.takip

import android.Manifest
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tilavet.takip.ui.components.ReportDialog
import com.tilavet.takip.ui.components.ShareDialog
import com.tilavet.takip.util.RecordingCatalog
import com.tilavet.takip.ui.components.SettingsSheet
import com.tilavet.takip.ui.screens.MainScreen
import com.tilavet.takip.ui.screens.ReciteScreen
import com.tilavet.takip.ui.theme.LocalAppPalette
import com.tilavet.takip.ui.theme.TilavetTheme
import com.tilavet.takip.util.PhoneControl

class MainActivity : ComponentActivity() {
    // Compose'taki viewModel() ile ayni ornek (ayni ViewModelStore)
    private val vm: MainViewModel by viewModels()

    // On plan servisi bildirimi (Android 13+); ardindan arka plan izni (iki pencere ust uste acilmasin)
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!PhoneControl.isBackgroundUnrestricted(this)) PhoneControl.requestBackgroundUnrestricted(this)
    }

    companion object {
        /** Arka plan / bildirim izni bu surec icinde bir kez istenir (reddedilirse Ayarlar → ARKA PLANDA ÇALIŞMA uyarir). */
        private var askedPermissions = false

        // Ekran yonu: SharedPreferences (DataStore asenkron — acilista once dikey cizilip sonra donmesin)
        private const val UI_PREFS = "tilavet_ui"
        private const val KEY_LANDSCAPE = "landscape"
    }

    /**
     * Ekran yonu sadece ust bardaki dondur ikonuyla degisir (kullanici 04.11: "telefonun hareketiyle tetiklenmesin"):
     * sabit PORTRAIT / LANDSCAPE (sensorLandscape degil — telefon ters cevrilince de donmez). Secim kalici.
     * Manifest'te configChanges → aktivite yeniden olusmaz, dinleme / liste konumu / pencereler oldugu gibi kalir.
     */
    private var landscape by mutableStateOf(false)

    private fun applyOrientation() {
        requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        applySystemBars()
    }

    /**
     * Yatayda tam ekran (kullanici 04.11): ustteki saat / bildirim / pil ve yandaki gezinme tuslari gizli, ayetlere yer
     * kalsin; kenardan kaydirinca birkac saniye gorunup yine gizlenir. Dikeyde sistem cubuklari normal.
     */
    private fun applySystemBars() {
        val ctl = WindowCompat.getInsetsController(window, window.decorView)
        if (landscape) {
            ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            ctl.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onResume() {
        super.onResume()
        // Baska uygulamadan / kilit ekranindan donunce bazi telefonlarda cubuklar geri geliyor: yatayda yine gizle
        if (landscape) applySystemBars()
    }

    private fun toggleOrientation() {
        landscape = !landscape
        getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LANDSCAPE, landscape).apply()
        applyOrientation()
    }

    override fun onStart() {
        super.onStart()
        // Dinlerken on plan servisi arka planda baslatilamadiysa simdi ac (bkz. MainViewModel.onAppForeground)
        vm.onAppForeground()
        // Kullanici: "telefondaki app arka planda surekli acik kalabilsin; gerekirse izin istesin, arka plan izni istesin
        // yoksa uyarsin" → pil kisitlamasi muafiyeti (Android'in izin penceresi) + bildirim izni, acilista bir kez
        if (!askedPermissions) {
            askedPermissions = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else if (!PhoneControl.isBackgroundUnrestricted(this)) {
                PhoneControl.requestBackgroundUnrestricted(this)
            }
        }
    }

    override fun onStop() {
        vm.onAppBackground()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        landscape = getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LANDSCAPE, false)
        applyOrientation()

        setContent {
            val viewModel: MainViewModel = viewModel()
            val state by viewModel.state.collectAsStateWithLifecycle()

            TilavetTheme(appTheme = state.settings.theme) {
                AppRoot(viewModel = viewModel, landscape = landscape, onRotate = { toggleOrientation() })
            }
        }
    }
}

@Composable
private fun AppRoot(viewModel: MainViewModel, landscape: Boolean, onRotate: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val palette = LocalAppPalette.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* sonuç sessizce kabul */ }

    // Dinlerken / simulasyonda ekran kararmasin: kullanici ekrana dokunmadan takibi izliyor (namazda ve
    // kayitli sesi dinlerken). Durunca normal zaman asimina doner.
    val view = LocalView.current
    DisposableEffect(state.isListening) {
        view.keepScreenOn = state.isListening
        onDispose { view.keepScreenOn = false }
    }

    // Simulasyon: telefondan ses dosyasi sec (WAV; baska bicimde baslik okunamaz → ekranda hata)
    val wavPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) viewModel.startSimulation(uri) }

    // 📤 penceresi: Download/Tilavet Takip klasorunu bir kez sec (yeniden kurulumdan sonra eski kayitlar icin)
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) viewModel.setRecordingsFolder(uri) }

    // Kur'an dinleme sayfasi acikken geri tusu sayfayi kapatir (calma surer; bildirimden / sayfadan durur)
    BackHandler(enabled = state.recite.open) { viewModel.closeRecite() }

    Box(modifier = Modifier.fillMaxSize().background(palette.bg)) {
        if (state.recite.open) ReciteScreen(
            state = state,
            onClose = { viewModel.closeRecite() },
            onOpenSettings = { viewModel.openSettings() },
            onSelectAyah = { viewModel.reciteSelectAyah(it) },
            onSelectSurah = { viewModel.reciteSelectSurah(it) },
            onTogglePlay = { viewModel.reciteTogglePlay() },
            onStop = { viewModel.reciteStop() },
            onNext = { viewModel.reciteNext() },
            onPrevious = { viewModel.recitePrevious() },
            onSeek = { viewModel.reciteSeek(it) },
            onReciter = { viewModel.setReciteReciter(it) },
            onDisplay = { viewModel.setReciteDisplay(it) },
            onMeal = { viewModel.setMealId(it) },
            onDownload = { viewModel.reciteDownload(it) },
            onCancelDownload = { viewModel.reciteCancelDownload() },
            onDeleteDownloads = { viewModel.reciteDeleteDownloads() },
            onClearDownloadMessage = { viewModel.reciteClearDownloadMessage() },
        ) else MainScreen(
            state = state,
            onToggleListening = {
                if (!state.isListening) {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
                viewModel.toggleListening()
            },
            onOpenSettings = { viewModel.openSettings() },
            onAsrTest = {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                viewModel.runAsrTest()
            },
            onLogExport = { viewModel.openShare() },
            onReport = { viewModel.openReport() },
            onEzanDismiss = { viewModel.dismissEzan() },
            onZikirDismiss = { viewModel.dismissZikir() },
            // Durum satirinin en saginda: hangi CI build'i / commit test ediliyor
            buildLabel = if (BuildConfig.CI_BUILD > 0) "#${BuildConfig.CI_BUILD} · ${BuildConfig.GIT_SHA}"
            else BuildConfig.GIT_SHA,
            onSimMenuOpen = { viewModel.refreshSimRecordings() },
            onSimRecording = { viewModel.startSimulation(it) },
            onSimPickFile = { wavPicker.launch(arrayOf("audio/*")) },
            onSimStop = { viewModel.toggleListening() },
            landscape = landscape,
            onRotate = onRotate,
            onOpenRecite = { viewModel.openRecite() },
        )

        state.reportFile?.let { f ->
            ReportDialog(file = f, onShare = { viewModel.shareReport() }, onDismiss = { viewModel.closeReport() })
        }

        // 📤 Kayitlari paylas: son 30 oturum, coklu secim
        if (state.shareOpen) {
            ShareDialog(
                recordings = state.shareList,
                onShare = { selected, logcat -> viewModel.shareRecordings(selected, logcat) },
                onDismiss = { viewModel.closeShare() },
                info = state.shareInfo,
                folderLinked = state.shareFolderLinked,
                onPickFolder = { folderPicker.launch(RecordingCatalog.folderHint()) },
            )
        }

        if (state.showSettingsSheet) {
            val context = LocalContext.current
            SettingsSheet(
                settings = state.settings,
                onDismiss = { viewModel.closeSettings() },
                onTheme = { viewModel.setTheme(it) },
                onArabicSize = { viewModel.setArabicSize(it) },
                onMealSize = { viewModel.setMealSize(it) },
                onTextMode = { viewModel.setTextMode(it) },
                onFitToScreen = { viewModel.setFitToScreen(it) },
                meals = state.meals,
                onMealId = { viewModel.setMealId(it) },
                onMotion = { viewModel.setMotion(it) },
                onIdleOpacity = { viewModel.setIdleOpacity(it) },
                onSkippedAyahTenths = { viewModel.setSkippedAyahTenths(it) },
                onTextHoldTenths = { viewModel.setTextHoldTenths(it) },
                onReciteGapTenths = { viewModel.setReciteGapTenths(it) },
                onReportNamazCount = { viewModel.setReportNamazCount(it) },
                onAutoStopAfterNamaz = { viewModel.setAutoStopAfterNamaz(it) },
                onAdvancedTestMode = { viewModel.setAdvancedTestMode(it) },
                bgUnrestricted = state.bgUnrestricted,
                onRequestBackground = { PhoneControl.requestBackgroundUnrestricted(context) },
                dndAccess = state.dndAccess,
                onMuteOnRecording = {
                    viewModel.setMuteOnRecording(it)
                    // tam sessiz icin Rahatsiz Etmeyin erisimi: acilirken yoksa sistem ayarina gotur
                    if (it && !state.dndAccess) PhoneControl.requestDndAccess(context)
                },
                onRequestDnd = { PhoneControl.requestDndAccess(context) },
                glassesDemo = state.glassesDemo,
                onGlassesDemo = { viewModel.setGlassesDemo(it) },
                glassesLink = state.glassesLink,
                onGlassesEnabled = { viewModel.setGlassesEnabled(it) },
                onGlassesArabic = { viewModel.setGlassesArabic(it) },
                onGlassesBigText = { viewModel.setGlassesBigText(it) },
                onGlassesTextPx = { viewModel.setGlassesTextPx(it) },
                onGlassesBigHeader = { viewModel.setGlassesBigHeader(it) },
                onGlassesFixedSize = { viewModel.setGlassesFixedSize(it) },
                onGlassesHideRakat = { viewModel.setGlassesHideRakat(it) },
                onGlassesFont = { viewModel.setGlassesFont(it) },
                onGlassesFontWeight = { viewModel.setGlassesFontWeight(it) },
                onGlassesOnePage = { viewModel.setGlassesOnePage(it) },
                onGlassesOnePageMinPx = { viewModel.setGlassesOnePageMinPx(it) },
                onGlassesPageTenths = { viewModel.setGlassesPageTenths(it) },
                onGlassesHideBlankHeader = { viewModel.setGlassesHideBlankHeader(it) },
                onGlassesHideStatus = { viewModel.setGlassesHideStatus(it) },
                onGlassesMealLabel = { viewModel.setGlassesMealLabel(it) },
                onGlassesMealLabelGrow = { viewModel.setGlassesMealLabelGrow(it) },
                onGlassesHeaderAutoHide = { viewModel.setGlassesHeaderAutoHide(it) },
                onMinConfidence = { viewModel.setMinConfidence(it) },
                onMinConfidenceFirstLock = { viewModel.setMinConfidenceFirstLock(it) },
                onWindowSlack = { viewModel.setWindowSlack(it) },
                onAsrDecoder = { viewModel.setAsrDecoder(it) },
            )
        }
    }
}

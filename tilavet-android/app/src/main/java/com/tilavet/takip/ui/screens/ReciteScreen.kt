package com.tilavet.takip.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tilavet.takip.UiState
import com.tilavet.takip.data.MealCatalog
import com.tilavet.takip.data.MushafData
import com.tilavet.takip.recite.ReciteDisplay
import com.tilavet.takip.recite.ReciteDownloadService
import com.tilavet.takip.recite.RecitePlan
import com.tilavet.takip.recite.Reciter
import com.tilavet.takip.recite.Reciters
import com.tilavet.takip.ui.components.IconBtn
import com.tilavet.takip.ui.components.MushafList
import com.tilavet.takip.ui.components.headerBackground
import com.tilavet.takip.ui.components.ornateBackground
import com.tilavet.takip.ui.components.tracking
import com.tilavet.takip.ui.theme.LocalAppPalette
import com.tilavet.takip.ui.theme.LocalAppStyle
import java.util.Locale
import kotlin.math.abs

/** Calan ayet ekranin ustunden bu kadar asagida durur (onceki ayetin sonu gorunur; ana ekranla ayni). */
private val RECITE_TOP_OFFSET = 90.dp

/** Bu kadar satirdan uzaktaki ayete animasyonsuz atlanir (sure secimi vb.). */
private const val RECITE_FAR_JUMP_ITEMS = 8

/**
 * Kur'an dinleme modu (alt bardaki kulaklik). Kullanici (19.12): "ses tanima kullanmadan yolda yururken Kur'an dinleyip
 * takip edebilsin": kari, meal ve gorunum (Arapca / meal / ikisi) secilir, listede ayete dokunulur ya da sure secilir,
 * oynat → ses (ilk etapta internetten, istenirse telefona indirilmis) ayet ayet calar; liste calan ayete kayar, alt barda
 * sure / ayet, gecen sure ve ileri-geri sarma. Gorunum ve calan ayet aninda G2 gozluge gider (yazi boyutu vb. Ayarlar'daki
 * G2 ayarlari). Arka planda / ekran kapaliyken calmaya devam eder (PlaybackService, bildirimde oynat / duraklat).
 * Indirme istege bagli: ust bardaki indirme ikonu → bu ayet / bu sure / tum kiraat / indirilenleri sil.
 */
@Composable
fun ReciteScreen(
    state: UiState,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelectAyah: (Int) -> Unit,
    onSelectSurah: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onStop: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onReciter: (String) -> Unit,
    onDisplay: (String) -> Unit,
    onMeal: (String) -> Unit,
    onDownload: (String) -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteDownloads: () -> Unit,
    onClearDownloadMessage: () -> Unit,
) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    val mushaf = state.mushaf
    val r = state.recite
    val item = r.item
    val display = state.settings.reciteDisplay
    val showArabic = ReciteDisplay.showArabic(display)
    val showMeal = ReciteDisplay.showMeal(display)
    val reciter = Reciters.byId(state.settings.reciteReciter)
    val surahName = mushaf?.surahNameTr(item.surah) ?: "Sure ${item.surah}"
    val ayahLabel = if (item.isBasmala) "$surahName · Besmele" else "$surahName: ${item.ayah}"

    // Calan / secili ayet (besmelede surenin 1. ayetinin karti, kaydirma sure basligina)
    val currentAyah: Int? = mushaf?.ayahIndex(item.surah, if (item.isBasmala) 1 else item.ayah)
    val targetItem: Int? = if (mushaf != null && currentAyah != null) {
        mushaf.listIndexOfAyah(currentAyah).let { if (item.isBasmala) (it - 1).coerceAtLeast(0) else it }
    } else null

    var reciterDialog by remember { mutableStateOf(false) }
    var surahDialog by remember { mutableStateOf(false) }
    var mealDialog by remember { mutableStateOf(false) }

    // Takip: calan ayete kayar; parmakla kaydirinca durur (ana ekrandaki gibi), ok butonu / ayete dokunma / oynat devam ettirir
    val listState = rememberLazyListState()
    var followPaused by remember { mutableStateOf(false) }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) followPaused = true }
    LaunchedEffect(r.playing) { if (r.playing) followPaused = false }
    val density = LocalDensity.current
    val offsetPx = with(density) { RECITE_TOP_OFFSET.roundToPx() }
    LaunchedEffect(targetItem, followPaused, mushaf) {
        if (targetItem == null || followPaused) return@LaunchedEffect
        reciteScroll(listState, targetItem, offsetPx, animate = state.settings.motion > 0f)
    }
    var barHeightPx by remember { mutableStateOf(0) }
    val barHeight = with(density) { barHeightPx.toDp() }

    val rootBg = if (style.ornate) Modifier.ornateBackground(palette, style) else Modifier.background(palette.bg)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(rootBg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        ReciteHeader(
            surahName = surahName,
            surahNo = item.surah,
            reciter = reciter,
            playing = r.playing,
            localFiles = state.reciteLocalFiles,
            localBytes = state.reciteLocalBytes,
            ayahLabel = ayahLabel,
            surahAyahCount = RecitePlan.ayahCount(item.surah),
            downloadRunning = state.reciteDownload.running,
            onBack = onClose,
            onSettings = onOpenSettings,
            onDownload = onDownload,
            onDeleteDownloads = onDeleteDownloads,
        )
        ReciteOptions(
            reciter = reciter,
            surahLabel = "${item.surah}. $surahName",
            mealName = state.meals.firstOrNull { it.id == state.settings.mealId }?.name ?: "Meal",
            display = display,
            onReciter = { reciterDialog = true },
            onSurah = { surahDialog = true },
            onMeal = { if (state.meals.isNotEmpty()) mealDialog = true },
            onDisplay = onDisplay,
        )
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (mushaf != null) {
                MushafList(
                    mushaf = mushaf,
                    listState = listState,
                    currentAyah = currentAyah,
                    tentative = false,
                    // calarken ayetin tamami vurgulu (kelime kelime tahmin yok — ses ayet ayet, ayet kesin)
                    hlStart = if (r.active && !item.isBasmala && currentAyah != null) mushaf.firstShownWord(currentAyah) else -1,
                    hlEnd = if (r.active && !item.isBasmala && currentAyah != null) mushaf.lastWordOf(currentAyah) else -1,
                    arabicSizeSp = state.settings.arabicSize.toFloat(),
                    mealSizeSp = state.settings.mealSize.toFloat(),
                    idleOpacity = state.settings.idleOpacity / 100f,
                    motion = state.settings.motion.coerceAtLeast(0.001f),
                    contentPadding = PaddingValues(top = 6.dp, bottom = barHeight + 24.dp),
                    showArabic = showArabic,
                    showMeal = showMeal,
                    onAyahClick = { a ->
                        followPaused = false
                        onSelectAyah(a)
                    },
                    onSurahClick = { s ->
                        followPaused = false
                        onSelectSurah(s)
                    },
                )
            } else {
                Text(
                    text = "Kur'an yükleniyor…",
                    fontFamily = style.body,
                    color = palette.fgDim,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            if (followPaused && targetItem != null) {
                val up = targetItem < listState.firstVisibleItemIndex
                RoundIcon(
                    icon = if (up) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    description = "Çalan ayete dön",
                    onClick = { followPaused = false },
                    size = 48.dp,
                    iconSize = 30.dp,
                    filled = true,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 18.dp, bottom = barHeight + 14.dp),
                )
            }

            PlayerBar(
                state = state,
                ayahLabel = ayahLabel,
                onTogglePlay = onTogglePlay,
                onStop = onStop,
                onNext = onNext,
                onPrevious = onPrevious,
                onSeek = onSeek,
                onCancelDownload = onCancelDownload,
                onClearDownloadMessage = onClearDownloadMessage,
                modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeightPx = it.height },
            )
        }
    }

    if (reciterDialog) {
        ReciterDialog(
            current = reciter.id,
            onSelect = {
                reciterDialog = false
                onReciter(it)
            },
            onDismiss = { reciterDialog = false },
        )
    }
    if (surahDialog && mushaf != null) {
        SurahDialog(
            mushaf = mushaf,
            current = item.surah,
            onSelect = {
                surahDialog = false
                followPaused = false
                onSelectSurah(it)
            },
            onDismiss = { surahDialog = false },
        )
    }
    if (mealDialog) {
        MealDialog(
            meals = state.meals,
            current = state.settings.mealId,
            onSelect = {
                mealDialog = false
                onMeal(it)
            },
            onDismiss = { mealDialog = false },
        )
    }
}

private suspend fun reciteScroll(listState: LazyListState, itemIndex: Int, offsetPx: Int, animate: Boolean) {
    val near = abs(itemIndex - listState.firstVisibleItemIndex) <= RECITE_FAR_JUMP_ITEMS
    if (animate && near) listState.animateScrollToItem(itemIndex, scrollOffset = -offsetPx)
    else listState.scrollToItem(itemIndex, scrollOffset = -offsetPx)
}

/** "1:05" */
private fun clock(ms: Long): String {
    val sec = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60)
}

private fun mb(bytes: Long): String =
    if (bytes >= 1024L * 1024 * 1024) String.format(Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    else String.format(Locale.ROOT, "%.0f MB", bytes / (1024.0 * 1024))

// ============================================================
// Ust bar: geri, baslik (sure + kari), indirme menusu, ayarlar
// ============================================================

@Composable
private fun ReciteHeader(
    surahName: String,
    surahNo: Int,
    reciter: Reciter,
    playing: Boolean,
    localFiles: Int,
    localBytes: Long,
    ayahLabel: String,
    surahAyahCount: Int,
    downloadRunning: Boolean,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    onDownload: (String) -> Unit,
    onDeleteDownloads: () -> Unit,
) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    var menu by remember { mutableStateOf(false) }
    var confirmAll by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(bottomStart = 26.dp, bottomEnd = 26.dp)
    val container = if (style.ornate) Modifier
        .shadow(14.dp, shape, ambientColor = style.shadow, spotColor = style.shadow)
        .headerBackground(style)
    else Modifier.background(palette.bg)
    val onTitle = if (style.ornate) style.onHeader else palette.fg
    val onSub = if (style.ornate) style.onHeaderDim else palette.fgDim

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(container)
            .statusBarsPadding()
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp),
    ) {
        IconBtn(onClick = onBack, contentDescription = "Geri", icon = Icons.AutoMirrored.Filled.ArrowBack)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = (if (playing) "KUR'AN DİNLENİYOR · " else "KUR'AN DİNLE · ") + reciter.name.uppercase(Locale("tr")),
                fontFamily = style.label,
                fontWeight = FontWeight.SemiBold,
                fontSize = 9.5.sp,
                letterSpacing = 1.2.sp,
                color = onSub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "$surahName  ·  $surahNo",
                fontFamily = style.display,
                fontWeight = FontWeight.SemiBold,
                fontSize = 21.sp,
                lineHeight = 27.sp,
                color = onTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconBtn(onClick = { menu = true }, contentDescription = "İndir", icon = Icons.Filled.Download)
            DropdownMenu(
                expanded = menu,
                onDismissRequest = { menu = false },
                modifier = Modifier.background(palette.bgElev),
            ) {
                Text(
                    text = "TELEFONA İNDİR · ${reciter.name.uppercase(Locale("tr"))}",
                    fontFamily = style.label,
                    fontWeight = if (style.ornate) FontWeight.Bold else null,
                    fontSize = 9.sp,
                    letterSpacing = style.tracking(0.8f).sp,
                    color = if (style.ornate) style.goldInk else palette.accent,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
                Text(
                    text = if (localFiles > 0) "Telefonda $localFiles dosya · ${mb(localBytes)} (internetsiz çalar)"
                    else "İndirilen yok — ses internetten çalınıyor",
                    fontFamily = style.body,
                    fontSize = 11.sp,
                    color = palette.fgDim,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 4.dp),
                )
                MenuRow("Bu ayeti indir ($ayahLabel)", enabled = !downloadRunning) {
                    menu = false
                    onDownload(ReciteDownloadService.KIND_AYAH)
                }
                MenuRow("Bu sureyi indir ($surahName · $surahAyahCount ayet)", enabled = !downloadRunning) {
                    menu = false
                    onDownload(ReciteDownloadService.KIND_SURAH)
                }
                MenuRow("Tüm kıraati indir (~${mb(reciter.approxFullMb * 1024L * 1024L)})", enabled = !downloadRunning) {
                    menu = false
                    confirmAll = true
                }
                if (localFiles > 0) {
                    MenuRow("İndirilenleri sil (${mb(localBytes)})", enabled = !downloadRunning) {
                        menu = false
                        confirmDelete = true
                    }
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        IconBtn(onClick = onSettings, contentDescription = "Ayarlar", icon = Icons.Outlined.Settings)
    }

    if (confirmAll) {
        ConfirmDialog(
            title = "Tüm kıraati indir",
            text = "${reciter.name} — 114 sure, 6236 ayet, yaklaşık ${mb(reciter.approxFullMb * 1024L * 1024L)}. " +
                "Wi-Fi önerilir. İndirme arka planda sürer, bildirimden iptal edilebilir; telefonda olan ayetler internetsiz çalar.",
            confirm = "İNDİR",
            onConfirm = {
                confirmAll = false
                onDownload(ReciteDownloadService.KIND_ALL)
            },
            onDismiss = { confirmAll = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "İndirilenleri sil",
            text = "${reciter.name} kıraatinin telefondaki $localFiles dosyası (${mb(localBytes)}) silinsin mi? " +
                "Sonra ses yine internetten çalınır.",
            confirm = "SİL",
            onConfirm = {
                confirmDelete = false
                onDeleteDownloads()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun MenuRow(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    DropdownMenuItem(
        text = {
            Text(text = text, fontFamily = style.label, fontSize = 12.sp, color = if (enabled) palette.fg else palette.fgFaded)
        },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.bgElev,
        title = { Text(title, fontFamily = style.display, fontWeight = FontWeight.SemiBold, color = palette.fg) },
        text = { Text(text, fontFamily = style.body, fontSize = 14.sp, lineHeight = 20.sp, color = palette.fgDim) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirm, fontFamily = style.label, fontWeight = FontWeight.Bold, color = palette.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("VAZGEÇ", fontFamily = style.label, color = palette.fgDim)
            }
        },
    )
}

// ============================================================
// Secenekler: kari, sure, gorunum (Arapca / meal / ikisi), meal
// ============================================================

@Composable
private fun ReciteOptions(
    reciter: Reciter,
    surahLabel: String,
    mealName: String,
    display: String,
    onReciter: () -> Unit,
    onSurah: () -> Unit,
    onMeal: () -> Unit,
    onDisplay: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 10.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OptionChip(title = "KÂRİ", value = reciter.name, onClick = onReciter, modifier = Modifier.weight(1f))
            OptionChip(title = "SURE", value = surahLabel, onClick = onSurah, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            DisplaySegments(current = display, onSelect = onDisplay, modifier = Modifier.weight(1.25f))
            OptionChip(
                title = "MEAL",
                value = mealName,
                onClick = onMeal,
                enabled = ReciteDisplay.showMeal(display),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun OptionChip(title: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .background(palette.bgElev, shape)
            .border(1.dp, if (style.ornate) style.gold.copy(alpha = 0.35f) else palette.borderStrong, shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = style.label,
                fontWeight = if (style.ornate) FontWeight.Bold else null,
                fontSize = 8.5.sp,
                letterSpacing = style.tracking(1f).sp,
                color = if (style.ornate) style.goldInk else palette.fgFaded,
            )
            Text(
                text = value,
                fontFamily = style.body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = if (enabled) palette.fg else palette.fgFaded,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = palette.fgDim, modifier = Modifier.size(18.dp))
    }
}

/** Gorunum: ARAPÇA / MEAL / İKİSİ — telefondaki liste ve gozluk ayni anda degisir. */
@Composable
private fun DisplaySegments(current: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .height(44.dp)
            .background(palette.bgElev, shape)
            .border(1.dp, if (style.ornate) style.gold.copy(alpha = 0.35f) else palette.borderStrong, shape)
            .padding(3.dp),
    ) {
        for (mode in ReciteDisplay.ALL) {
            val active = mode == current
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (active) palette.accent else Color.Transparent, RoundedCornerShape(9.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(mode) },
            ) {
                Text(
                    text = ReciteDisplay.label(mode),
                    fontFamily = style.label,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    letterSpacing = style.tracking(0.6f).sp,
                    color = if (active) (if (style.ornate) style.onHeader else palette.bg) else palette.fgDim,
                    maxLines = 1,
                )
            }
        }
    }
}

// ============================================================
// Alt bar: calan ayet, sure (sarma cubugu), oynat / duraklat / onceki / sonraki / dur, indirme durumu
// ============================================================

@Composable
private fun PlayerBar(
    state: UiState,
    ayahLabel: String,
    onTogglePlay: () -> Unit,
    onStop: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onCancelDownload: () -> Unit,
    onClearDownloadMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    val r = state.recite
    val dl = state.reciteDownload

    val barShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    val container = if (style.ornate) Modifier
        .shadow(18.dp, barShape, clip = false, ambientColor = style.shadow, spotColor = style.shadow)
        .background(palette.bgElev, barShape)
        .drawBehind {
            val inset = 26.dp.toPx()
            drawLine(
                Brush.horizontalGradient(
                    listOf(style.gold.copy(alpha = 0f), style.gold.copy(alpha = 0.55f), style.gold.copy(alpha = 0f)),
                    startX = inset, endX = size.width - inset,
                ),
                Offset(inset, 0.5f), Offset(size.width - inset, 0.5f), strokeWidth = 1.dp.toPx(),
            )
        }
    else Modifier
        .background(palette.bgElev, barShape)
        .border(1.dp, palette.border, barShape)

    // Sarma cubugu: surukleme bitince sarar (surerken konum titremesin). Sure = ayetin sesi (ayet arasi bekleme haric —
    // beklemede cubuk sonda durur, sagda "BEKLEME")
    var dragMs by remember { mutableStateOf<Float?>(null) }
    val dur = r.audioMs.coerceAtLeast(0L)
    val pos = (dragMs?.toLong() ?: r.positionMs).coerceIn(0L, if (dur > 0) dur else 0L)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(container)
            .navigationBarsPadding()
            .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = ayahLabel,
                fontFamily = style.display,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
                color = palette.fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val source = when {
                r.buffering -> "YÜKLENİYOR…"
                r.inGap -> "BEKLEME"
                r.active && r.fromLocal -> "TELEFONDA"
                r.active -> "İNTERNET"
                else -> ""
            }
            if (source.isNotEmpty()) {
                Text(
                    text = source,
                    fontFamily = style.label,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.sp,
                    letterSpacing = style.tracking(0.8f).sp,
                    color = if (style.ornate) style.goldInk else palette.accent,
                )
            }
        }
        Slider(
            value = pos.toFloat(),
            onValueChange = { dragMs = it },
            onValueChangeFinished = {
                dragMs?.let { onSeek(it.toLong()) }
                dragMs = null
            },
            valueRange = 0f..(if (dur > 0) dur.toFloat() else 1f),
            enabled = r.active && dur > 0,
            colors = SliderDefaults.colors(
                thumbColor = palette.accent,
                activeTrackColor = palette.accent,
                inactiveTrackColor = palette.fgGhost,
                disabledThumbColor = palette.fgGhost,
                disabledActiveTrackColor = palette.fgGhost,
                disabledInactiveTrackColor = palette.fgGhost,
            ),
            modifier = Modifier.fillMaxWidth().height(30.dp),
        )
        Row {
            Text(clock(pos), fontFamily = style.label, fontSize = 10.sp, color = palette.fgDim)
            Spacer(Modifier.weight(1f))
            // ayet arasi bekleme aciksa sesin suresinin yaninda "+1,0 sn" (Ayarlar → AYET ARASI BEKLEME)
            val gap = if (r.active && r.gapMs > 0) "  +${r.gapMs / 1000},${(r.gapMs % 1000) / 100} sn" else ""
            Text(
                if (dur > 0) clock(dur) + gap else "—",
                fontFamily = style.label, fontSize = 10.sp, color = palette.fgDim,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
            modifier = Modifier.fillMaxWidth(),
        ) {
            RoundIcon(Icons.Filled.Stop, "Durdur", onStop, size = 40.dp, iconSize = 18.dp, enabled = r.active)
            RoundIcon(Icons.Filled.SkipPrevious, "Önceki ayet", onPrevious, size = 46.dp, iconSize = 24.dp)
            PlayButton(playing = r.playing || r.buffering, onClick = onTogglePlay)
            RoundIcon(Icons.Filled.SkipNext, "Sonraki ayet", onNext, size = 46.dp, iconSize = 24.dp)
            // dengeleyici: oynat ortada kalsin
            Spacer(Modifier.size(40.dp))
        }
        val note = when {
            r.error != null -> r.error
            dl.running -> "İndiriliyor: ${dl.what} · ${dl.done}/${dl.total}" + (if (dl.bytes > 0) " · ${mb(dl.bytes)}" else "") +
                (if (dl.failed > 0) " · ${dl.failed} hata" else "")
            dl.message != null -> dl.message
            else -> null
        }
        if (note != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Text(
                    text = note,
                    fontFamily = style.body,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = if (r.error != null) palette.accent else palette.fgDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (r.error == null && (dl.running || dl.message != null)) {
                    TextButton(onClick = if (dl.running) onCancelDownload else onClearDownloadMessage) {
                        Text(
                            text = if (dl.running) "İPTAL" else "TAMAM",
                            fontFamily = style.label,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = palette.accent,
                        )
                    }
                }
            }
        }
    }
}

/** Oynat / duraklat: alt bardaki ana eylem (mikrofon dugmesiyle ayni gorunum). */
@Composable
private fun PlayButton(playing: Boolean, onClick: () -> Unit) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    val haptic = LocalHapticFeedback.current
    val base = if (style.ornate) Modifier
        .size(60.dp)
        .shadow(10.dp, CircleShape, ambientColor = style.shadow, spotColor = style.shadow)
        .background(Brush.verticalGradient(listOf(style.headerBottom, palette.accent)), CircleShape)
        .border(1.dp, style.gold.copy(alpha = if (playing) 0.95f else 0.6f), CircleShape)
    else Modifier
        .size(58.dp)
        .background(palette.accent, CircleShape)
    Box(
        contentAlignment = Alignment.Center,
        modifier = base.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onClick()
        },
    ) {
        Icon(
            imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
            contentDescription = if (playing) "Duraklat" else "Oynat",
            tint = if (style.ornate) style.onHeader else palette.bg,
            modifier = Modifier.size(30.dp),
        )
    }
}

@Composable
private fun RoundIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    size: Dp,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    val haptic = LocalHapticFeedback.current
    val bg = when {
        filled -> palette.accent
        style.ornate -> style.mint
        else -> palette.bgElev
    }
    val tint = when {
        !enabled -> palette.fgGhost
        filled -> if (style.ornate) style.onHeader else palette.bg
        else -> palette.accent
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .then(if (filled) Modifier.shadow(6.dp, CircleShape) else Modifier)
            .background(bg, CircleShape)
            .border(1.dp, if (style.ornate) style.gold.copy(alpha = if (filled) 0.7f else 0.35f) else palette.borderStrong, CircleShape)
            .clickable(enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(iconSize))
    }
}

// ============================================================
// Secim pencereleri: kari, sure, meal
// ============================================================

@Composable
private fun PickerDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    val shape = RoundedCornerShape(20.dp)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 640.dp)
                .background(palette.bgElev, shape)
                .border(1.dp, if (style.ornate) style.gold.copy(alpha = 0.55f) else palette.borderStrong, shape)
                .padding(vertical = 16.dp),
        ) {
            Text(
                text = title,
                fontFamily = style.label,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                letterSpacing = style.tracking(1.2f).sp,
                color = if (style.ornate) style.goldInk else palette.accent,
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp),
            )
            content()
        }
    }
}

@Composable
private fun PickRow(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalAppPalette.current
    val style = LocalAppStyle.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) palette.accentDim else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = style.body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = if (selected) palette.accent else palette.fg,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(text = subtitle, fontFamily = style.body, fontSize = 11.sp, color = palette.fgDim, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ReciterDialog(current: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    PickerDialog(title = "KÂRİ SEÇ", onDismiss = onDismiss) {
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(Reciters.ALL, key = { it.id }) { rc ->
                PickRow(
                    title = rc.name,
                    subtitle = "${rc.style} · ${rc.kbps} kbit/s · tümü ~${mb(rc.approxFullMb * 1024L * 1024L)}",
                    selected = rc.id == current,
                    onClick = { onSelect(rc.id) },
                )
            }
        }
    }
}

@Composable
private fun SurahDialog(mushaf: MushafData, current: Int, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (current - 3).coerceAtLeast(0))
    PickerDialog(title = "SURE SEÇ", onDismiss = onDismiss) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items((1..RecitePlan.SURAH_COUNT).toList(), key = { it }) { s ->
                PickRow(
                    title = "$s. ${mushaf.surahNameTr(s)}",
                    subtitle = "${RecitePlan.ayahCount(s)} ayet" + (mushaf.surahInfo(s)?.nameAr?.let { " · $it" } ?: ""),
                    selected = s == current,
                    onClick = { onSelect(s) },
                )
            }
        }
    }
}

@Composable
private fun MealDialog(meals: List<MealCatalog.MealEdition>, current: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    PickerDialog(title = "MEAL SEÇ", onDismiss = onDismiss) {
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(meals, key = { it.id }) { m ->
                PickRow(title = m.name, subtitle = m.desc, selected = m.id == current, onClick = { onSelect(m.id) })
            }
        }
    }
}

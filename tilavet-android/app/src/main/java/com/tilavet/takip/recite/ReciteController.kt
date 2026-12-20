package com.tilavet.takip.recite

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.tilavet.takip.util.SessionLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Kur'an dinleme modunun uygulama tarafi: PlaybackService'e MediaController ile baglanir, calma listesini kurar (secilen
 * ayetten sure sonuna, sure bitince sonraki sure eklenir), oynatici durumunu [ui] olarak yayinlar (MainViewModel → ekran
 * ve G2 gozluk). Ana thread'den kullanilir (MediaController ve [scope] Main).
 */
class ReciteController(private val app: Application, private val scope: CoroutineScope) {

    companion object {
        private const val TAG = "Recite"
        private const val TICK_MS = 250L
        /** Bu kadar calindiktan sonra "onceki" ayetin basina doner (bir onceki ayete degil) — muzik calarlardaki gibi. */
        private const val RESTART_THRESHOLD_MS = 3000L
        /** Sayfa beklemesi bu kadardan az degisirse oge yeniden kurulmaz (sure dosya acilinca netlesir). */
        private const val HOLD_TOLERANCE_MS = 150L
        /**
         * Calan ayetin bitmesine bu kadardan az kaldiysa SONRAKI oge degistirilmez: oynatici siradaki ayeti onceden okuyup
         * cozmeye baslamis olabilir (ses cikis tamponu ~0.75 sn + kod cozucu); o oge listeden cikarsa oynatici sifirlanir →
         * ayet gecisinde kisa kopma. Bekleme / sayfa beklemesi degisikligi bir sonraki ayetten gecerli olur.
         */
        private const val EDIT_GUARD_MS = 1500L

        /** Indirilen kiraat dosyalari: uygulamaya ozel harici depo (izin gerekmez, kaldirinca silinir); yoksa ic depo. */
        fun storageRoot(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "recitations")
    }

    private val _ui = MutableStateFlow(ReciteUi())
    val ui: StateFlow<ReciteUi> = _ui.asStateFlow()

    val downloader = RecitationDownloader(storageRoot(app))

    /** Secili kari (Ayarlar'dan / dinleme sayfasindan); degisince calan ayet yeni kariyla bastan. */
    var reciter: Reciter = Reciters.byId(null)
        private set

    /** Sure basinda besmele okunur (Fatiha / Tevbe haric). */
    var basmala: Boolean = true

    /** Sure bitince sonraki sureye gec. */
    var continueNext: Boolean = true

    /** Ayet arasi bekleme (ms, Ayarlar → AYET ARASI BEKLEME; bkz. ReciteGap): yeni eklenen her ogenin sonuna sessizlik. */
    var gapMs: Long = 0L
        private set

    /** Bildirim / kilit ekrani basligi ("Bakara 2:255", "Yâsîn · Besmele"). */
    var titleOf: (ReciteItem) -> String = { if (it.isBasmala) "${it.surah} · Besmele" else "${it.surah}:${it.ayah}" }

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var ticker: Job? = null
    private var pending: ((MediaController) -> Unit)? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            sync()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            dropPastHolds()
            appendNextSurahIfNeeded()
        }

        override fun onPlayerError(error: PlaybackException) {
            val msg = errorText(error)
            SessionLog.w(TAG, "[dinle] calma hatasi: ${error.errorCodeName} ${error.message} (${_ui.value.item.mediaId})")
            _ui.update { it.copy(error = msg, playing = false, buffering = false) }
        }
    }

    fun setOpen(open: Boolean) {
        _ui.update { it.copy(open = open) }
        if (open) connect()
    }

    /** Oynatici servisine baglan (bir kez; baglanti bitince bekleyen komut calisir). */
    fun connect() {
        if (future != null) return
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val f = MediaController.Builder(app, token).buildAsync()
        future = f
        f.addListener({
            val c = try {
                f.get()
            } catch (e: Exception) {
                SessionLog.e(TAG, "[dinle] oynaticiya baglanilamadi", e)
                null
            }
            if (c == null) {
                future = null
                _ui.update { it.copy(connected = false, error = "Oynatıcı açılamadı") }
                return@addListener
            }
            controller = c
            c.addListener(listener)
            _ui.update { it.copy(connected = true) }
            // calan servise yeniden baglanildi: listedeki bekleme ayardakiyle ayni mi
            reconcileGap()
            sync()
            val p = pending
            pending = null
            p?.invoke(c)
        }, ContextCompat.getMainExecutor(app))
    }

    fun release() {
        ticker?.cancel()
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
        pending = null
        _ui.update { it.copy(connected = false) }
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) {
            block(c)
        } else {
            pending = block
            connect()
        }
    }

    /**
     * Kari degisti. [restart]: caliyor / duraklatildiysa ayni ayet yeni kariyla bastan (kullanici secti); false: sadece
     * sonraki calma listesi icin (ayarlar yuklenince — calan servise yeniden baglanan uygulama calmayi bozmasin).
     */
    fun setReciter(r: Reciter, restart: Boolean = true) {
        if (r.id == reciter.id) return
        reciter = r
        val st = _ui.value
        if (restart && st.active) playFrom(st.item, play = st.playing)
    }

    /**
     * Ayet arasi bekleme degisti: calma listesi varsa calan ayetten SONRAKI ogeler yeni beklemeyle yeniden eklenir (calan
     * ayet kesilmez — kendi beklemesiyle biter); yoksa sadece sonraki calma listesi icin.
     */
    fun setGap(ms: Long) {
        gapMs = ms.coerceAtLeast(0L)
        reconcileGap()
    }

    /** Ogenin istegindeki ayet arasi bekleme (bekleme 0 iken istekte extras yok → 0). */
    private fun itemGap(m: MediaItem): Long = m.requestMetadata.extras?.getLong(ReciteGap.EXTRA_GAP_MS, 0L) ?: 0L

    /**
     * Calma listesindeki ogeler [gapMs] ile ayni mi (oynaticidaki gercek liste — ayar uygulama kapaliyken degistiyse de):
     * farkli olanlar varsa calan ayetten sonrakiler yeniden eklenir; hepsi ayniysa liste hic ellenmez (onceden yuklenmis
     * siradaki ayet bozulmasin). Calan ayetin bitmesine az kaldiysa siradaki oge yerinde kalir (bkz. EDIT_GUARD_MS).
     */
    private fun reconcileGap() {
        val c = controller ?: return
        val count = c.mediaItemCount
        if (count == 0) return
        var from = c.currentMediaItemIndex + 1
        // calan ayetin sayfa beklemesi yerinde kalir
        if (from < count && ReciteItem.isHoldId(c.getMediaItemAt(from).mediaId)) from++
        if (nearEnd(c) && from < count) from++
        if (from >= count) return
        val differs = (from until count).any {
            val m = c.getMediaItemAt(it)
            !ReciteItem.isHoldId(m.mediaId) && itemGap(m) != gapMs
        }
        if (!differs) return
        val rest = (from until count).mapNotNull { ReciteItem.fromMediaId(c.getMediaItemAt(it).mediaId) }
        c.removeMediaItems(from, count)
        c.addMediaItems(rest.map { mediaItem(it) })
        SessionLog.d(TAG, "[dinle] ayet arasi bekleme ${gapMs} ms (${rest.size} oge yeniden eklendi)")
    }

    /** Calan ogenin bitmesine [EDIT_GUARD_MS]'den az kaldi (siradaki oge oynaticida okunuyor olabilir). */
    private fun nearEnd(c: MediaController): Boolean {
        if (!c.playWhenReady) return false
        val dur = c.duration
        if (dur == C.TIME_UNSET || dur <= 0) return false
        return dur - c.currentPosition < EDIT_GUARD_MS
    }

    /** Ayet sec: calma listesi varsa (caliyor / duraklatildi) o ayete gecilir, yoksa sadece secilir (oynat ile baslar). */
    fun select(item: ReciteItem) {
        if (!RecitePlan.isValid(item)) return
        val st = _ui.value
        if (st.active) {
            playFrom(item, play = st.playing)
        } else {
            _ui.update { it.copy(item = item, positionMs = 0, durationMs = 0, error = null, fromLocal = false) }
        }
    }

    fun play() {
        withController { c ->
            if (c.mediaItemCount == 0) {
                playFrom(_ui.value.item, play = true)
                return@withController
            }
            when (c.playbackState) {
                // hata (internet yok): ayni ayet yeniden
                Player.STATE_IDLE -> c.prepare()
                // Kur'an sonu: secili ayetten yeniden
                Player.STATE_ENDED -> {
                    playFrom(_ui.value.item, play = true)
                    return@withController
                }
                else -> {}
            }
            _ui.update { it.copy(error = null) }
            c.play()
        }
    }

    fun pause() {
        controller?.pause()
    }

    fun togglePlay() {
        if (_ui.value.playing) pause() else play()
    }

    /** Dur: calma listesi temizlenir, secili ayet kalir (oynat ile oradan baslar). */
    fun stop() {
        controller?.let {
            it.stop()
            it.clearMediaItems()
        }
        ticker?.cancel()
        _ui.update {
            it.copy(active = false, playing = false, buffering = false, positionMs = 0, durationMs = 0, holding = false, holdPosMs = 0)
        }
    }

    fun next() {
        val n = RecitePlan.next(_ui.value.item, basmala) ?: return
        jump(n)
    }

    fun previous() {
        val st = _ui.value
        // sayfa beklemesinde: biten ayetin basina
        if (st.active && st.holding) {
            seekInAyah(0L)
            return
        }
        if (st.active && st.positionMs > RESTART_THRESHOLD_MS) {
            controller?.seekTo(0L)
            return
        }
        val p = RecitePlan.previous(st.item, basmala) ?: return
        jump(p)
    }

    fun seekTo(ms: Long) {
        if (_ui.value.holding) {
            seekInAyah(ms)
            return
        }
        controller?.seekTo(ms.coerceAtLeast(0L))
    }

    /** Sayfa beklemesindeyken sarma: biten ayetin ogesinde [ms]'e (bekleme ogesinden onceki oge). */
    private fun seekInAyah(ms: Long) {
        val c = controller ?: return
        val cur = c.currentMediaItemIndex
        val id = _ui.value.item.mediaId
        val idx = (cur downTo 0).firstOrNull { c.getMediaItemAt(it).mediaId == id } ?: return
        c.seekTo(idx, ms.coerceAtLeast(0L))
    }

    /**
     * G2 sayfalari bitmeden sonraki ayete gecilmesin (Ayarlar → G2 SAYFALAMA: SAYFA SÜRESİ; GlassesPaging.holdMs): calan
     * ayet [item] ise arkasina [holdMs] sessizlik ogesi (ReciteItem.holdMediaId) eklenir / guncellenir; 0 → varsa kaldirilir.
     * MainViewModel sayfa saati her turda cagirir; degisiklik yoksa komut gitmez. Sessizlik caldigi icin oynatici
     * duraklamaz (bildirim, arka plan, ses odagi aynen).
     */
    fun ensureHold(item: ReciteItem, holdMs: Long) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        val cur = c.currentMediaItemIndex
        if (cur !in 0 until c.mediaItemCount || c.getMediaItemAt(cur).mediaId != item.mediaId) return
        // ayetin sonuna az kaldi: siradaki oge (bekleme ya da sonraki ayet) okunuyor olabilir — dokunma (gecis kopmasin)
        if (nearEnd(c)) return
        val nextIdx = cur + 1
        val next = if (nextIdx < c.mediaItemCount) c.getMediaItemAt(nextIdx) else null
        val has = next != null && next.mediaId == item.holdMediaId
        if (holdMs <= 0L) {
            if (has) c.removeMediaItem(nextIdx)
            return
        }
        if (has) {
            val old = next!!.requestMetadata.extras?.getLong(ReciteGap.EXTRA_HOLD_MS, 0L) ?: 0L
            if (kotlin.math.abs(old - holdMs) < HOLD_TOLERANCE_MS) return
            c.removeMediaItem(nextIdx)
        }
        c.addMediaItem(nextIdx, holdItem(item, holdMs))
        SessionLog.d(TAG, "[dinle] ${titleOf(item)}: sayfa beklemesi $holdMs ms (G2 sayfalari bitsin)")
    }

    /** Sayfa beklemesi ogelerini kaldir (ayar kapandi / gozluk yok) — calan bekleme kendi suresini bitirir. */
    fun clearHolds() {
        val c = controller ?: return
        val cur = c.currentMediaItemIndex
        for (i in c.mediaItemCount - 1 downTo 0) {
            if (i != cur && ReciteItem.isHoldId(c.getMediaItemAt(i).mediaId)) c.removeMediaItem(i)
        }
    }

    /** Gecilmis sayfa beklemeleri listede birikmesin. */
    private fun dropPastHolds() {
        val c = controller ?: return
        for (i in c.currentMediaItemIndex - 1 downTo 0) {
            if (ReciteItem.isHoldId(c.getMediaItemAt(i).mediaId)) c.removeMediaItem(i)
        }
    }

    private fun jump(item: ReciteItem) {
        val st = _ui.value
        if (!st.active) {
            select(item)
            return
        }
        // ayni calma listesindeyse (ayni sure, listede) dogrudan gec; degilse liste yeniden kurulur
        val c = controller
        if (c != null) {
            for (i in 0 until c.mediaItemCount) {
                if (c.getMediaItemAt(i).mediaId == item.mediaId) {
                    c.seekTo(i, 0L)
                    return
                }
            }
        }
        playFrom(item, play = st.playing)
    }

    /** Calma listesini [item]'dan (sure sonuna kadar) kur. Ayet 1 secildiyse once besmele. */
    fun playFrom(item: ReciteItem, play: Boolean = true) {
        if (!RecitePlan.isValid(item)) return
        withController { c ->
            val items = RecitePlan.surahItems(item.surah, item.ayah, basmala)
            if (items.isEmpty()) return@withController
            c.setMediaItems(items.map { mediaItem(it) }, 0, 0L)
            c.prepare()
            c.playWhenReady = play
            _ui.update {
                it.copy(
                    active = true, item = items.first(), positionMs = 0, durationMs = 0, error = null, holding = false, holdPosMs = 0,
                )
            }
            SessionLog.d(
                TAG,
                "[dinle] ${reciter.id} ${titleOf(items.first())} (${items.size} oge)" +
                    (if (gapMs > 0) " bekleme ${gapMs} ms" else "") + (if (play) "" else " duraklatildi"),
            )
            sync()
        }
    }

    /** Listenin sonuna yaklasilinca (son iki oge) sonraki sure eklenir — liste hic bitmez (Nas'a kadar). */
    private fun appendNextSurahIfNeeded() {
        val c = controller ?: return
        if (!continueNext || c.mediaItemCount == 0) return
        if (c.currentMediaItemIndex < c.mediaItemCount - 2) return
        val last = ReciteItem.fromAnyMediaId(c.getMediaItemAt(c.mediaItemCount - 1).mediaId) ?: return
        if (last.ayah < RecitePlan.ayahCount(last.surah)) return
        val ns = RecitePlan.nextSurah(last.surah) ?: return
        c.addMediaItems(RecitePlan.surahItems(ns, 1, basmala).map { mediaItem(it) })
    }

    /** Sayfa beklemesi ogesi: [holdMs] sessizlik, baslik ayetin (bildirim degismez); adres kullanilmaz (GapMediaSourceFactory). */
    private fun holdItem(item: ReciteItem, holdMs: Long): MediaItem {
        val uri = Uri.parse(RecitePlan.url(reciter.id, item.fileName))
        return MediaItem.Builder()
            .setMediaId(item.holdMediaId)
            .setUri(uri)
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder()
                    .setMediaUri(uri)
                    .setExtras(Bundle().apply { putLong(ReciteGap.EXTRA_HOLD_MS, holdMs) })
                    .build()
            )
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(titleOf(item))
                    .setArtist(reciter.name)
                    .setAlbumTitle("Kur'an-ı Kerim")
                    .build()
            )
            .build()
    }

    private fun mediaItem(item: ReciteItem): MediaItem {
        val local = downloader.localFile(reciter.id, item.fileName)
        val uri = if (local != null) Uri.fromFile(local) else Uri.parse(RecitePlan.url(reciter.id, item.fileName))
        return MediaItem.Builder()
            .setMediaId(item.mediaId)
            .setUri(uri)
            // adres + ayet arasi bekleme servise istekle gider (bkz. PlaybackService.onAddMediaItems, GapMediaSourceFactory);
            // bekleme kapaliyken extras yok — oge APK #163'teki (beklemesiz) ile birebir ayni
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder()
                    .setMediaUri(uri)
                    .apply { if (gapMs > 0) setExtras(Bundle().apply { putLong(ReciteGap.EXTRA_GAP_MS, gapMs) }) }
                    .build()
            )
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(titleOf(item))
                    .setArtist(reciter.name)
                    .setAlbumTitle("Kur'an-ı Kerim")
                    .build()
            )
            .build()
    }

    /** Oynatici durumu → [ui]. */
    private fun sync() {
        val c = controller ?: return
        val active = c.mediaItemCount > 0
        val current = c.currentMediaItem
        val holding = active && ReciteItem.isHoldId(current?.mediaId)
        val cur = ReciteItem.fromAnyMediaId(current?.mediaId)
        val playing = c.isPlaying
        val buffering = c.playbackState == Player.STATE_BUFFERING && c.playWhenReady
        val dur = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val local = current?.requestMetadata?.mediaUri?.scheme == "file"
        // calan ogenin kendi beklemesi (ayar degisince calan oge eski beklemeyle biter; istekte extras yoksa 0)
        val gap = current?.let { itemGap(it) } ?: gapMs
        val pos = c.currentPosition.coerceAtLeast(0L)
        _ui.update { st ->
            if (holding) {
                // sayfa beklemesi: biten ayet ekranda, cubuk sonda (ayetin suresi / beklemesi oldugu gibi)
                val d = st.durationMs.takeIf { st.holding || st.item == cur } ?: 0L
                st.copy(
                    active = true,
                    playing = playing,
                    buffering = buffering,
                    item = cur ?: st.item,
                    positionMs = d,
                    durationMs = d,
                    holding = true,
                    holdPosMs = pos,
                    error = if (playing) null else st.error,
                )
            } else {
                st.copy(
                    active = active,
                    playing = playing,
                    buffering = buffering,
                    item = if (active && cur != null) cur else st.item,
                    positionMs = if (active) pos else st.positionMs,
                    durationMs = if (active) dur else st.durationMs,
                    fromLocal = active && local,
                    gapMs = if (active) gap else gapMs,
                    holding = false,
                    holdPosMs = 0,
                    error = if (playing) null else st.error,
                )
            }
        }
        if (playing) startTicker() else ticker?.cancel()
    }

    /** Calarken konum (saniye akar, ekran / gozluk ilerlemesi). */
    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val c = controller ?: break
                val pos = c.currentPosition.coerceAtLeast(0L)
                val dur = c.duration.takeIf { it != C.TIME_UNSET && it > 0 }
                _ui.update {
                    if (it.holding) it.copy(holdPosMs = pos) else it.copy(positionMs = pos, durationMs = dur ?: it.durationMs)
                }
                delay(TICK_MS)
            }
        }
    }

    private fun errorText(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "İnternet yok — bu ayet telefonda değil (indirilebilir)"
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "Ses bulunamadı (bu kıraatte bu ayet yok)"
        else -> "Çalınamadı: ${e.errorCodeName}"
    }
}

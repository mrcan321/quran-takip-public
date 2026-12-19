package com.tilavet.takip.recite

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.tilavet.takip.MainActivity
import com.tilavet.takip.util.SessionLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Kur'an dinleme modu: kiraati telefona indirir (istege bagli — ayet, sure ya da tum kiraat). On plan servisi: uygulama
 * arka plandayken de surer (tum kiraat ~0.3-1.5 GB, uzun surebilir); bildirimde ilerleme ve İPTAL. Ayni anda tek indirme.
 * Ilerleme [status] ile uygulamaya (ayni surec). Dosyalar RecitationDownloader'in klasorunde — calarken oradan calinir.
 */
class ReciteDownloadService : Service() {

    companion object {
        private const val TAG = "ReciteDownload"
        private const val CHANNEL_ID = "indirme"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_CANCEL = "com.tilavet.takip.recite.INDIRME_IPTAL"
        private const val EXTRA_RECITER = "reciter"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_SURAH = "surah"
        private const val EXTRA_AYAH = "ayah"
        private const val EXTRA_WHAT = "what"

        const val KIND_AYAH = "ayah"
        const val KIND_SURAH = "surah"
        const val KIND_ALL = "all"

        private val _status = MutableStateFlow(DownloadUi())
        val status: StateFlow<DownloadUi> = _status.asStateFlow()

        @Volatile
        private var cancelFlag = false

        /** [kind]: KIND_AYAH ([surah]:[ayah], besmele = 0), KIND_SURAH ([surah]), KIND_ALL. [what]: ekrandaki ad. */
        fun start(ctx: Context, reciterId: String, kind: String, surah: Int, ayah: Int, what: String) {
            if (_status.value.running) return
            try {
                ctx.startService(
                    Intent(ctx, ReciteDownloadService::class.java)
                        .putExtra(EXTRA_RECITER, reciterId)
                        .putExtra(EXTRA_KIND, kind)
                        .putExtra(EXTRA_SURAH, surah)
                        .putExtra(EXTRA_AYAH, ayah)
                        .putExtra(EXTRA_WHAT, what)
                )
            } catch (e: Throwable) {
                SessionLog.w(TAG, "[indir] servis baslatilamadi: ${e.javaClass.simpleName} ${e.message}")
                _status.value = DownloadUi(reciterId = reciterId, what = what, message = "İndirme başlatılamadı")
            }
        }

        fun cancel() {
            cancelFlag = true
        }

        /** Bitis mesajini kaldir (ekranda bir kez gosterildi). */
        fun clearMessage() {
            val s = _status.value
            if (!s.running && s.message != null) _status.value = s.copy(message = null)
        }
    }

    @Volatile
    private var worker: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelFlag = true
            return START_NOT_STICKY
        }
        if (worker?.isAlive == true) return START_NOT_STICKY
        val reciter = Reciters.byId(intent?.getStringExtra(EXTRA_RECITER))
        val kind = intent?.getStringExtra(EXTRA_KIND) ?: KIND_AYAH
        val surah = intent?.getIntExtra(EXTRA_SURAH, 1) ?: 1
        val ayah = intent?.getIntExtra(EXTRA_AYAH, 1) ?: 1
        val files = when (kind) {
            KIND_ALL -> RecitePlan.allFiles()
            KIND_SURAH -> RecitePlan.surahFiles(surah)
            else -> listOf(ReciteItem(surah, ayah).fileName)
        }
        val what = intent?.getStringExtra(EXTRA_WHAT) ?: "$surah:$ayah"
        cancelFlag = false
        _status.value = DownloadUi(running = true, reciterId = reciter.id, what = what, total = files.size)
        if (!foreground(notification(reciter.name, what, 0, files.size))) {
            // on plan olmadan da dener (uygulama acikken biter); Android arka planda durdurabilir
            SessionLog.w(TAG, "[indir] on plan servisi acilamadi")
        }
        SessionLog.d(TAG, "[indir] basladi: ${reciter.id} $what (${files.size} dosya)")
        worker = Thread {
            val dl = RecitationDownloader(ReciteController.storageRoot(this))
            var lastNotify = 0L
            val r = dl.download(reciter.id, files, cancelled = { cancelFlag }) { p ->
                _status.value = _status.value.copy(done = p.done, total = p.total, failed = p.failed, bytes = p.bytes)
                val now = SystemClock.elapsedRealtime()
                if (now - lastNotify > 1000) {
                    lastNotify = now
                    foreground(notification(reciter.name, what, p.done, p.total))
                }
            }
            val msg = when {
                r.cancelled -> "İndirme iptal edildi (${r.downloaded + r.skipped}/${r.total})"
                r.failed > 0 -> "${r.failed} dosya indirilemedi" + (r.lastError?.let { " — $it" } ?: "")
                else -> "İndirildi: $what"
            }
            SessionLog.d(TAG, "[indir] bitti: ${reciter.id} $what indi=${r.downloaded} vardi=${r.skipped} hata=${r.failed} " +
                "${r.bytes / 1024} KB iptal=${r.cancelled}${r.lastError?.let { " son hata: $it" } ?: ""}")
            _status.value = DownloadUi(
                running = false, reciterId = reciter.id, what = what, done = r.downloaded + r.skipped, total = r.total,
                failed = r.failed, bytes = r.bytes, message = msg,
            )
            try {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } catch (e: Throwable) {
                SessionLog.w(TAG, "[indir] stopForeground: ${e.message}")
            }
            stopSelf()
        }.apply {
            isDaemon = true
            start()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        cancelFlag = true
        super.onDestroy()
    }

    /** On plan bildirimi (ilk cagri servisi on plana alir, sonrakiler bildirimi gunceller). */
    private fun foreground(n: android.app.Notification): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, type)
        true
    } catch (e: Throwable) {
        SessionLog.w(TAG, "[indir] startForeground: ${e.javaClass.simpleName} ${e.message}")
        false
    }

    private fun notification(reciterName: String, what: String, done: Int, total: Int): android.app.Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Kıraat indirme", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Kur'an dinleme modu: kıraat telefona indirilirken"
                    setShowBadge(false)
                }
            )
        }
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancel = PendingIntent.getService(
            this, 1,
            Intent(this, ReciteDownloadService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Kıraat indiriliyor · $reciterName")
            .setContentText("$what · $done / $total")
            .setProgress(total.coerceAtLeast(1), done, false)
            .setContentIntent(open)
            .addAction(0, "İptal", cancel)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
    }
}

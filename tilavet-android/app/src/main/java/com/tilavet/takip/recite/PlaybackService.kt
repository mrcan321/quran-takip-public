package com.tilavet.takip.recite

import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.tilavet.takip.MainActivity
import com.tilavet.takip.R
import com.tilavet.takip.util.SessionLog

/**
 * Kur'an dinleme modu: ayet seslerini calan servis (Media3). Uygulama arka planda / ekran kapaliyken de calar
 * (kullanici: "arka planda calabilsin" — yolda yururken dinleyip gozlukten takip); bildirimde, kilit ekraninda ve
 * kulaklik dugmelerinde oynat / duraklat / onceki / sonraki ayet. Calma listesini uygulamadaki ReciteController kurar
 * (MediaController); her oge bir ayet (ya da sure basindaki besmele), mediaId "sure:ayet" (ReciteItem).
 *
 * Oge adresi (internet ya da indirilmis dosya) ReciteController'dan RequestMetadata.mediaUri ile gelir: Media3
 * denetleyiciden gelen ogelerde localConfiguration'i (adresi) tasimaz → onAddMediaItems adresi geri koyar.
 * Uygulama son gorevler listesinden kaydirilinca: caliyorsa calmaya devam eder (yolda yururken dinleme — bildirimden
 * durdurulur), duraklatilmissa servis kapanir. Uygulama yeniden acilinca [running] ile calan servise baglanilir.
 */
class PlaybackService : MediaSessionService() {

    companion object {
        private const val TAG = "RecitePlayer"

        /** Servis ayakta (ayni surec): uygulama yeniden acilinca ViewModel calan oynaticiya baglanir. */
        @Volatile
        var running = false
            private set
    }

    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                // ses odagi: arama gelince / baska uygulama calinca duraklar
                true,
            )
            // kulaklik cikinca duraklat
            .setHandleAudioBecomingNoisy(true)
            // ekran kapaliyken internetten calarken Wi-Fi / islemci uyumasin
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // ayet arasi bekleme: ogenin istegindeki kadar sessizlik ayetin sonuna (bkz. ReciteGap)
            .setMediaSourceFactory(GapMediaSourceFactory(DefaultMediaSourceFactory(this)))
            .build()
        player.addAnalyticsListener(Diagnostics(player))
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> {
                    val resolved = mediaItems.map { item ->
                        val uri = item.localConfiguration?.uri ?: item.requestMetadata.mediaUri
                        if (uri == null) item else item.buildUpon().setUri(uri).build()
                    }.toMutableList()
                    return Futures.immediateFuture(resolved)
                }
            })
            .build()
        // bildirim ikonu: uygulamanin dinleme ikonu (varsayilan Media3 ikonu yerine)
        setMediaNotificationProvider(DefaultMediaNotificationProvider(this).also { it.setSmallIcon(R.drawable.ic_stat_listen) })
    }

    /**
     * Ayet gecisi tanisi (kullanici APK #165: "ayetler arasinda anlik bir kopma hissi"): kopmayi doguran olaylar oturum
     * log'una (📤 ile paylasilir) — ses cikis tamponu bosaldi (underrun), ses cikisi yeniden acildi (dosyalar farkli
     * ornekleme hizi / kanal → AudioTrack yeniden kurulur), kod cozucu yeniden kuruldu, calarken internetten ses beklendi
     * (tampon), otomatik gecisteki onde yuklu ses. Normal calmada ayet basina tek satir (gecis).
     */
    private class Diagnostics(private val player: ExoPlayer) : AnalyticsListener {
        private var lastFormat: Format? = null
        private var trackInits = 0
        private var stallStartMs = 0L

        private fun at(t: AnalyticsListener.EventTime): String {
            val id = player.currentMediaItem?.mediaId ?: "?"
            return "$id @${t.eventPlaybackPositionMs} ms"
        }

        override fun onMediaItemTransition(eventTime: AnalyticsListener.EventTime, mediaItem: MediaItem?, reason: Int) {
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
            SessionLog.d(TAG, "[dinle] gecis → ${mediaItem?.mediaId} (onde yuklu ${player.totalBufferedDuration} ms)")
        }

        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
            when (state) {
                Player.STATE_BUFFERING -> if (player.playWhenReady && stallStartMs == 0L) stallStartMs = SystemClock.elapsedRealtime()
                Player.STATE_READY -> if (stallStartMs > 0L) {
                    val waited = SystemClock.elapsedRealtime() - stallStartMs
                    stallStartMs = 0L
                    SessionLog.w(TAG, "[dinle] ses yuklenirken bekledi: $waited ms (${at(eventTime)})")
                }
                else -> stallStartMs = 0L
            }
        }

        override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
            SessionLog.w(
                TAG,
                "[dinle] ses kesintisi (cikis tamponu bosaldi): tampon $bufferSizeMs ms, son besleme $elapsedSinceLastFeedMs ms once (${at(eventTime)})",
            )
        }

        override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
            trackInits++
            val msg = "ses cikisi acildi #$trackInits: ${audioTrackConfig.sampleRate} Hz, kanal maskesi ${audioTrackConfig.channelConfig}, " +
                "tampon ${audioTrackConfig.bufferSize} B (${at(eventTime)})"
            // ilki normal; calarken yeniden acilmasi = gecis kopmasi
            if (trackInits == 1) SessionLog.d(TAG, "[dinle] $msg") else SessionLog.w(TAG, "[dinle] $msg — yeniden acildi")
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            val prev = lastFormat
            lastFormat = format
            val desc = "${format.sampleRate} Hz ${format.channelCount} kanal, ${format.bitrate / 1000} kbps, " +
                "gecikme/dolgu ${format.encoderDelay}/${format.encoderPadding}"
            val reuse = decoderReuseEvaluation?.result
            val changed = prev != null && (prev.sampleRate != format.sampleRate || prev.channelCount != format.channelCount)
            val reinit = reuse == DecoderReuseEvaluation.REUSE_RESULT_NO
            if (prev == null) {
                SessionLog.d(TAG, "[dinle] ses bicimi: $desc (${at(eventTime)})")
            } else if (changed || reinit) {
                SessionLog.w(
                    TAG,
                    "[dinle] ses bicimi degisti: $desc (onceki ${prev.sampleRate} Hz ${prev.channelCount} kanal)" +
                        (if (reinit) ", kod cozucu yeniden kuruldu" else "") + " (${at(eventTime)})",
                )
            }
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            SessionLog.d(TAG, "[dinle] kod cozucu $decoderName ($initializationDurationMs ms, ${at(eventTime)})")
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        // caliyorsa arka planda devam (Media3 onerisi); duraklatilmis / bitmis ise servis kapanir
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0 || p.playbackState == Player.STATE_ENDED) {
            p?.stop()
            stopSelf()
        }
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        running = false
        super.onDestroy()
    }
}

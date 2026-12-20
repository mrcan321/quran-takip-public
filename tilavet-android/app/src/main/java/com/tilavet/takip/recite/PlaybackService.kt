package com.tilavet.takip.recite

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.tilavet.takip.MainActivity
import com.tilavet.takip.R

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

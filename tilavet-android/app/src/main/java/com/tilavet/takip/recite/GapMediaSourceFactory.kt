package com.tilavet.takip.recite

import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * Ayet arasi bekleme (bkz. ReciteGap): ogenin istegindeki bekleme (RequestMetadata extras ReciteGap.EXTRA_GAP_MS) > 0 ise
 * ayetin sesi + o kadar sessizlik tek kaynak (ConcatenatingMediaSource2: tek pencere, oge / mediaId ayni) — calma listesinde
 * ayet sayisi, onceki / sonraki, kilit ekrani basligi degismez; bekleme boyunca calan oge biten ayet. Bekleme yoksa [base]'in
 * kaynagi aynen.
 */
class GapMediaSourceFactory(private val base: MediaSource.Factory) : MediaSource.Factory {

    companion object {
        /**
         * MP3 (ProgressiveMediaSource) suresi ilk zaman cizelgesinde yok: birlestirmede yer tutucu sure ZORUNLU (yoksa
         * ConcatenatingMediaSource2.Builder.add checkState ile coker). Gercek sure dosya acilinca gelir (EveryAyah sabit bit
         * hizli MP3 + Content-Length → sure hesaplanir); yer tutucu sadece yuklenirken ekrandaki sureyi etkiler.
         */
        private const val AUDIO_PLACEHOLDER_MS = 10_000L
    }

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        base.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        base.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = base.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        // sayfa beklemesi ogesi: sadece sessizlik (adresi yuklenmez)
        val holdMs = mediaItem.requestMetadata.extras?.getLong(ReciteGap.EXTRA_HOLD_MS, 0L) ?: 0L
        if (holdMs > 0L) {
            return ConcatenatingMediaSource2.Builder()
                .setMediaItem(mediaItem)
                .add(SilenceMediaSource(holdMs * 1000L), holdMs)
                .build()
        }
        val source = base.createMediaSource(mediaItem)
        val gapMs = mediaItem.requestMetadata.extras?.getLong(ReciteGap.EXTRA_GAP_MS, 0L) ?: 0L
        if (gapMs <= 0L) return source
        return ConcatenatingMediaSource2.Builder()
            .setMediaItem(mediaItem)
            .add(source, AUDIO_PLACEHOLDER_MS)
            .add(SilenceMediaSource(gapMs * 1000L), gapMs)
            .build()
    }
}

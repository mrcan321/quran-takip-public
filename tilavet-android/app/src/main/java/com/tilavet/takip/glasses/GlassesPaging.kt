package com.tilavet.takip.glasses

/**
 * Gozlukte sureyle sayfalama (Ayarlar → G2 SAYFALAMA: SAYFA SÜRESİ, 0-10 sn, 0.1 adim; varsayilan KAPALI). Kullanici (20.12):
 * "paging oldugunda her sayfanin kac saniye ekranda bekleyecegini ayarlardan set edebilsin; hicbir ayar yapmazsa su anki gibi
 * kalsin; namaz esnasindaki paging icin de gecerli olsun".
 *
 * KAPALI: uzun ayetin sayfasi ilerlemeyle (GlassesState.progress — namazda imamin ayetteki vurgulu kelimesi, dinlemede
 * calma konumu). ACIK: ayet gozlukte gorundukten sonra her sayfa bu kadar kalir, sonra sonraki sayfa; son sayfa ayet degisene
 * kadar kalir (GlassesState.pageIndex). Sayfa sayisini eklenti olcer ve kopruye bildirir (`/state?...&sayfa=2:282:3`,
 * GlassesBridge.pagesOf): Kur'an dinlerken sayfalar bitmeden sonraki ayete gecilmez (ReciteController.ensureHold); namazda
 * imam sonraki ayete gecince yeni ayet hemen gelir (imam beklemez).
 */
object GlassesPaging {
    const val MAX_TENTHS = 100

    fun ms(tenths: Int): Long = tenths.coerceIn(0, MAX_TENTHS) * 100L

    /** Ayarlardaki deger: "KAPALI" / "4,0 sn". */
    fun label(tenths: Int): String {
        val t = tenths.coerceIn(0, MAX_TENTHS)
        return if (t == 0) "KAPALI" else "${t / 10},${t % 10} sn"
    }

    /** Gosterilecek sayfa: gecen sure / sayfa suresi; sayfa sayisi biliniyorsa ([pages] > 0) son sayfada durur. */
    fun index(elapsedMs: Long, pageMs: Long, pages: Int = 0): Int {
        if (pageMs <= 0 || elapsedMs <= 0) return 0
        val i = (elapsedMs / pageMs).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return if (pages > 0) i.coerceAtMost(pages - 1) else i
    }

    /** Butun sayfalarin gosterilmesi icin gereken sure (tek sayfa / bilinmiyor: 0 — beklemeye gerek yok). */
    fun totalMs(pageMs: Long, pages: Int): Long = if (pageMs > 0 && pages > 1) pageMs * pages else 0L

    /**
     * Kur'an dinlerken ayetin sonuna eklenecek bekleme: sayfalarin toplam suresi ayetin suresinden (ses + ayet arasi bekleme)
     * uzunsa aradaki fark, degilse 0.
     */
    fun holdMs(pageMs: Long, pages: Int, itemMs: Long): Long {
        val total = totalMs(pageMs, pages)
        return if (total > 0 && itemMs > 0 && total > itemMs) total - itemMs else 0L
    }

    /** Eklentinin bildirdigi sayfa sayisi ("2:282:3" → anahtar "2:282", 3); bozuksa null. */
    fun parseReport(v: String): Pair<String, Int>? {
        val parts = v.split(':')
        if (parts.size != 3) return null
        val s = parts[0].toIntOrNull() ?: return null
        val a = parts[1].toIntOrNull() ?: return null
        val n = parts[2].toIntOrNull() ?: return null
        if (s !in 1..114 || a < 0 || n !in 1..999) return null
        return "$s:$a" to n
    }
}

/**
 * Namazda (mikrofonla takip) gozlukteki ayetin ne zamandir gorundugu: anahtar ("sure:ayet") degisince sifirdan. Kur'an
 * dinlemede gecen sure calma konumundan gelir (duraklatinca durur), bu saat kullanilmaz.
 */
class PageClock {
    private var key = ""
    private var since = 0L

    /** [key] bos: ayet yok (bos ekran / not karti) — saat sifirlanir. */
    fun elapsed(key: String, nowMs: Long): Long {
        if (key.isEmpty()) {
            this.key = ""
            return 0L
        }
        if (key != this.key) {
            this.key = key
            since = nowMs
        }
        return nowMs - since
    }
}

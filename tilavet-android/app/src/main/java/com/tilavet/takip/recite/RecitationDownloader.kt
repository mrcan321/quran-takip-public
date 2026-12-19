package com.tilavet.takip.recite

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Dinleme modu: kiraatin ayet dosyalarini telefona indirir (istege bagli — kullanici: "begenirse ya ilgili ayeti ya
 * komple tum kiraati indirebilsin"). Dosyalar [rootDir]/<kari klasoru>/<SSSAAA>.mp3; calarken dosya varsa o calinir,
 * yoksa internetten. Var olan dosya atlanir; yarida kalan indirme ".part" dosyasinda (bir sonraki denemede bastan).
 * Paralel [parallel] baglanti (6236 kucuk dosya — tek baglantida istek gecikmesi baskin). Android'siz (java.net) —
 * JVM'de yerel HTTP sunucusuyla test edilir (tests/jvm, recite).
 */
class RecitationDownloader(
    private val rootDir: File,
    private val baseUrl: String = Reciters.BASE_URL,
    private val parallel: Int = 4,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val tries: Int = 3,
) {
    /** Indirme ilerlemesi: [done] biten (atlanan dahil), [failed] indirilemeyen, [bytes] bu indirmede inen. */
    data class Progress(val done: Int, val total: Int, val failed: Int, val bytes: Long)

    data class Result(
        val total: Int,
        val downloaded: Int,
        val skipped: Int,
        val failed: Int,
        val bytes: Long,
        val cancelled: Boolean,
        val lastError: String?,
    )

    fun dir(reciterId: String): File = File(rootDir, safeName(reciterId))

    /** Indirilmis dosya (yoksa / bossa null). */
    fun localFile(reciterId: String, fileName: String): File? =
        File(dir(reciterId), fileName).takeIf { it.isFile && it.length() > 0 }

    /** Klasordeki tamamlanmis ayet dosyalari (".part" haric). */
    fun downloadedFiles(reciterId: String): Set<String> =
        dir(reciterId).listFiles { f -> f.isFile && f.name.endsWith(".mp3") && f.length() > 0 }
            ?.mapTo(HashSet()) { it.name } ?: emptySet()

    fun sizeBytes(reciterId: String): Long =
        dir(reciterId).listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /** Karinin indirilmis dosyalarini sil; silinen bayt. */
    fun delete(reciterId: String): Long {
        val d = dir(reciterId)
        val bytes = sizeBytes(reciterId)
        d.listFiles()?.forEach { it.delete() }
        d.delete()
        return bytes
    }

    /**
     * [files]'i indir (var olanlar atlanir). [cancelled] true donerse yeni dosya baslatilmaz (inenler tamamlanir / .part
     * silinir). [progress] her dosya bitince (birden cok is parcacigindan, sirali olmayabilir) cagrilir.
     */
    fun download(
        reciterId: String,
        files: List<String>,
        cancelled: () -> Boolean = { false },
        progress: (Progress) -> Unit = {},
    ): Result {
        val d = dir(reciterId)
        if (!d.isDirectory && !d.mkdirs()) {
            return Result(files.size, 0, 0, files.size, 0, false, "klasör açılamadı: ${d.absolutePath}")
        }
        val todo = files.distinct()
        val total = todo.size
        val done = AtomicInteger(0)
        val downloaded = AtomicInteger(0)
        val skipped = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val bytes = AtomicLong(0)
        val lastError = AtomicReference<String?>(null)
        val report = Any()
        fun step() {
            synchronized(report) { progress(Progress(done.get(), total, failed.get(), bytes.get())) }
        }
        val pool: ExecutorService = Executors.newFixedThreadPool(parallel.coerceIn(1, 8))
        try {
            for (name in todo) {
                pool.execute {
                    if (cancelled()) return@execute
                    val dst = File(d, name)
                    if (dst.isFile && dst.length() > 0) {
                        skipped.incrementAndGet()
                    } else {
                        try {
                            bytes.addAndGet(fetch(RecitePlan.url(reciterId, name, baseUrl), dst, cancelled))
                            downloaded.incrementAndGet()
                        } catch (e: CancelledException) {
                            return@execute
                        } catch (e: Exception) {
                            failed.incrementAndGet()
                            lastError.set("$name: ${e.message ?: e.javaClass.simpleName}")
                        }
                    }
                    done.incrementAndGet()
                    step()
                }
            }
            pool.shutdown()
            while (!pool.awaitTermination(200, TimeUnit.MILLISECONDS)) { /* iptal: yeni dosya baslamaz, kalanlar biter */ }
        } finally {
            pool.shutdownNow()
            // iptal ya da hata: yarim .part dosyalari kalmasin
            d.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
        }
        return Result(total, downloaded.get(), skipped.get(), failed.get(), bytes.get(), cancelled(), lastError.get())
    }

    private class CancelledException : IOException("iptal")

    /** Tek dosya: .part'a yaz, bitince yeniden adlandir. [tries] deneme; 404 gibi kalici hatada tekrar denemez. */
    private fun fetch(url: String, dst: File, cancelled: () -> Boolean): Long {
        var last: Exception? = null
        for (attempt in 1..tries) {
            if (cancelled()) throw CancelledException()
            val part = File(dst.parentFile, dst.name + ".part")
            var conn: HttpURLConnection? = null
            try {
                conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", USER_AGENT)
                val code = conn.responseCode
                if (code != HttpURLConnection.HTTP_OK) {
                    val err = IOException("HTTP $code")
                    if (code in 400..499) throw PermanentException(err.message ?: "HTTP $code")
                    throw err
                }
                var n = 0L
                conn.inputStream.use { inp ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            if (cancelled()) throw CancelledException()
                            val k = inp.read(buf)
                            if (k < 0) break
                            out.write(buf, 0, k)
                            n += k
                        }
                    }
                }
                if (n == 0L) throw IOException("boş dosya")
                if (!part.renameTo(dst)) {
                    part.copyTo(dst, overwrite = true)
                    part.delete()
                }
                return n
            } catch (e: CancelledException) {
                part.delete()
                throw e
            } catch (e: PermanentException) {
                part.delete()
                throw e
            } catch (e: Exception) {
                part.delete()
                last = e
                if (attempt < tries) Thread.sleep(500L * attempt)
            } finally {
                conn?.disconnect()
            }
        }
        throw last ?: IOException("indirilemedi")
    }

    private class PermanentException(msg: String) : IOException(msg)

    companion object {
        const val USER_AGENT = "TilavetTakip/1.0 (Android; kuran dinleme)"

        /** Klasor adi olarak guvenli (kari id'si EveryAyah klasoru; "/" ve ".." olmasin). */
        fun safeName(id: String): String = id.replace(Regex("[^A-Za-z0-9._-]"), "_").replace("..", "_")
    }
}

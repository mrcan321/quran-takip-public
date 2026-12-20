import com.sun.net.httpserver.HttpServer
import com.tilavet.takip.aligner.QuranIndex
import com.tilavet.takip.glasses.GlassesState
import com.tilavet.takip.recite.ReciteDisplay
import com.tilavet.takip.recite.ReciteGap
import com.tilavet.takip.recite.ReciteGlasses
import com.tilavet.takip.recite.ReciteItem
import com.tilavet.takip.recite.RecitePlan
import com.tilavet.takip.recite.ReciteUi
import com.tilavet.takip.recite.RecitationDownloader
import com.tilavet.takip.recite.Reciters
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kur'an dinleme modu (recite/) — Android'siz kisim: kari listesi, calma plani (sure sinirlari, besmele, dosya adlari),
 * gozluk durumu ve indirici (yerel HTTP sunucusuyla: atlama, 404, yeniden deneme, iptal, silme).
 *   recite [assets]   [assets]/asr/quran.bin varsa ayet sayilari ondan da dogrulanir. Cikti "recite: N/M".
 */
fun reciteTests(assets: File?): Int {
    var total = 0
    val fails = ArrayList<String>()
    fun ok(name: String, cond: Boolean, detail: () -> String = { "" }) {
        total++
        if (!cond) fails.add("$name ${detail()}".trim())
    }

    // 1. Kari listesi
    val ids = Reciters.ALL.map { it.id }
    ok("kari id benzersiz", ids.size == ids.toSet().size)
    ok("varsayilan kari listede", Reciters.ALL.any { it.id == Reciters.DEFAULT_ID })
    ok("bilinmeyen id → varsayilan", Reciters.byId("yok_boyle").id == Reciters.DEFAULT_ID)
    ok("null id → varsayilan", Reciters.byId(null).id == Reciters.DEFAULT_ID)
    ok("klasor adi guvenli", Reciters.ALL.all { RecitationDownloader.safeName(it.id) == it.id }) {
        Reciters.ALL.filter { RecitationDownloader.safeName(it.id) != it.id }.joinToString { it.id }
    }
    val afasi = Reciters.byId("Alafasy_128kbps")
    ok("Afasi boyut tahmini ~1 GB", afasi.approxFullMb in 800..1300) { "${afasi.approxFullMb}" }

    // 2. Calma plani
    val sum = (1..RecitePlan.SURAH_COUNT).sumOf { RecitePlan.ayahCount(it) }
    ok("ayet toplami 6236", sum == RecitePlan.TOTAL_AYAHS) { "$sum" }
    ok("Bakara 286", RecitePlan.ayahCount(2) == 286)
    ok("Nas 6", RecitePlan.ayahCount(114) == 6)
    ok("sure disi 0", RecitePlan.ayahCount(0) == 0 && RecitePlan.ayahCount(115) == 0)
    ok("besmele: Fatiha / Tevbe yok", !RecitePlan.hasBasmala(1) && !RecitePlan.hasBasmala(9) && RecitePlan.hasBasmala(2))

    val bakara = RecitePlan.surahItems(2)
    ok("Bakara: besmele + 286", bakara.size == 287 && bakara.first() == ReciteItem(2, 0) && bakara[1] == ReciteItem(2, 1) &&
        bakara.last() == ReciteItem(2, 286)) { "${bakara.size} ${bakara.firstOrNull()}" }
    val fatiha = RecitePlan.surahItems(1)
    ok("Fatiha: besmelesiz 7", fatiha.size == 7 && fatiha.first() == ReciteItem(1, 1))
    val tevbe = RecitePlan.surahItems(9)
    ok("Tevbe: besmelesiz", tevbe.first() == ReciteItem(9, 1) && tevbe.size == 129)
    val kursi = RecitePlan.surahItems(2, 255)
    ok("Bakara 255'ten", kursi.size == 32 && kursi.first() == ReciteItem(2, 255))
    ok("besmelesiz istek", RecitePlan.surahItems(2, 1, basmala = false).first() == ReciteItem(2, 1))
    ok("besmeleden (0)", RecitePlan.surahItems(36, 0).first() == ReciteItem(36, 0))

    ok("next 1:7 → 2:0", RecitePlan.next(ReciteItem(1, 7)) == ReciteItem(2, 0))
    ok("next 2:0 → 2:1", RecitePlan.next(ReciteItem(2, 0)) == ReciteItem(2, 1))
    ok("next 8:75 → 9:1", RecitePlan.next(ReciteItem(8, 75)) == ReciteItem(9, 1))
    ok("next besmelesiz 1:7 → 2:1", RecitePlan.next(ReciteItem(1, 7), basmala = false) == ReciteItem(2, 1))
    ok("next 114:6 → yok", RecitePlan.next(ReciteItem(114, 6)) == null)
    ok("previous 2:1 → 2:0", RecitePlan.previous(ReciteItem(2, 1)) == ReciteItem(2, 0))
    ok("previous 2:0 → 1:7", RecitePlan.previous(ReciteItem(2, 0)) == ReciteItem(1, 7))
    ok("previous 9:1 → 8:75", RecitePlan.previous(ReciteItem(9, 1)) == ReciteItem(8, 75))
    ok("previous 1:1 → yok", RecitePlan.previous(ReciteItem(1, 1)) == null)
    // ileri / geri tum Kur'an boyunca tutarli: 6236 ayet + 112 besmele
    var walk: ReciteItem? = ReciteItem(1, 1)
    var steps = 0
    while (walk != null && steps < 7000) {
        val n = RecitePlan.next(walk)
        if (n != null && RecitePlan.previous(n) != walk) {
            ok("next/previous ters $walk", false) { "$n → ${RecitePlan.previous(n)}" }
            break
        }
        walk = n
        steps++
    }
    ok("tum Kur'an yuruyusu (6236 ayet + 112 besmele)", steps == 6236 + 112) { "$steps" }

    ok("dosya adi", ReciteItem(2, 255).fileName == "002255.mp3" && ReciteItem(114, 6).fileName == "114006.mp3")
    ok("besmele dosyasi", ReciteItem(36, 0).fileName == "001001.mp3")
    ok("mediaId gidis-donus", listOf(ReciteItem(2, 255), ReciteItem(36, 0), ReciteItem(1, 1)).all {
        ReciteItem.fromMediaId(it.mediaId) == it
    })
    ok("mediaId gecersiz", listOf(null, "", "x", "2", "2:x", "115:1", "2:287", "9:0", "1:0", "0:1", "2:-1").all {
        ReciteItem.fromMediaId(it) == null
    })
    val all = RecitePlan.allFiles()
    ok("tum dosyalar 6236", all.size == 6236 && all.toSet().size == 6236 && all.first() == "001001.mp3" && all.last() == "114006.mp3")
    val sf = RecitePlan.surahFiles(2)
    ok("Bakara dosyalari 287 (besmele dahil)", sf.size == 287 && sf.first() == "001001.mp3")
    ok("Fatiha dosyalari 7", RecitePlan.surahFiles(1).size == 7)
    ok("adres", RecitePlan.url("Alafasy_128kbps", "002255.mp3") == "https://everyayah.com/data/Alafasy_128kbps/002255.mp3")

    // ayet sayilari quran.bin ile (uygulamanin Kuran verisi)
    val qbin = assets?.let { File(it, "asr/quran.bin") }
    if (qbin != null && qbin.isFile) {
        val idx = QuranIndex.load(qbin.absolutePath)
        val maxAyah = IntArray(RecitePlan.SURAH_COUNT + 1)
        for (i in 0 until idx.wordCount) {
            val w = idx.getWord(i)
            if (w.ayah > maxAyah[w.surah]) maxAyah[w.surah] = w.ayah
        }
        idx.close()
        val bad = (1..RecitePlan.SURAH_COUNT).filter { maxAyah[it] != RecitePlan.ayahCount(it) }
        ok("ayet sayilari = quran.bin", bad.isEmpty()) { bad.joinToString { "$it: ${maxAyah[it]} / ${RecitePlan.ayahCount(it)}" } }
    }

    // 3. Gozluk durumu
    val base = GlassesState(textPx = 52, bigFont = "lexend")
    fun st(display: String) = ReciteGlasses.state(base, ReciteItem(2, 255), "Bakara", 286, "Allah, O'ndan başka ilah yok…",
        "ٱللَّهُ لَآ إِلَٰهَ إِلَّا هُوَ ٢٥٥", display, playing = true, progress = 0.35)
    val sa = st(ReciteDisplay.ARABIC)
    ok("gorunum Arapca", sa.showArabic && sa.arabicOnly && sa.meal.isEmpty() && sa.arabic.isNotEmpty())
    val sm = st(ReciteDisplay.MEAL)
    ok("gorunum meal", !sm.showArabic && !sm.arabicOnly && sm.meal.isNotEmpty() && sm.arabic.isEmpty())
    val sb = st(ReciteDisplay.BOTH)
    ok("gorunum ikisi", sb.showArabic && !sb.arabicOnly && sb.meal.isNotEmpty() && sb.arabic.isNotEmpty())
    ok("gozluk ayarlari korunur", sb.textPx == 52 && sb.bigFont == "lexend" && sb.listening && sb.surah == 2 && sb.ayah == 255)
    val j = JSONObject(sa.toJson(3))
    ok("JSON arabicOnly", j.getBoolean("arabicOnly") && j.getBoolean("showArabic") && j.getInt("ayah") == 255)
    ok("JSON varsayilan arabicOnly false", !JSONObject(GlassesState().toJson(1)).getBoolean("arabicOnly"))
    ok("ilerleme 1/20 adim", ReciteGlasses.progress(3300, 10_000) == 0.35 && ReciteGlasses.progress(0, 0) == 0.0 &&
        ReciteGlasses.progress(20_000, 10_000) == 1.0)

    // ayet arasi bekleme (ReciteGap): oge = ses + bekleme
    ok("bekleme ms", ReciteGap.ms(0) == 0L && ReciteGap.ms(10) == 1000L && ReciteGap.ms(15) == 1500L &&
        ReciteGap.ms(-3) == 0L && ReciteGap.ms(250) == 10_000L)
    ok("bekleme etiketi", ReciteGap.label(0) == "KAPALI" && ReciteGap.label(10) == "1,0 sn" && ReciteGap.label(5) == "0,5 sn" &&
        ReciteGap.label(100) == "10,0 sn" && ReciteGap.label(500) == "10,0 sn") { ReciteGap.label(10) }
    ok("ses suresi", ReciteGap.audioMs(11_000, 1000) == 10_000L && ReciteGap.audioMs(11_000, 0) == 11_000L &&
        ReciteGap.audioMs(0, 1000) == 0L && ReciteGap.audioMs(800, 1000) == 800L)
    ok("beklemede", ReciteGap.inGap(10_000, 11_000, 1000) && ReciteGap.inGap(10_900, 11_000, 1000) &&
        !ReciteGap.inGap(9_999, 11_000, 1000) && !ReciteGap.inGap(10_500, 11_000, 0) && !ReciteGap.inGap(0, 0, 1000))
    ok("ReciteUi bekleme", ReciteUi(active = true, positionMs = 10_200, durationMs = 11_000, gapMs = 1000).let {
        it.inGap && it.audioMs == 10_000L } && !ReciteUi(active = false, positionMs = 10_200, durationMs = 11_000, gapMs = 1000).inGap)
    // sayfa beklemesi ogesi (G2 sayfalari bitmeden sonraki ayete gecilmesin)
    ok("bekleme ogesi kimligi", ReciteItem(2, 255).holdMediaId == "2:255#sayfa" && ReciteItem.isHoldId("2:255#sayfa") &&
        !ReciteItem.isHoldId("2:255") && !ReciteItem.isHoldId(null) && ReciteItem.fromMediaId("2:255#sayfa") == null &&
        ReciteItem.fromAnyMediaId("2:255#sayfa") == ReciteItem(2, 255) && ReciteItem.fromAnyMediaId("36:0#sayfa") == ReciteItem(36, 0) &&
        ReciteItem.fromAnyMediaId("2:255") == ReciteItem(2, 255) && ReciteItem.fromAnyMediaId("x#sayfa") == null)
    ok("sayfa saati (calma)", ReciteUi(active = true, positionMs = 3000, durationMs = 7000).pageElapsedMs == 3000L &&
        ReciteUi(active = true, positionMs = 7000, durationMs = 7000, holding = true, holdPosMs = 2500).let {
            it.pageElapsedMs == 9500L && it.inGap })
    // sadece Arapca: sayfalar sesle (bekleme sonda, son sayfa kalir); meal: bekleme sayfalara paylasilir
    ok("ilerleme bekleme sesle", ReciteGlasses.progress(5_000, 11_000, 1000) == 0.5 &&
        ReciteGlasses.progress(10_600, 11_000, 1000) == 1.0) { "${ReciteGlasses.progress(5_000, 11_000, 1000)}" }
    ok("ilerleme bekleme paylasilir", ReciteGlasses.progress(5_500, 11_000, 1000, spreadGap = true) == 0.5 &&
        ReciteGlasses.progress(10_000, 11_000, 1000, spreadGap = true) == 0.9 &&
        ReciteGlasses.progress(11_000, 11_000, 1000, spreadGap = true) == 1.0) {
        "${ReciteGlasses.progress(10_000, 11_000, 1000, spreadGap = true)}" }
    ok("gorunum varsayilani", ReciteDisplay.of(null) == ReciteDisplay.BOTH && ReciteDisplay.of("xx") == ReciteDisplay.BOTH &&
        ReciteDisplay.of("ar") == ReciteDisplay.ARABIC)
    val besmele = ReciteGlasses.state(base, ReciteItem(36, 0), "Yâsîn", 83, "Rahman ve Rahim olan Allah'ın adıyla",
        "بِسۡمِ ٱللَّهِ", ReciteDisplay.BOTH, playing = false, progress = 0.0)
    ok("besmele ogesi ayet 0", besmele.surah == 36 && besmele.ayah == 0 && besmele.status == "Duraklatıldı")

    // 4. Indirici: yerel HTTP sunucusu (/<kari>/<dosya>)
    val hits = AtomicInteger(0)
    val flaky = AtomicInteger(0)
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { ex ->
        hits.incrementAndGet()
        val path = ex.requestURI.path
        val name = path.substringAfterLast('/')
        val (code, body) = when {
            name == "missing.mp3" -> 404 to "yok".toByteArray()
            // ilk istekte 500, sonra 200 (yeniden deneme)
            name == "flaky.mp3" && flaky.getAndIncrement() == 0 -> 500 to "hata".toByteArray()
            name.endsWith(".mp3") -> 200 to ByteArray(4096 + name.hashCode().and(0xff)) { (it % 251).toByte() }
            else -> 404 to ByteArray(0)
        }
        ex.sendResponseHeaders(code, body.size.toLong())
        ex.responseBody.use { it.write(body) }
    }
    server.start()
    val root = Files.createTempDirectory("recite").toFile()
    try {
        val base0 = "http://127.0.0.1:${server.address.port}"
        val dl = RecitationDownloader(root, baseUrl = base0, parallel = 3, tries = 3)
        val files = listOf("001001.mp3", "002255.mp3", "missing.mp3", "flaky.mp3", "002255.mp3")
        var lastProgress: RecitationDownloader.Progress? = null
        val r1 = dl.download("Test_kari", files) { p -> lastProgress = p }
        ok("indir: 3 indi, 1 yok", r1.total == 4 && r1.downloaded == 3 && r1.failed == 1 && r1.skipped == 0) { "$r1" }
        ok("indir: 404 hatasi", r1.lastError?.contains("HTTP 404") == true) { "${r1.lastError}" }
        ok("indir: ilerleme sonu", lastProgress?.done == 4 && lastProgress?.total == 4) { "$lastProgress" }
        ok("indir: dosya yerinde", dl.localFile("Test_kari", "002255.mp3")?.length()?.let { it > 4000 } == true)
        ok("indir: yok dosyasi yok", dl.localFile("Test_kari", "missing.mp3") == null)
        ok("indir: .part kalmadi", root.walkTopDown().none { it.name.endsWith(".part") })
        ok("indir: liste", dl.downloadedFiles("Test_kari") == setOf("001001.mp3", "002255.mp3", "flaky.mp3"))
        val hitsBefore = hits.get()
        val r2 = dl.download("Test_kari", listOf("001001.mp3", "002255.mp3"))
        ok("tekrar: atlandi, istek yok", r2.skipped == 2 && r2.downloaded == 0 && hits.get() == hitsBefore) { "$r2" }
        // iptal: hic yeni dosya baslamaz
        val r3 = dl.download("Test_kari", listOf("003001.mp3", "003002.mp3"), cancelled = { true })
        ok("iptal", r3.cancelled && r3.downloaded == 0 && dl.localFile("Test_kari", "003001.mp3") == null) { "$r3" }
        val size = dl.sizeBytes("Test_kari")
        val freed = dl.delete("Test_kari")
        ok("sil", size > 0 && freed == size && !dl.dir("Test_kari").exists() && dl.downloadedFiles("Test_kari").isEmpty())
        // erisilemeyen sunucu: hata sayilir, cokmez
        val dead = RecitationDownloader(root, baseUrl = "http://127.0.0.1:9", parallel = 1, connectTimeoutMs = 500, tries = 1)
        val r4 = dead.download("Test_kari", listOf("001001.mp3"))
        ok("sunucu yok", r4.failed == 1 && r4.downloaded == 0) { "$r4" }
    } finally {
        server.stop(0)
        root.deleteRecursively()
    }

    fails.forEach { println("HATA recite: $it") }
    println("recite: ${total - fails.size}/$total")
    return fails.size
}

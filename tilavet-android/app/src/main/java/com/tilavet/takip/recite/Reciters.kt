package com.tilavet.takip.recite

/**
 * Kur'an dinleme modu: kariler. Ses EveryAyah'tan ayet ayet MP3 (https://everyayah.com/data/<klasor>/<SSSAAA>.mp3) —
 * her ayet ayri dosya oldugu icin calan ayet (ve ayetteki sure) kesin bilinir, telefon listesi / G2 gozluk ona gore
 * ilerler. Ilk etapta internetten calinir; istenirse ayet / sure / tum kiraat telefona indirilir (RecitationDownloader).
 * Klasor adlari EveryAyah'in (training/build_dataset.py, tests/synth/build_synth.py ile ayni kaynak); CI'da derleme
 * denetimi her karinin ilk ve son dosyasini yoklar (tools/kiraat_yokla.py) — olmayan klasor listeden cikarilir.
 * Android'siz — JVM'de test edilir (tests/jvm, recite).
 */
data class Reciter(
    /** EveryAyah klasor adi; indirilen dosyalarin klasoru ve ayarlardaki anahtar da bu. */
    val id: String,
    /** Ekrandaki ad (Turkce yazim). */
    val name: String,
    /** "Murattal" (tertil), "Mücevved" (makamli, yavas), "Öğretici" (tekrarli / yavas). */
    val style: String,
    /** MP3 bit hizi (kbit/s) — indirme boyutu tahmini. */
    val kbps: Int,
) {
    /**
     * Tum Kur'an'in yaklasik boyutu (MB): murattal okuyus ~18 saat (Afasi 128 kbit/s ~1 GB), mucevved / ogretici ~2 kati.
     * Sadece kullaniciya "yaklasik" bilgi; gercek boyut karidan kariye degisir.
     */
    val approxFullMb: Int
        get() {
            val hours = if (style == STYLE_MURATTAL) 18.0 else 36.0
            return (kbps / 8.0 * hours * 3600.0 / 1024.0).toInt()
        }

    companion object {
        const val STYLE_MURATTAL = "Murattal"
        const val STYLE_MUJAWWAD = "Mücevved"
        const val STYLE_TEACHING = "Öğretici"
    }
}

object Reciters {
    /** EveryAyah ayet ayet ses arsivi. */
    const val BASE_URL = "https://everyayah.com/data"

    /** Varsayilan: Mishary Rasid el-Afasi (CI'da sentetik test verisi de bu klasorden indirildi). */
    const val DEFAULT_ID = "Alafasy_128kbps"

    /**
     * Liste sirasi = ekrandaki sira: en bilinen murattal kariler once. Dogrulanmis (CI'da indirildi): Alafasy_128kbps,
     * Husary_128kbps, Saood_ash-Shuraym_128kbps; digerleri derleme denetiminde yoklanir.
     */
    val ALL: List<Reciter> = listOf(
        Reciter("Alafasy_128kbps", "Mişari Raşid el-Afasi", Reciter.STYLE_MURATTAL, 128),
        Reciter("Husary_128kbps", "Mahmud Halil el-Husari", Reciter.STYLE_MURATTAL, 128),
        Reciter("Abdul_Basit_Murattal_192kbps", "Abdulbasit Abdussamed", Reciter.STYLE_MURATTAL, 192),
        Reciter("Minshawy_Murattal_128kbps", "Muhammed Sıddık el-Minşavi", Reciter.STYLE_MURATTAL, 128),
        Reciter("Abdurrahmaan_As-Sudais_192kbps", "Abdurrahman es-Südeys", Reciter.STYLE_MURATTAL, 192),
        Reciter("Saood_ash-Shuraym_128kbps", "Suud eş-Şureym", Reciter.STYLE_MURATTAL, 128),
        Reciter("MaherAlMuaiqly128kbps", "Mahir el-Muaykılî", Reciter.STYLE_MURATTAL, 128),
        Reciter("Ghamadi_40kbps", "Saad el-Gamidi", Reciter.STYLE_MURATTAL, 40),
        Reciter("Ahmed_ibn_Ali_al-Ajamy_128kbps_ketaballah.net", "Ahmed el-Acemi", Reciter.STYLE_MURATTAL, 128),
        Reciter("Abu_Bakr_Ash-Shaatree_128kbps", "Ebu Bekir eş-Şatırî", Reciter.STYLE_MURATTAL, 128),
        Reciter("Hani_Rifai_192kbps", "Hani er-Rifai", Reciter.STYLE_MURATTAL, 192),
        Reciter("Yasser_Ad-Dussary_128kbps", "Yasir ed-Devserî", Reciter.STYLE_MURATTAL, 128),
        Reciter("Nasser_Alqatami_128kbps", "Nasır el-Katamî", Reciter.STYLE_MURATTAL, 128),
        Reciter("Hudhaify_128kbps", "Ali el-Huzeyfî", Reciter.STYLE_MURATTAL, 128),
        Reciter("Salah_Al_Budair_128kbps", "Salah el-Budeyr", Reciter.STYLE_MURATTAL, 128),
        Reciter("Muhammad_Ayyoub_128kbps", "Muhammed Eyyub", Reciter.STYLE_MURATTAL, 128),
        Reciter("Muhammad_Jibreel_128kbps", "Muhammed Cibril", Reciter.STYLE_MURATTAL, 128),
        Reciter("Abdullah_Basfar_192kbps", "Abdullah Basfar", Reciter.STYLE_MURATTAL, 192),
        Reciter("Khaalid_Abdullaah_al-Qahtaanee_192kbps", "Halid el-Kahtanî", Reciter.STYLE_MURATTAL, 192),
        Reciter("Mohammad_al_Tablaway_128kbps", "Muhammed et-Tablavi", Reciter.STYLE_MURATTAL, 128),
        Reciter("Fares_Abbad_64kbps", "Faris Abbad", Reciter.STYLE_MURATTAL, 64),
        Reciter("Ali_Jaber_64kbps", "Ali Cabir", Reciter.STYLE_MURATTAL, 64),
        Reciter("Husary_128kbps_Mujawwad", "Mahmud Halil el-Husari", Reciter.STYLE_MUJAWWAD, 128),
        Reciter("Abdul_Basit_Mujawwad_128kbps", "Abdulbasit Abdussamed", Reciter.STYLE_MUJAWWAD, 128),
        Reciter("Minshawy_Mujawwad_192kbps", "Muhammed Sıddık el-Minşavi", Reciter.STYLE_MUJAWWAD, 192),
        Reciter("Ayman_Sowaid_64kbps", "Eymen Süveyd", Reciter.STYLE_TEACHING, 64),
    )

    /** Ayardaki id → kari (bilinmeyen / listeden cikarilmis id → varsayilan). */
    fun byId(id: String?): Reciter = ALL.firstOrNull { it.id == id } ?: ALL.first { it.id == DEFAULT_ID }
}

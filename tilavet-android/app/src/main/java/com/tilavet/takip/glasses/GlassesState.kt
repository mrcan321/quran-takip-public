package com.tilavet.takip.glasses

/**
 * Even Realities G2 gozlugune giden ekran durumu: G2 eklentisi (assets/g2, Even uygulamasinin WebView'inde calisir)
 * GlassesBridge'in /state adresinden JSON olarak okur ve gozluge yazar. UiState'ten turetilir (MainViewModel);
 * state machine kararlarini ETKILEMEZ. Android'siz — JVM'de test edilir (tests/jvm, `glasses`).
 *
 * Gozluk fontunda Arapca harf yok (G2 firmware fontu: Latin / Kiril / Yunan / CJK) → ayet metni gozlukte eklentinin
 * cizdigi gri tonlu goruntu olarak gosterilir (istege bagli); Turkce meal ve basliklar duz metin.
 */
data class GlassesState(
    /** Pipeline calisiyor (mikrofon ya da simulasyon). */
    val listening: Boolean = false,
    val sim: Boolean = false,
    /** Kisa durum ("Dinleniyor", "kamet: Fatiha bekleniyor"...). */
    val status: String = "",
    /** Okunan ayet; 0 = henuz yok. */
    val surah: Int = 0,
    val ayah: Int = 0,
    val surahName: String = "",
    val surahAyahCount: Int = 0,
    /** Dogrulanmamis aday (ekrandaki "ADAY"). */
    val tentative: Boolean = false,
    /** Okunan ayette imamin geldigi yer: son vurgulu kelime / ayetin kelime sayisi (0-1) — uzun mealde sayfa secimi. */
    val progress: Double = 0.0,
    /**
     * Sureyle sayfalama (Ayarlar → G2 SAYFALAMA: SAYFA SÜRESİ; bkz. GlassesPaging): >= 0 ise uzun ayetin gosterilecek sayfasi
     * (eklenti son sayfada durur — layout.js pickPage), -1 = sayfa [progress]'e gore (imamin / sesin ilerlemesi, eski davranis).
     */
    val pageIndex: Int = -1,
    val meal: String = "",
    /** Ayet metni (KFGQPC yazimi, MushafData.displayText) — eklenti Arapca goruntusu icin. */
    val arabic: String = "",
    /** Ayarlar → G2'DE ARAPÇA: eklenti ayet metnini goruntu olarak da cizer. */
    val showArabic: Boolean = false,
    /**
     * Kur'an dinleme modu, gorunum ARAPÇA: meal yok, ayet metni eklentide tam ekran buyuk Arapca (layout.js arabicb /
     * arabicbn; showArabic ile birlikte). Kullanici: "ister orijinal Kur'an Arapcasi ister meal isterse ikisi gorunsun".
     */
    val arabicOnly: Boolean = false,
    /** Ayarlar → G2 YAZI: BÜYÜK (varsayilan) — sadece meal, sigan en buyuk puntoda (eklentide goruntu olarak cizilir). */
    val bigText: Boolean = true,
    /** Ayarlar → G2 YAZI BOYUTU: buyuk yazida en kucuk punto (px; kisa metin daha buyuk, sigmayan sayfalanir). */
    val textPx: Int = DEFAULT_TEXT_PX,
    /**
     * Ayarlar → G2 ÜST BİLGİ (eski adi G2'DE SURE / AYET ADI; JSON adi tarihsel): ustte gozlugun kendi yazisiyla
     * "Bakara: 255 · 1. REKÂT · KIYAM 1/3" (ADAY da orada). KAPALI → baslik yok — buyuk yazida da, gozlugun kendi yazisinda
     * (NORMAL) ve Arapcada da (APK #105 sonrasi; kullanici: "G2'nin kendi fontunu secince bu ayar kayboluyor").
     */
    val bigHeader: Boolean = true,
    /**
     * Ayarlar → YAZI KÜÇÜLECEKSE ÜST BİLGİYİ GİZLE (bigHeader acikken, buyuk yazida): ust bilgi yuzunden meal daha kucuk
     * puntoda cizilecekse ya da bir sayfa daha bolunecekse o ekranda ust bilgi gosterilmez (layout.js buildScreen).
     * Kullanici: "yazilar ekrana sigmayacagi icin font kucultulecekse ust bilgiyi gizle".
     */
    val headerAutoHide: Boolean = false,
    /** Ayarlar → G2 REKÂT BİLGİSİNİ GİZLE: baslikta (ve bos ekranin ust satirinda) rekat / durus yok — sadece "Sure: ayet". */
    val hideRakat: Boolean = false,
    /** Ayarlar → G2 SABİT YAZI BOYUTU: buyuk yazi her metinde textPx (kisa metin buyutulmez, uzun meal kucultulmez). */
    val fixedSize: Boolean = false,
    /** Ayarlar → G2 YAZI TİPİ: buyuk yazinin fontu (FONTS; layout.js BIG_FONTS — sadece gozluk, telefon degismez). */
    val bigFont: String = DEFAULT_FONT,
    /** Ayarlar → G2 YAZI KALINLIĞI: 300 İNCE / 500 NORMAL / 700 KALIN / 800 ÇOK KALIN (WEIGHTS; layout.js BIG_WEIGHTS). */
    val bigWeight: Int = DEFAULT_WEIGHT,
    /**
     * Ayarlar → G2 AYETİ TEK EKRANA SIĞDIR: buyuk yazida uzun meal sayfalara bolunmez, punto gerektigi kadar kuculur
     * (onePageMinPx'e kadar). Kullanici: "bir ayet 2 veya 3 sayfada gosterilince tum ayeti okumak zor".
     */
    val onePage: Boolean = false,
    /**
     * Ayarlar → G2 TEK EKRAN EN KÜÇÜK YAZI (px, MIN..MAX_ONE_PAGE_PX): tek ekranda punto en fazla buna iner; bu puntoda da
     * sigmayan meal sayfalanir (en az sayfa). Kullanici: "alt siniri kullaniciya birak, altinda kalacaksa sayfalama yaptir".
     */
    val onePageMinPx: Int = DEFAULT_ONE_PAGE_PX,
    /**
     * Ses kesildi (TextHold): okunan ayet metni kalkti — gozlukte alti bos, ustte rekat / durus (blankHeader) ya da ekran
     * bombos. Kullanici: "zammdan sonra rukuya gidilince ayet asili kalmasin, ekran bos kalsin".
     */
    val blank: Boolean = false,
    /**
     * Ayarlar → G2 BOŞ EKRANDA ÜST BİLGİ: bos ekranda (blank) ustte rekat / durus. Varsayilan KAPALI — kullanici (APK
     * #102): "ekran bos kaldiginda ust bilgi durmasin; bir ayara bagla" (APK #52-102 hep gosteriyordu).
     */
    val blankHeader: Boolean = false,
    /**
     * Ayarlar → G2 DURUM YAZISINI GİZLE: dinleme kapaliyken ("Dinleme kapalı") ve dinlenirken ayet bulunana kadar
     * ("Dinleniyor", "Kamet · Fatiha bekleniyor") gozluk ekrani bos. Kullanici: "ekran bombos olsun".
     */
    val hideStatus: Boolean = false,
    /** "2. REKÂT · KIYAM" (RakatTracker), bos = gosterme. */
    val rakat: String = "",
    /**
     * Zikir karti / ezan penceresi: baslik ("TEKBİR", "KAMET"), okunus, Turkce anlami; bos baslik = yok. Gozlukte sadece
     * Turkce anlami yazilir (layout.js noteText; kullanici: "Allahu ekber Allah en buyuktur olmasin"), okunus yedek.
     */
    val noteTitle: String = "",
    val noteReading: String = "",
    val noteTurkish: String = "",
    /**
     * Ayarlar → G2 DEMO (0 = kapali, 1-4): gozlugu deneyecek kisi icin cerceveli, numarali satirli deneme yazisi (demo 1
     * kisa, demo 4 tum ekran); her seyin onunde. Yazi tipi / kalinlik / boyut ayarlari degisince gozlukte hemen degisir
     * (layout.js demoLayout). Kalici degil: ayarlar kapaninca ya da dinleme baslayinca kapanir.
     */
    val demo: Int = 0,
    /**
     * Ayarlar → G2 MEALDE AYET ADI: "off" (KAPALI, varsayilan) / "start" (BAŞTA: "Bakara: 33 — meal…") / "end" (SONDA:
     * "meal… — Bakara: 33"). Kullanici: "meali verirken hangi ayete ait oldugunu gosterme ozelligi ekle" (layout.js
     * mealWithLabel).
     */
    val mealLabel: String = MEAL_LABEL_OFF,
    /**
     * Ayarlar → SATIR ARTSA DA EKLE: KAPALI (varsayilan) iken ayet adi meale satir / sayfa ekleyecekse (degisken boyutta
     * yaziyi kucultecekse) eklenmez; AÇIK iken her durumda eklenir.
     */
    val mealLabelGrow: Boolean = false,
) {
    /** /state yaniti. [seq]: durum her degistiginde artar (eklenti uzun yoklamada `since` olarak geri yollar). */
    fun toJson(seq: Long): String {
        val sb = StringBuilder(256 + meal.length + arabic.length * 2)
        sb.append('{')
        sb.append("\"v\":1,\"seq\":").append(seq)
        sb.append(",\"listening\":").append(listening)
        sb.append(",\"sim\":").append(sim)
        sb.append(",\"status\":").append(quote(status))
        sb.append(",\"surah\":").append(surah)
        sb.append(",\"ayah\":").append(ayah)
        sb.append(",\"surahName\":").append(quote(surahName))
        sb.append(",\"surahAyahCount\":").append(surahAyahCount)
        sb.append(",\"tentative\":").append(tentative)
        sb.append(",\"progress\":").append(if (progress.isFinite()) "%.3f".format(java.util.Locale.ROOT, progress) else "0")
        sb.append(",\"pageIndex\":").append(pageIndex)
        sb.append(",\"meal\":").append(quote(meal))
        sb.append(",\"arabic\":").append(quote(arabic))
        sb.append(",\"showArabic\":").append(showArabic)
        sb.append(",\"arabicOnly\":").append(arabicOnly)
        sb.append(",\"bigText\":").append(bigText)
        sb.append(",\"textPx\":").append(textPx)
        sb.append(",\"bigHeader\":").append(bigHeader)
        sb.append(",\"headerAutoHide\":").append(headerAutoHide)
        sb.append(",\"hideRakat\":").append(hideRakat)
        sb.append(",\"fixedSize\":").append(fixedSize)
        sb.append(",\"bigFont\":").append(quote(bigFont))
        sb.append(",\"bigWeight\":").append(bigWeight)
        sb.append(",\"onePage\":").append(onePage)
        sb.append(",\"onePageMinPx\":").append(onePageMinPx)
        sb.append(",\"blank\":").append(blank)
        sb.append(",\"blankHeader\":").append(blankHeader)
        sb.append(",\"hideStatus\":").append(hideStatus)
        sb.append(",\"rakat\":").append(quote(rakat))
        sb.append(",\"noteTitle\":").append(quote(noteTitle))
        sb.append(",\"noteReading\":").append(quote(noteReading))
        sb.append(",\"noteTurkish\":").append(quote(noteTurkish))
        sb.append(",\"demo\":").append(demo)
        sb.append(",\"mealLabel\":").append(quote(mealLabel))
        sb.append(",\"mealLabelGrow\":").append(mealLabelGrow)
        sb.append('}')
        return sb.toString()
    }

    companion object {
        /** Buyuk yazinin en kucuk puntosu: varsayilan ve ayar araligi (eklenti de ayni sinirlari uygular, layout.js BIG_PX). */
        const val DEFAULT_TEXT_PX = 48
        const val MIN_TEXT_PX = 30
        const val MAX_TEXT_PX = 80

        /** Tek ekran modunda en kucuk punto: varsayilan ve ayar araligi (layout.js ONE_PAGE_PX ile ayni). */
        const val DEFAULT_ONE_PAGE_PX = 20
        const val MIN_ONE_PAGE_PX = 12
        const val MAX_ONE_PAGE_PX = 40

        /**
         * Buyuk yazi fontlari (id → ayarlardaki ad); eklentideki layout.js BIG_FONTS ve assets/g2fonts/<id>.ttf ile ayni.
         * Kullanici: "bilimsel olarak rahat okunabilirligi arastirilmis 3 font daha, kalin ince secenekleri olsun".
         */
        val FONTS = linkedMapOf(
            "manrope" to "Manrope",
            "atkinson" to "Atkinson Hyperlegible",
            "lexend" to "Lexend",
            "inter" to "Inter",
        )
        const val DEFAULT_FONT = "manrope"
        /** Kalinlik → ayarlardaki ad (layout.js BIG_WEIGHTS ile ayni); varsayilan 700 = APK #44'ten beri Manrope 700. */
        val WEIGHTS = linkedMapOf(300 to "İNCE", 500 to "NORMAL", 700 to "KALIN", 800 to "ÇOK KALIN")
        const val DEFAULT_WEIGHT = 700

        /** Mealde ayet adi (layout.js mealWithLabel ile ayni degerler) → ayarlardaki ad. */
        const val MEAL_LABEL_OFF = "off"
        val MEAL_LABELS = linkedMapOf(MEAL_LABEL_OFF to "KAPALI", "start" to "BAŞTA", "end" to "SONDA")

        /** JSON string: ", \, kontrol karakterleri ve satir ayiricilari (U+2028/2029) kacirilir; digerleri UTF-8 aynen. */
        fun quote(s: String): String {
            val sb = StringBuilder(s.length + 2)
            sb.append('"')
            for (c in s) {
                when {
                    c == '"' -> sb.append("\\\"")
                    c == '\\' -> sb.append("\\\\")
                    c == '\n' -> sb.append("\\n")
                    c == '\r' -> sb.append("\\r")
                    c == '\t' -> sb.append("\\t")
                    c < ' ' || c == ' ' || c == ' ' -> sb.append("\\u%04x".format(c.code))
                    else -> sb.append(c)
                }
            }
            sb.append('"')
            return sb.toString()
        }
    }
}

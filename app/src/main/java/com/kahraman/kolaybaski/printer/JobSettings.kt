package com.kahraman.kolaybaski.printer

/** Kağıt boyutları. Nokta (pt, 1/72 inç) değerleri Gutenprint'in kullandığıyla aynıdır. */
enum class PaperSize(val label: String, val widthPt: Int, val heightPt: Int) {
    A4("A4", 595, 842),
    A5("A5", 420, 595),
    PHOTO_10x15("10×15 foto", 288, 432);

    val widthMm get() = widthPt * 25.4 / 72
    val heightMm get() = heightPt * 25.4 / 72
}

/**
 * Baskı kalitesi. Değerler Gutenprint'in Epson L210 modlarından alınmıştır:
 *  - Taslak  = 360×180 dpi: geçiş başına iki kat yol alır, en hızlı ve en az mürekkep
 *  - Normal  = 360×360 dpi
 *  - Yüksek  = 720×720 dpi: daha küçük damlalar (nokta boyu kodu 0x11), 4 kat veri, yavaş
 */
enum class PrintQuality(
    val label: String,
    val hint: String,
    val dpiX: Int,
    val dpiY: Int,
    val dotSizeCode: Int,
    /** Piksel başına mürekkep çarpanı (720'de damlalar küçük ama 4 kat fazla nokta var). */
    val inkScale: Float,
) {
    DRAFT("Taslak", "En hızlı, mürekkep tasarruflu, biraz soluk", 360, 180, 0x10, 1f),
    NORMAL("Normal", "Belgeler ve ödevler için", 360, 360, 0x10, 1f),
    HIGH("Yüksek", "Fotoğraflar için; yavaş", 720, 720, 0x11, 0.5f),
}

/** Sayfanın kağıda (ya da hücreye) yerleşimi */
enum class ScaleMode(val label: String) {
    FIT("Sığdır"),          // tamamı görünür, oran korunur
    FILL("Doldur"),         // boşluk kalmaz, taşan kısım kırpılır (fotoğraflar için)
    ACTUAL("Gerçek boyut"), // %100; PDF'lerde baskı boyutu belgeyle aynı
}

data class JobSettings(
    val paper: PaperSize = PaperSize.A4,
    val color: Boolean = true,
    val copies: Int = 1,
    val quality: PrintQuality = PrintQuality.NORMAL,
    /** Tek yönlü baskı: kafa yalnızca bir yönde basar; yavaştır ama dikey çizgiler daha düzgün olur. */
    val unidirectional: Boolean = false,
    /** Sayfayı kağıda sığdırırken yatay sayfaları otomatik döndür. */
    val autoRotate: Boolean = true,
    val scale: ScaleMode = ScaleMode.FIT,
    /** Bir kağıda kaç sayfa (1, 2 veya 4) */
    val pagesPerSheet: Int = 1,
    /** Elle çift taraflı: önce ön yüzler, kağıtlar çevrilip arka yüzler */
    val duplex: Boolean = false,
    /** "Doldur"da taşan kısmın hangi taraftan kırpılacağı: -1 üst/sol kalır, 0 ortadan, 1 alt/sağ kalır */
    val fillAlign: Int = 0,
) {
    /** L110'un kenar boşluğu: 9 pt ≈ 3.2 mm (sol, sağ, üst, alt). */
    val marginMm: Double get() = L110.MARGIN_PT * 25.4 / 72
}

/** Baskı verisinin gideceği yer (USB bağlantısı, Wi-Fi köprüsü, test arabelleği...). */
interface ByteSink {
    fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size)
    fun flush()
}

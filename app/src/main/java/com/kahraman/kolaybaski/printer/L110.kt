package com.kahraman.kolaybaski.printer

/**
 * Epson L110 / L210 ailesi için ESC/P2 sürücüsü.
 *
 * Bu yazıcılar Epson'ın genel ESC/P-R dilini DEĞİL, eski ESC/P2 raster dilini kullanır
 * (Epson'ın Linux'taki "201207w" model sürücüsü de böyledir). Komut dizisi, açık kaynak
 * Gutenprint'in (GPL) "Epson L210" (model 80) tanımından çıkarılmış ve onun gerçek çıktısıyla
 * karşılaştırılmıştır; L110 aynı baskı mekanizmasının tarayıcısız sürümüdür.
 *
 * Önemli noktalar:
 *  - Yazıcı kafayı kendi örgülemiyor; "softweave" yazılımda yapılır. Her geçişte renk başına
 *    59 nozul basar; nozullar dikeyde 1/180" aralıklıdır (360 dpi'de 2, 720 dpi'de 4 satır).
 *  - Kafa her geçişte yatayda 360 dpi basar; 720 dpi için aynı satırlar iki kez, yarım nokta
 *    kaydırılarak (ESC ( $ 1) basılır.
 *  - Renk nozul grupları dikeyde kaydırılmıştır: macenta +1/3", sarı +2/3" (360 dpi'de 120 / 240 satır).
 *  - Nokta başına 2 bit: 0 = yok, 1 = küçük nokta, 3 = büyük nokta.
 *  - Her sayfa başlığı ve kapanışıyla kendi başına bir iş olarak gönderilir.
 */
object L110 {
    const val MARGIN_PT = 9
    // Renkli mod: renk başına 60 nozul (59'u kullanılır, sonuncusu boş gönderilir).
    // Siyah-beyaz mod: siyah kafanın 180 nozulu (örgü için 179'u; taslakta hepsi).
    private const val COLOR_LINES = 60
    private const val MONO_LINES = 180

    /** (ESC i renk kodu, kafa kaydırması 360 dpi satır cinsinden) — gönderim sırası: K, C, M, Y */
    private val CHANNELS = arrayOf(
        intArrayOf(0, 0),     // siyah
        intArrayOf(2, 0),     // camgöbeği
        intArrayOf(1, 120),   // macenta
        intArrayOf(4, 240),   // sarı
    )
    const val K = 0; const val C = 1; const val M = 2; const val Y = 3

    /** Yazdırılabilir alan, kalite moduna göre piksel cinsinden (x: dpiX, y: dpiY). */
    data class Area(val width: Int, val height: Int, val widthPt: Int, val heightPt: Int)

    fun printableArea(paper: PaperSize, q: PrintQuality): Area {
        val wPt = paper.widthPt - 2 * MARGIN_PT
        val hPt = paper.heightPt - 2 * MARGIN_PT
        return Area(wPt * q.dpiX / 72, hPt * q.dpiY / 72, wPt, hPt)
    }

    fun interface Progress { fun update(fraction: Float) }

    /** Bir sayfayı (dört mürekkep düzlemi) tam bir yazdırma işi olarak gönderir. */
    fun writePage(
        sink: ByteSink,
        paper: PaperSize,
        settings: JobSettings,
        planes: InkPlanes,
        progress: Progress,
        isCancelled: () -> Boolean,
    ): Boolean {
        val q = settings.quality
        val mono = !settings.color
        writeHeader(sink, paper, q, settings.unidirectional, mono)

        val sep = q.dpiY / 180                                   // nozul aralığı (satır)
        val hPasses = q.dpiX / 360                               // yatay alt geçiş sayısı
        val LINES = if (mono) MONO_LINES else COLOR_LINES
        // Gerçekte basan nozul sayısı: renkte 59 (60. satır her zaman boş gönderilir), siyah-beyazda 180.
        // Örgünün her satırı tam bir kez kapsaması için nozul sayısı ile aralık aralarında asal olmalı
        // (59 asal; siyah-beyazda 360/720 dpi için 179).
        // v2.7 düzeltmesi: eskiden taslakta (sep == 1) renkte 60 nozul sayılıyordu; olmayan 60. nozula düşen
        // satır hiç basılmıyor, her 60 satırda (≈ 8.5 mm) bir ince beyaz çizgi kalıyordu.
        val NOZZLES = when {
            !mono -> COLOR_LINES - 1
            sep == 1 -> MONO_LINES
            else -> MONO_LINES - 1
        }
        val channels = if (mono) CHANNELS.copyOfRange(0, 1) else CHANNELS
        val maxOffset = if (mono) 0 else 240 * q.dpiY / 360
        val top = MARGIN_PT * q.dpiY / 72                        // kağıttaki ilk görüntü satırı
        val vStart = top
        val vEnd = top + planes.height - 1 + maxOffset           // en alttaki sarı satırın sanal konumu
        val covered = BooleanArray(vEnd + 1)
        val rowBytes = planes.rowBytes
        val block = ByteArray(rowBytes * LINES)
        // v2.7.1 düzeltmesi: PackBits 2 baytlık tekrarları ayrı paketlediği için "x y y x y y" gibi
        // tram desenlerinde çıktı girdiden %33'e kadar büyüyebiliyor; eski arabellek (rowBytes + %1)
        // taşıp baskıyı yarıda kesiyordu. En kötü durum 4/3 katı; 2 katı her zaman yeter.
        val packed = ByteArray(rowBytes * 2 + 8)
        val activeV = IntArray(NOZZLES)
        val dollar = Array(hPasses) { h -> cmd('$', le32(h)) }

        val positions = passPositions(vStart, vEnd, sep, NOZZLES)
        var lastSent = 0
        var cancelled = false
        for ((index, pos) in positions.withIndex()) {
            if (isCancelled()) { cancelled = true; break }
            // Bu konumda ilk kez basılacak sanal satırlar (-1 = bu nozul boş geçer)
            var any = false
            for (j in 0 until NOZZLES) {
                val v = pos + sep * j
                activeV[j] = if (v in vStart..vEnd && !covered[v]) { any = true; v } else -1
            }
            if (any) {
                for (h in 0 until hPasses) {
                    var advanceSent = false
                    for (ch in channels) {
                        val channel = channelIndex(ch[0])
                        val offset = ch[1] * q.dpiY / 360
                        java.util.Arrays.fill(block, 0)
                        var hasInk = false
                        for (j in 0 until NOZZLES) {
                            val v = activeV[j]
                            if (v < 0) continue
                            val row = v - offset - top
                            if (row < 0 || row >= planes.height) continue
                            if (planes.copyRowIfInked(channel, h, row, block, j * rowBytes)) hasInk = true
                        }
                        if (!hasInk) continue
                        if (!advanceSent) {
                            sink.write(cmd('v', le32(pos - lastSent)))   // 0 olsa da gönderilir (sendZeroAdvance)
                            lastSent = pos
                            advanceSent = true
                        }
                        if (h > 0) sink.write(dollar[h])                // yarım nokta sağa
                        // ESC i renk, sıkıştırma=1, bit=2, bayt/satır, satır sayısı
                        sink.write(byteArrayOf(0x1B, 'i'.code.toByte(), ch[0].toByte(), 1, 2) + le16(rowBytes) + le16(LINES))
                        for (line in 0 until LINES) {
                            val n = PackBits.encode(block, line * rowBytes, rowBytes, packed)
                            sink.write(packed, 0, n)
                        }
                        sink.write(byteArrayOf(0x0D))
                    }
                }
                for (j in 0 until NOZZLES) if (activeV[j] >= 0) covered[activeV[j]] = true
            }
            progress.update((index + 1).toFloat() / positions.size)
        }
        writeTrailer(sink)
        sink.flush()
        return !cancelled
    }

    /**
     * Geçiş konumları (Gutenprint ile aynı kurallar):
     *  - n satırlık (renkli 59, siyah-beyaz 179/180) sabit bir ızgarada ilerlenir; sayfa başında örgünün tüm satırları
     *    kapsaması için önce 1'er satır kayılır (0, 1, …, sep-1, sonra 59, 118 …).
     *  - Son geçişler, kafanın en alt nozulu en alttaki (sarı kaydırmalı) satıra denk gelecek
     *    konumu AŞMAZ. Aşarsa yazıcı sayfanın bittiğini sanıp kağıdı erken çıkarıyor.
     */
    internal fun passPositions(vStart: Int, vEnd: Int, sep: Int, n: Int): IntArray {
        val b = Math.floorDiv(vStart - (sep - 1) * n, n) * n
        val first = if (b >= 0) b else 0
        val maxPos = maxOf(vEnd - (n - 1) * sep, first + sep - 1)
        val out = ArrayList<Int>()
        var k = 0
        while (true) {
            val p = when {
                b >= 0 -> b + k * n
                k < sep -> k
                else -> (k - sep + 1) * n
            }
            if (p > maxPos - (sep - 1)) {
                for (t in maxPos - sep + 1..maxPos) if (t >= 0 && (out.isEmpty() || t > out.last())) out.add(t)
                break
            }
            out.add(p)
            k++
        }
        return out.toIntArray()
    }

    private fun channelIndex(colorCode: Int) = when (colorCode) { 0 -> K; 2 -> C; 1 -> M; else -> Y }

    private fun writeHeader(sink: ByteSink, paper: PaperSize, q: PrintQuality, unidirectional: Boolean, mono: Boolean) {
        // Sayfa birimleri 1/dpiY inç; değerler 360 dpi'deki karşılıklarından ölçeklenir
        fun scale(v360: Int) = Math.floorDiv(v360 * q.dpiY, 360)
        val w360 = paper.widthPt * 5
        val h360 = paper.heightPt * 5
        val pageLength = scale(h360 + 120)
        // Paket modundan çık + sıfırla
        sink.write(byteArrayOf(0, 0, 0, 0x1B, 0x01) + "@EJL 1284.4\n@EJL     \n".ascii() + byteArrayOf(0x1B, 0x40, 0x1B, 0x40))
        // REMOTE1: PM, SN
        sink.write(byteArrayOf(0x1B, 0x28, 0x52, 8, 0, 0) + "REMOTE1".ascii() +
            "PM".ascii() + byteArrayOf(2, 0, 0, 0) +
            "SN".ascii() + byteArrayOf(3, 0, 0, 0, 1) +
            byteArrayOf(0x1B, 0, 0, 0))
        sink.write(cmd('G', byteArrayOf(1)))                                       // grafik modu
        sink.write(cmd('U', byteArrayOf((2880 / q.dpiY).toByte(), (2880 / q.dpiY).toByte(),
            (2880 / q.dpiX).toByte(), 0x40, 0x0B)))                                // birimler (2880 tabanı)
        sink.write(cmd('K', byteArrayOf(0, if (mono) 1 else 2)))                   // 1 = siyah-beyaz, 2 = renkli
        sink.write(cmd('i', byteArrayOf(0)))                                       // yazıcı örgüsü kapalı
        sink.write(byteArrayOf(0x1B, 'U'.code.toByte(), if (unidirectional) 1 else 0)) // baskı yönü
        sink.write(cmd('e', byteArrayOf(0, q.dotSizeCode.toByte())))               // nokta boyu
        sink.write(cmd('D', byteArrayOf(0x40, 0x38, 0x50, 0x28)))                  // nozul: dikey 1/180, yatay 1/360
        sink.write(cmd('C', le32(pageLength)))                                     // sayfa uzunluğu
        sink.write(cmd('c', le32(if (mono) 0 else scale(-240)) + le32(scale(h360 - 40))))           // üst / alt sınır
        sink.write(cmd('S', le32(scale(w360)) + le32(pageLength)))                 // kağıt boyutu
    }

    private fun writeTrailer(sink: ByteSink) {
        sink.write(byteArrayOf(0x0C, 0x1B, 0x40))                                  // sayfayı çıkar, sıfırla
        sink.write(byteArrayOf(0x1B, 0x28, 0x52, 8, 0, 0) + "REMOTE1".ascii() +
            "LD".ascii() + byteArrayOf(0, 0) +
            "JE".ascii() + byteArrayOf(1, 0, 0) +
            byteArrayOf(0x1B, 0, 0, 0))
    }

    private fun cmd(c: Char, data: ByteArray) =
        byteArrayOf(0x1B, '('.code.toByte(), c.code.toByte()) + le16(data.size) + data

    private fun String.ascii() = toByteArray(Charsets.US_ASCII)
    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
}

/**
 * Bir sayfanın dört mürekkep düzlemi (K, C, M, Y), piksel başına 2 bit.
 * 720 dpi'de her düzlem yatayda iki alt düzleme (çift / tek sütunlar) bölünür, çünkü kafa
 * her geçişte 360 dpi basar.
 */
class InkPlanes(val width: Int, val height: Int, val hSplit: Int) {
    /** Bir alt düzlemdeki sütun sayısı ve satır baytı */
    private val subWidth = (width + hSplit - 1) / hSplit
    val rowBytes = (subWidth * 2 + 7) / 8
    private val planes = Array(4 * hSplit) { ByteArray(rowBytes * height) }
    /** Satırda mürekkep var mı (boş satırları hızlıca atlamak için). */
    private val inked = Array(4 * hSplit) { BooleanArray(height) }

    fun clear() {
        for (p in planes) java.util.Arrays.fill(p, 0)
        for (f in inked) java.util.Arrays.fill(f, false)
    }

    /** [code]: 0 yok, 1 küçük, 3 büyük nokta. */
    fun set(channel: Int, x: Int, y: Int, code: Int) {
        if (code == 0) return
        val sub = channel * hSplit + x % hSplit
        val sx = x / hSplit
        val i = y * rowBytes + (sx shr 2)
        val shift = 6 - 2 * (sx and 3)
        planes[sub][i] = (planes[sub][i].toInt() or (code shl shift)).toByte()
        inked[sub][y] = true
    }

    internal fun copyRowIfInked(channel: Int, part: Int, row: Int, dest: ByteArray, destOffset: Int): Boolean {
        val sub = channel * hSplit + part
        if (!inked[sub][row]) return false
        System.arraycopy(planes[sub], row * rowBytes, dest, destOffset, rowBytes)
        return true
    }
}

/** ESC/P2 "ESC i" satır sıkıştırması (TIFF PackBits, bayt bazında). */
object PackBits {
    fun encode(src: ByteArray, off: Int, len: Int, out: ByteArray): Int {
        var o = 0
        var i = 0
        while (i < len) {
            var run = 1
            while (i + run < len && run < 128 && src[off + i + run] == src[off + i]) run++
            if (run >= 2) {
                out[o++] = (257 - run).toByte()
                out[o++] = src[off + i]
                i += run
            } else {
                val start = i
                var n = 1
                i++
                while (i < len && n < 128) {
                    if (i + 1 < len && src[off + i] == src[off + i + 1]) break
                    n++; i++
                }
                out[o++] = (n - 1).toByte()
                System.arraycopy(src, off + start, out, o, n)
                o += n
            }
        }
        return o
    }
}

package com.kahraman.kolaybaski.printer

/**
 * RGB → CMYK renk ayrımı ve tramlama (hata dağıtımı, yılan yönlü Floyd–Steinberg).
 *
 * Yazıcının iki nokta boyu var: küçük (~%28 mürekkep) ve büyük (%100). Her kanal bu üç
 * seviyeye (yok / küçük / büyük) en yakın değere yuvarlanır, artan hata komşulara dağıtılır.
 * Siyah mümkün olduğunca K mürekkebiyle basılır (metin keskin ve renkli mürekkep tasarrufu).
 */
class Ditherer(
    private val width: Int,
    private val planes: InkPlanes,
    private val color: Boolean,
    /** Piksel başına mürekkep çarpanı (kalite moduna göre) */
    private val inkScale: Float = 1f,
) {

    private val err = Array(4) { FloatArray(width + 2) }
    private val next = Array(4) { FloatArray(width + 2) }
    private val ink = Array(4) { FloatArray(width) }
    private var row = 0
    private var seed = 12345

    /** [argb] dizisinde [offset]'ten başlayan bir satırı işler. */
    fun processRow(argb: IntArray, offset: Int, y: Int) {
        // 1) Renk ayrımı
        var blank = true
        for (x in 0 until width) {
            val c = argb[offset + x]
            val a = (c ushr 24) / 255f
            // Saydam alanlar beyaz kağıt
            val r = 1f - (1f - ((c shr 16) and 0xFF) / 255f) * a
            val g = 1f - (1f - ((c shr 8) and 0xFF) / 255f) * a
            val b = 1f - (1f - (c and 0xFF) / 255f) * a
            if (color) {
                val cc = 1f - r; val mm = 1f - g; val yy = 1f - b
                val k = minOf(cc, mm, yy)
                ink[L110.K][x] = curve(k)
                ink[L110.C][x] = curve(cc - k)
                ink[L110.M][x] = curve(mm - k)
                ink[L110.Y][x] = curve(yy - k)
            } else {
                ink[L110.K][x] = curve(1f - (0.299f * r + 0.587f * g + 0.114f * b))
                ink[L110.C][x] = 0f; ink[L110.M][x] = 0f; ink[L110.Y][x] = 0f
            }
            if (blank && (ink[0][x] > 0f || ink[1][x] > 0f || ink[2][x] > 0f || ink[3][x] > 0f)) blank = false
        }
        if (blank && carriedErrorIsTiny()) { row++; swapClear(); return }

        // 2) Hata dağıtımı (tek satırlarda sağdan sola)
        val ltr = row % 2 == 0
        for (ch in 0 until (if (color) 4 else 1)) {
            val e = err[ch]; val n = next[ch]; val src = ink[ch]
            var x = if (ltr) 0 else width - 1
            val step = if (ltr) 1 else -1
            while (x in 0 until width) {
                val v = src[x] + e[x + 1]
                val code: Int
                val out: Float
                // Eşiğe küçük gürültü: tramlamada düzenli desen/kutu izlerini kırar
                seed = seed * 1103515245 + 12345
                val nz = ((seed ushr 16) and 0x7FFF) / 32768f - 0.5f
                when {
                    v < SMALL / 2f + nz * 0.12f -> { code = 0; out = 0f }
                    v < (SMALL + 1f) / 2f + nz * 0.2f -> { code = 1; out = SMALL }
                    else -> { code = 3; out = 1f }
                }
                if (code != 0) planes.set(ch, x, y, code)
                val q = v - out
                // Floyd–Steinberg: 7/16 ileri, 3/16 geri-alt, 5/16 alt, 1/16 ileri-alt
                e[x + 1 + step] += q * 0.4375f
                n[x + 1 - step] += q * 0.1875f
                n[x + 1] += q * 0.3125f
                n[x + 1 + step] += q * 0.0625f
                x += step
            }
        }
        row++
        swapClear()
    }

    private fun carriedErrorIsTiny(): Boolean {
        for (ch in 0 until 4) for (v in err[ch]) if (v > 0.01f || v < -0.01f) return false
        return true
    }

    private fun swapClear() {
        for (ch in 0 until 4) {
            val t = err[ch]; err[ch] = next[ch]; next[ch] = t
            java.util.Arrays.fill(next[ch], 0f)
        }
    }

    /** Düz kağıtta noktalar yayılır; orta tonları biraz açarak telafi et (tablo ile hızlı). */
    private fun curve(v: Float): Float {
        if (v <= 0f) return 0f
        if (v >= 1f) return inkScale
        return CURVE[(v * 1023f).toInt()] * inkScale
    }

    companion object {
        private const val SMALL = 0.28f
        private val CURVE = FloatArray(1024) { Math.pow(it / 1023.0, 1.2).toFloat() }
    }
}

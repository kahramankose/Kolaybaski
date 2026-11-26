package com.kahraman.kolaybaski.print

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import com.kahraman.kolaybaski.printer.ByteSink
import com.kahraman.kolaybaski.printer.Ditherer
import com.kahraman.kolaybaski.printer.InkPlanes
import com.kahraman.kolaybaski.printer.L110
import com.kahraman.kolaybaski.printer.JobSettings
import com.kahraman.kolaybaski.printer.ScaleMode
import com.kahraman.kolaybaski.render.PageSource

/** Sayfanın kağıda nasıl yerleşeceği: ortalanmış, oranı korunmuş, gerekirse döndürülmüş. */
object PrintLayout {
    fun fitMatrix(
        srcW: Float, srcH: Float, areaW: Float, areaH: Float, autoRotate: Boolean,
        scale: ScaleMode = ScaleMode.FIT,
        /** Yalnızca FILL'de: -1 baştan (üst/sol), 0 ortadan, 1 sondan (alt/sağ) hizala */
        align: Int = 0,
    ): Matrix {
        val rotate = autoRotate && (srcW > srcH) != (areaW > areaH) && srcW != srcH
        val w = if (rotate) srcH else srcW
        val h = if (rotate) srcW else srcH
        val s = when (scale) {
            ScaleMode.FIT -> minOf(areaW / w, areaH / h)
            ScaleMode.FILL -> maxOf(areaW / w, areaH / h)
            ScaleMode.ACTUAL -> 1f      // kaynak birimi nokta (PDF) varsayılır
        }
        val m = Matrix()
        if (rotate) {
            m.setRotate(90f)
            m.postTranslate(srcH, 0f)
        }
        m.postScale(s, s)
        // Taşma yalnızca bir eksende olur; hiza o eksende uygulanır (diğerinde fark 0)
        val k = if (scale == ScaleMode.FILL) (align.coerceIn(-1, 1) + 1) / 2f else 0.5f
        m.postTranslate((areaW - w * s) * k, (areaH - h * s) * k)
        return m
    }

    /** Önizleme için: sayfayı kağıt üzerinde (kenar boşluklarıyla) küçük bir bitmap'e çizer. */
    fun renderPreview(source: PageSource, index: Int, settings: JobSettings, widthPx: Int): Bitmap {
        val paperW = settings.paper.widthMm.toFloat()
        val paperH = settings.paper.heightMm.toFloat()
        val pxPerMm = widthPx / paperW
        val heightPx = (paperH * pxPerMm).toInt()
        val margin = settings.marginMm.toFloat() * pxPerMm
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val m = fitMatrix(
            source.pageWidth(index), source.pageHeight(index),
            widthPx - 2 * margin, heightPx - 2 * margin, settings.autoRotate
        )
        m.postTranslate(margin, margin)
        source.render(index, bmp, m)
        if (!settings.color) toGrayscale(bmp)
        return bmp
    }

    private fun toGrayscale(bmp: Bitmap) {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        for (i in px.indices) {
            val c = px[i]
            val g = (Color.red(c) * 77 + Color.green(c) * 150 + Color.blue(c) * 29) shr 8
            px[i] = Color.argb(Color.alpha(c), g, g, g)
        }
        bmp.setPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
    }
}

/**
 * Sayfaları şerit şerit (128 satır) çizer, renk ayrımı + tramlama ile dört mürekkep düzlemine
 * dönüştürür, sonra L110'un ESC/P2 diliyle yazıcıya gönderir.
 */
class PrintEngine(private val sink: ByteSink) {

    /** [sending]: false = sayfa hazırlanıyor (çizim + tramlama), true = yazıcıya gönderiliyor */
    fun interface Progress { fun update(page: Int, totalPages: Int, fraction: Float, sending: Boolean) }

    /** @return iş tamamlandıysa true, iptal edildiyse false */
    fun print(
        source: PageSource,
        pages: List<Int>,
        settings: JobSettings,
        progress: Progress,
        isCancelled: () -> Boolean,
    ): Boolean {
        val q = settings.quality
        val area = L110.printableArea(settings.paper, q)
        val w = area.width
        val band = Bitmap.createBitmap(w, BAND, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * BAND)
        val planes = InkPlanes(w, area.height, q.dpiX / 360)

        val sequence = (1..settings.copies.coerceAtLeast(1)).flatMap { pages }
        try {
            for ((n, pageIndex) in sequence.withIndex()) {
                val base = n.toFloat() / sequence.size
                val share = 1f / sequence.size
                // 1) Çiz + tramla (ilerlemenin ilk yarısı)
                planes.clear()
                val ditherer = Ditherer(w, planes, settings.color, q.inkScale)
                // Sayfayı nokta (pt) cinsinden alana sığdır, sonra moda göre piksele ölçekle
                // (taslakta dikey çözünürlük yatayın yarısı)
                val matrix = PrintLayout.fitMatrix(
                    source.pageWidth(pageIndex), source.pageHeight(pageIndex),
                    area.widthPt.toFloat(), area.heightPt.toFloat(), settings.autoRotate
                ).apply { postScale(q.dpiX / 72f, q.dpiY / 72f) }
                var top = 0
                while (top < area.height) {
                    if (isCancelled()) return false
                    val h = minOf(BAND, area.height - top)
                    band.eraseColor(Color.WHITE)
                    source.render(pageIndex, band, Matrix(matrix).apply { postTranslate(0f, -top.toFloat()) })
                    band.getPixels(pixels, 0, w, 0, 0, w, h)
                    for (r in 0 until h) ditherer.processRow(pixels, r * w, top + r)
                    top += h
                    progress.update(n + 1, sequence.size, base + share * 0.5f * top / area.height, false)
                }
                // 2) Yazıcıya gönder (ikinci yarı)
                val done = L110.writePage(sink, settings.paper, settings, planes, { f ->
                    progress.update(n + 1, sequence.size, base + share * (0.5f + 0.5f * f), true)
                }, isCancelled)
                if (!done) return false
            }
        } finally {
            band.recycle()
        }
        return true
    }

    companion object { private const val BAND = 128 }
}

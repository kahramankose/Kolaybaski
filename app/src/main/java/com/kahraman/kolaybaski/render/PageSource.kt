package com.kahraman.kolaybaski.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import java.io.Closeable
import java.io.File

/**
 * Yazdırılacak sayfaların kaynağı. Her sayfa kendi koordinat sisteminde
 * [pageWidth] x [pageHeight] büyüklüğündedir; [render] bu koordinatları
 * verilen matrisle hedef bitmap'e çizer.
 *
 * Tüm metotlar senkronizedir: PdfRenderer aynı anda tek iş yapabilir.
 */
interface PageSource : Closeable {
    val pageCount: Int
    fun pageWidth(index: Int): Float
    fun pageHeight(index: Int): Float
    /** [clip]: yalnızca bu bölgeye (bitmap koordinatlarında) çiz; null = her yer. */
    fun render(index: Int, target: Bitmap, matrix: Matrix, clip: RectF? = null)
}

/** Kırpma bölgesini bitmap sınırlarına göre tam sayı dikdörtgene çevirir; boşsa null. */
internal fun clipRect(target: Bitmap, clip: RectF?): Rect? {
    val r = Rect(0, 0, target.width, target.height)
    if (clip == null) return r
    val c = Rect(
        Math.floor(clip.left.toDouble()).toInt(), Math.floor(clip.top.toDouble()).toInt(),
        Math.ceil(clip.right.toDouble()).toInt(), Math.ceil(clip.bottom.toDouble()).toInt(),
    )
    return if (r.intersect(c) && !r.isEmpty) r else null
}

class PdfPageSource(file: File) : PageSource {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val sizes = (0 until renderer.pageCount).map { i ->
        renderer.openPage(i).use { it.width.toFloat() to it.height.toFloat() }
    }
    private var openPage: PdfRenderer.Page? = null

    override val pageCount get() = sizes.size
    override fun pageWidth(index: Int) = sizes[index].first
    override fun pageHeight(index: Int) = sizes[index].second

    @Synchronized
    override fun render(index: Int, target: Bitmap, matrix: Matrix, clip: RectF?) {
        val dest = clipRect(target, clip) ?: return
        val page = openPage?.takeIf { it.index == index } ?: run {
            openPage?.close()
            renderer.openPage(index).also { openPage = it }
        }
        page.render(target, dest, matrix, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
    }

    @Synchronized
    override fun close() {
        openPage?.close(); openPage = null
        renderer.close(); fd.close()
    }
}

/** Bir veya birden fazla fotoğraf; her fotoğraf bir sayfa. */
class ImagePageSource(
    private val context: Context,
    private val uris: List<Uri>,
    /** Fotoğraf başına ek döndürme (90° adım, saat yönünde); eksikse 0 */
    initialTurns: List<Int> = emptyList(),
) : PageSource {

    private val turns = IntArray(uris.size) { (initialTurns.getOrNull(it) ?: 0).mod(4) }

    /** Bir fotoğrafın ek döndürmesini değiştirir (önizlemede "Döndür"). */
    @Synchronized
    fun setTurns(index: Int, quarter: Int) { turns[index] = quarter.mod(4) }

    private class Info(val width: Int, val height: Int, val exif: Matrix, val rotatedW: Float, val rotatedH: Float)

    private val infos = uris.map { readInfo(it) }
    /** Son çözülen birkaç fotoğraf (sayfaya çoklu fotoğrafta her şerit için yeniden çözmemek için) */
    private val cache = object : LinkedHashMap<Pair<Int, Int>, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int, Int>, Bitmap>?): Boolean {
            if (size > 4) { eldest?.value?.recycle(); return true }
            return false
        }
    }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    override val pageCount get() = uris.size
    override fun pageWidth(index: Int) = if (turns[index] % 2 == 1) infos[index].rotatedH else infos[index].rotatedW
    override fun pageHeight(index: Int) = if (turns[index] % 2 == 1) infos[index].rotatedW else infos[index].rotatedH

    @Synchronized
    override fun render(index: Int, target: Bitmap, matrix: Matrix, clip: RectF?) {
        val dest = clipRect(target, clip) ?: return
        val info = infos[index]
        // Hedefte gereken çözünürlüğü hesapla, fotoğrafı ona yakın boyutta çöz (bellek dostu)
        val values = FloatArray(9).also { matrix.getValues(it) }
        val scale = maxOf(
            Math.hypot(values[0].toDouble(), values[3].toDouble()),
            Math.hypot(values[1].toDouble(), values[4].toDouble())
        ).toFloat()
        var sample = 1
        while (scale * sample * 2 <= 1f) sample *= 2

        val bmp = cache.getOrPut(index to sample) {
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uris[index]).use { BitmapFactory.decodeStream(it, null, opts) }
                ?: error("Fotoğraf açılamadı")
        }
        val m = Matrix()
        m.setScale(info.width.toFloat() / bmp.width, info.height.toFloat() / bmp.height)
        m.postConcat(info.exif)
        // Kullanıcının ek döndürmesi (EXIF'e göre düzeltilmiş fotoğrafın üzerine)
        when (turns[index]) {
            1 -> { m.postRotate(90f); m.postTranslate(info.rotatedH, 0f) }
            2 -> { m.postRotate(180f); m.postTranslate(info.rotatedW, info.rotatedH) }
            3 -> { m.postRotate(270f); m.postTranslate(0f, info.rotatedW) }
        }
        m.postConcat(matrix)
        val canvas = Canvas(target)
        canvas.clipRect(dest)
        canvas.drawBitmap(bmp, m, paint)
    }

    private fun readInfo(uri: Uri): Info {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) }
        val w = opts.outWidth; val h = opts.outHeight
        if (w <= 0 || h <= 0) error("Desteklenmeyen fotoğraf biçimi")
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri).use { ExifInterface(it!!) }
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        val swap: Boolean
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> { m.setRotate(90f); m.postTranslate(h.toFloat(), 0f); swap = true }
            ExifInterface.ORIENTATION_ROTATE_180 -> { m.setRotate(180f); m.postTranslate(w.toFloat(), h.toFloat()); swap = false }
            ExifInterface.ORIENTATION_ROTATE_270 -> { m.setRotate(270f); m.postTranslate(0f, w.toFloat()); swap = true }
            // Aynalı yönlendirmeler (bazı ön kameralar ve düzenleyiciler bunları yazar)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> { m.setScale(-1f, 1f); m.postTranslate(w.toFloat(), 0f); swap = false }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> { m.setScale(1f, -1f); m.postTranslate(0f, h.toFloat()); swap = false }
            // (x, y) → (y, x)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.setRotate(90f); m.postScale(-1f, 1f); swap = true }
            // (x, y) → (h - y, w - x)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.setRotate(270f); m.postScale(-1f, 1f); m.postTranslate(h.toFloat(), w.toFloat()); swap = true }
            else -> swap = false
        }
        return Info(w, h, m, if (swap) h.toFloat() else w.toFloat(), if (swap) w.toFloat() else h.toFloat())
    }

    @Synchronized
    override fun close() { cache.values.forEach { it.recycle() }; cache.clear() }
}

/** Renk çubukları ve yazılardan oluşan tek sayfalık test sayfası (A4 oranında). */
class TestPageSource : PageSource {
    override val pageCount = 1
    override fun pageWidth(index: Int) = 595f
    override fun pageHeight(index: Int) = 842f

    override fun render(index: Int, target: Bitmap, matrix: Matrix, clip: RectF?) {
        val c = Canvas(target)
        c.clipRect(clipRect(target, clip) ?: return)
        c.concat(matrix)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.BLACK
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        p.textSize = 34f
        c.drawText("Kolay Baskı", 48f, 90f, p)
        p.typeface = Typeface.DEFAULT
        p.textSize = 16f
        c.drawText("Test sayfası — bu sayfayı görüyorsan bağlantı çalışıyor.", 48f, 120f, p)

        val colors = intArrayOf(Color.CYAN, Color.MAGENTA, Color.YELLOW, Color.BLACK, Color.RED, Color.GREEN, Color.BLUE)
        val names = listOf("Camgöbeği", "Macenta", "Sarı", "Siyah", "Kırmızı", "Yeşil", "Mavi")
        colors.forEachIndexed { i, col ->
            p.color = col
            c.drawRect(48f + i * 72f, 160f, 48f + i * 72f + 64f, 260f, p)
            p.color = Color.DKGRAY; p.textSize = 11f
            c.drawText(names[i], 48f + i * 72f, 278f, p)
        }
        p.shader = LinearGradient(48f, 0f, 547f, 0f, Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP)
        c.drawRect(48f, 310f, 547f, 360f, p)
        p.shader = LinearGradient(48f, 0f, 547f, 0f,
            intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED), null, Shader.TileMode.CLAMP)
        c.drawRect(48f, 380f, 547f, 430f, p)
        p.shader = null
        p.color = Color.BLACK; p.strokeWidth = 0.5f
        for (i in 0..40) c.drawLine(48f + i * 12f, 460f, 48f + i * 12f, 560f, p)
        p.textSize = 12f
        c.drawText("İnce çizgiler düz ve kesintisiz görünmeli. Bantlanma varsa yazıcıdan kafa temizliği yapın.", 48f, 590f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1f
        c.drawRect(2f, 2f, 593f, 840f, p)
    }

    override fun close() {}
}

/**
 * Mürekkep tazeleme sayfası: her renkten (camgöbeği, macenta, sarı, siyah) tam genişlikte düz
 * şeritler basar. Tüm nozulları çalıştırdığı için hafif tıkanıklıkları açabilir; pompalı kafa
 * temizliğinden daha az mürekkep harcar.
 */
class CleaningPageSource : PageSource {
    override val pageCount = 1
    override fun pageWidth(index: Int) = 595f
    override fun pageHeight(index: Int) = 842f

    override fun render(index: Int, target: Bitmap, matrix: Matrix, clip: RectF?) {
        val c = Canvas(target)
        c.clipRect(clipRect(target, clip) ?: return)
        c.concat(matrix)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.BLACK; p.textSize = 22f
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        c.drawText("Mürekkep tazeleme sayfası", 0f, 30f, p)
        p.typeface = Typeface.DEFAULT; p.textSize = 12f
        c.drawText("Şeritlerde beyaz çizgi ya da boşluk kalmadıysa nozullar açık demektir.", 0f, 50f, p)
        val bands = intArrayOf(Color.CYAN, Color.MAGENTA, Color.YELLOW, Color.BLACK)
        val names = listOf("Camgöbeği", "Macenta", "Sarı", "Siyah")
        var y = 70f
        for (i in bands.indices) {
            p.color = Color.DKGRAY; p.textSize = 11f
            c.drawText(names[i], 0f, y + 12f, p)
            p.color = bands[i]
            c.drawRect(0f, y + 18f, 595f, y + 18f + 70f, p)
            y += 100f
        }
    }

    override fun close() {}
}

/**
 * Çift taraflı ayar denemesi: 4 sayfa (2 kağıt). Ön yüzlerde "1" ve "3", arka yüzlerde "2" ve "4"
 * büyük yazılır; hepsinde yukarıyı gösteren ok vardır. Kullanıcı arkaların doğru kağıda ve doğru
 * yönde basılıp basılmadığına bakar.
 */
class DuplexTestSource : PageSource {
    override val pageCount = 4
    override fun pageWidth(index: Int) = 595f
    override fun pageHeight(index: Int) = 842f

    override fun render(index: Int, target: Bitmap, matrix: Matrix, clip: RectF?) {
        val c = Canvas(target)
        c.clipRect(clipRect(target, clip) ?: return)
        c.concat(matrix)
        val front = index % 2 == 0
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.BLACK
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        p.textAlign = Paint.Align.CENTER
        // yukarı ok
        val path = android.graphics.Path().apply {
            moveTo(297f, 60f); lineTo(380f, 170f); lineTo(330f, 170f); lineTo(330f, 300f)
            lineTo(264f, 300f); lineTo(264f, 170f); lineTo(214f, 170f); close()
        }
        c.drawPath(path, p)
        p.textSize = 34f
        c.drawText("ÜST", 297f, 340f, p)
        p.textSize = 260f
        c.drawText("${index + 1}", 297f, 620f, p)
        p.textSize = 40f
        c.drawText(if (front) "ÖN YÜZ" else "ARKA YÜZ", 297f, 700f, p)
        p.typeface = Typeface.DEFAULT; p.textSize = 14f
        c.drawText(if (front) "Bu kağıdın arkasında ${index + 2} yazmalı" else "Bu kağıdın önünde ${index} yazmalı", 297f, 740f, p)
    }

    override fun close() {}
}

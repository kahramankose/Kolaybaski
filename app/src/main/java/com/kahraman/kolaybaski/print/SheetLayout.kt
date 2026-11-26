package com.kahraman.kolaybaski.print

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import com.kahraman.kolaybaski.printer.JobSettings
import com.kahraman.kolaybaski.printer.L110
import com.kahraman.kolaybaski.printer.ScaleMode
import com.kahraman.kolaybaski.render.PageSource

/** Elle çift taraflı baskının hangi aşaması */
enum class DuplexPhase { NONE, FRONT, BACK }

/**
 * Kağıtlardan oluşan sanal belge: her "sayfası" bir kağıdın basılabilir alanıdır ve üzerine
 * belgenin 1, 2 ya da 4 sayfası yerleştirilir. Ölçek (sığdır/doldur/gerçek boyut) burada uygulanır.
 *
 * @param sheets her kağıt için iç belgenin sayfa numaraları; null = boş kağıt (çift taraflıda dolgu)
 * @param rotated 180° döndürülecek kağıtlar (arka yüz baş aşağı çıkıyorsa)
 */
class SheetSource(
    private val inner: PageSource,
    private val sheets: List<List<Int>?>,
    private val settings: JobSettings,
    private val rotated: Set<Int> = emptySet(),
    /** false ise "Gerçek boyut" yerine "Sığdır" kullanılır (fotoğraflarda birim nokta değil piksel) */
    allowActual: Boolean = true,
) : PageSource {

    private val area = L110.printableArea(settings.paper, settings.quality)
    private val w = area.widthPt.toFloat()
    private val h = area.heightPt.toFloat()
    private val cells = SheetComposer.cells(settings.pagesPerSheet, w, h)
    private val scale = when {
        settings.scale != ScaleMode.ACTUAL -> settings.scale
        allowActual && settings.pagesPerSheet == 1 -> ScaleMode.ACTUAL
        else -> ScaleMode.FIT
    }

    override val pageCount get() = sheets.size
    override fun pageWidth(index: Int) = w
    override fun pageHeight(index: Int) = h

    override fun render(index: Int, target: Bitmap, matrix: Matrix, clip: RectF?) {
        val pages = sheets[index] ?: return
        val sheetM = Matrix()
        if (index in rotated) sheetM.setRotate(180f, w / 2f, h / 2f)
        sheetM.postConcat(matrix)
        for ((slot, page) in pages.withIndex()) {
            val cell = cells[slot]
            val m = PrintLayout.fitMatrix(
                inner.pageWidth(page), inner.pageHeight(page), cell.width(), cell.height(),
                settings.autoRotate, scale, settings.fillAlign,
            )
            m.postTranslate(cell.left, cell.top)
            m.postConcat(sheetM)
            val cellClip = RectF(cell).also { sheetM.mapRect(it) }
            if (clip != null && !cellClip.intersect(clip)) continue
            inner.render(page, target, m, cellClip)
        }
    }

    /** İç belge çağıranındır; onu kapatmaz. */
    override fun close() {}
}

object SheetComposer {
    /** Kağıt hücreleri arasındaki boşluk (pt) */
    private const val GAP = 8f

    /**
     * Bir kağıttaki hücreler, okuma sırasıyla.
     *  - 2 sayfa: üst ve alt yarı (dikey sayfalar yan yatırılarak sığdırılır; kağıt yan çevrilince
     *    soldaki 1., sağdaki 2. sayfa olur)
     *  - 4 sayfa: 2×2, soldan sağa, yukarıdan aşağı
     */
    fun cells(n: Int, w: Float, h: Float): List<RectF> = when (n) {
        2 -> {
            val ch = (h - GAP) / 2
            listOf(RectF(0f, 0f, w, ch), RectF(0f, ch + GAP, w, h))
        }
        4 -> {
            val cw = (w - GAP) / 2
            val ch = (h - GAP) / 2
            listOf(
                RectF(0f, 0f, cw, ch), RectF(cw + GAP, 0f, w, ch),
                RectF(0f, ch + GAP, cw, h), RectF(cw + GAP, ch + GAP, w, h),
            )
        }
        else -> listOf(RectF(0f, 0f, w, h))
    }

    /** Seçili sayfaları kağıtlara böler (kopyalar hariç). */
    fun group(pages: List<Int>, perSheet: Int): List<List<Int>> =
        pages.chunked(perSheet.coerceIn(1, 4))

    /** Bir kopya için gereken kağıt sayısı (çift taraflıda yaprak sayısı). */
    fun paperCount(pageCount: Int, settings: JobSettings): Int {
        val sides = (pageCount + settings.pagesPerSheet - 1) / settings.pagesPerSheet
        return if (settings.duplex) (sides + 1) / 2 else sides
    }

    data class Plan(val sheets: List<List<Int>?>, val rotated: Set<Int>)

    /**
     * Basılacak kağıt yüzlerinin sırası.
     *  - NONE: tüm yüzler, kopyalar arka arkaya (harmanlanmış)
     *  - FRONT: her yaprağın ön yüzü (1., 3., 5. … yüzler)
     *  - BACK: arka yüzler (2., 4. …; tek sayıda yüzde son arka boş kağıt olarak çıkar ki
     *    sıra kaymasın). [reverseBacks] ile ters sırada, [rotateBacks] ile 180° döndürülmüş.
     */
    fun plan(
        pages: List<Int>, settings: JobSettings, phase: DuplexPhase,
        reverseBacks: Boolean = false, rotateBacks: Boolean = false,
    ): Plan {
        val one: List<List<Int>?> = group(pages, settings.pagesPerSheet).let { g ->
            if (phase != DuplexPhase.NONE && g.size % 2 == 1) g + listOf<List<Int>?>(null) else g
        }
        val all = (1..settings.copies.coerceAtLeast(1)).flatMap { one }
        return when (phase) {
            DuplexPhase.NONE -> Plan(all, emptySet())
            DuplexPhase.FRONT -> Plan(all.filterIndexed { i, _ -> i % 2 == 0 }, emptySet())
            DuplexPhase.BACK -> {
                val backs = all.filterIndexed { i, _ -> i % 2 == 1 }.let { if (reverseBacks) it.reversed() else it }
                Plan(backs, if (rotateBacks) backs.indices.toSet() else emptySet())
            }
        }
    }

    /** Kağıt kaynağını kurar; motor bunu kopya=1 ve tüm sayfalarla basar. */
    fun compose(
        source: PageSource, pages: List<Int>, settings: JobSettings, phase: DuplexPhase,
        reverseBacks: Boolean, rotateBacks: Boolean, allowActual: Boolean,
    ): SheetSource {
        val p = plan(pages, settings, phase, reverseBacks, rotateBacks)
        return SheetSource(source, p.sheets, settings, p.rotated, allowActual)
    }
}

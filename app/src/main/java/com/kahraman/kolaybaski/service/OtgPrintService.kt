package com.kahraman.kolaybaski.service

import android.os.Handler
import android.os.Looper
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import com.kahraman.kolaybaski.printer.JobSettings
import com.kahraman.kolaybaski.printer.PaperSize
import com.kahraman.kolaybaski.printer.PrintQuality
import com.kahraman.kolaybaski.printer.SettingsStore
import com.kahraman.kolaybaski.print.PrintRunner
import com.kahraman.kolaybaski.render.PdfPageSource
import com.kahraman.kolaybaski.print.DocumentSpec
import com.kahraman.kolaybaski.print.PrintQueue
import com.kahraman.kolaybaski.print.PrintRequest
import java.io.File
import com.kahraman.kolaybaski.net.ConnectionMode
import java.util.Collections
import kotlin.concurrent.thread

/**
 * Android'in yazdırma sistemine bağlanır: herhangi bir uygulamada (Galeri, Chrome, Drive...)
 * "Yazdır" dediğinde OTG yazıcı listede görünür.
 */
class OtgPrintService : PrintService() {

    private val main = Handler(Looper.getMainLooper())
    private val queueIds: MutableMap<String, Long> = Collections.synchronizedMap(HashMap())
    /** Belge kopyalanırken (kuyruğa girmeden) iptal edilen işler; queueIds kilidiyle korunur. */
    private val cancelledEarly = HashSet<String>()
    private val runner by lazy { PrintRunner(this) }

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession = object : PrinterDiscoverySession() {
        override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) = publish()
        override fun onStopPrinterDiscovery() {}
        override fun onValidatePrinters(printerIds: MutableList<PrinterId>) = publish()
        override fun onStartPrinterStateTracking(printerId: PrinterId) = publish()
        override fun onStopPrinterStateTracking(printerId: PrinterId) {}
        override fun onDestroy() {}

        private fun publish() {
            val id = generatePrinterId(PRINTER_LOCAL_ID)
            val wifi = runner.prefs.mode == ConnectionMode.WIFI
            val device = if (wifi) null else runner.usb.findPrinter()
            val name = when {
                wifi -> "Kolay Baskı köprüsü (Wi-Fi)"
                device != null -> runner.usb.displayName(device)
                else -> "OTG yazıcı"
            }
            // Yazıcı takılı olmasa da iş kabul edilir: sıraya girer, yazıcı takılınca basılır
            val status = PrinterInfo.STATUS_IDLE
            val caps = PrinterCapabilitiesInfo.Builder(id)
                .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
                .addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
                .addMediaSize(PrintAttributes.MediaSize.NA_INDEX_4X6, false)
                .addResolution(PrintAttributes.Resolution(PrintQuality.DRAFT.name, "Taslak (hızlı)", 360, 180), false)
                .addResolution(PrintAttributes.Resolution(PrintQuality.NORMAL.name, "Normal", 360, 360), true)
                .addResolution(PrintAttributes.Resolution(PrintQuality.HIGH.name, "Yüksek (yavaş)", 720, 720), false)
                .setColorModes(
                    PrintAttributes.COLOR_MODE_COLOR or PrintAttributes.COLOR_MODE_MONOCHROME,
                    PrintAttributes.COLOR_MODE_COLOR
                )
                .setMinMargins(PrintAttributes.Margins(125, 125, 125, 125)) // 9 pt ≈ 3.2 mm (mil cinsinden)
                .build()
            val info = PrinterInfo.Builder(id, name, status)
                .setDescription(if (wifi) "Eski telefon üzerinden" else if (device == null) "Bağlı değil · iş sıraya alınır, takınca basılır" else "USB OTG")
                .setCapabilities(caps)
                .build()
            addPrinters(listOf(info))
        }
    }

    override fun onPrintJobQueued(job: PrintJob) {
        if (!job.isQueued) return
        job.start()
        val jobId = job.id.toString()
        val info = job.info
        val attrs = info.attributes
        val settings = JobSettings(
            paper = when (attrs.mediaSize?.id) {
                PrintAttributes.MediaSize.ISO_A5.id -> PaperSize.A5
                PrintAttributes.MediaSize.NA_INDEX_4X6.id -> PaperSize.PHOTO_10x15
                else -> PaperSize.A4
            },
            color = attrs.colorMode != PrintAttributes.COLOR_MODE_MONOCHROME,
            copies = info.copies.coerceAtLeast(1),
            quality = PrintQuality.entries.firstOrNull { it.name == attrs.resolution?.id } ?: PrintQuality.NORMAL,
            unidirectional = SettingsStore.load(this).unidirectional,
        )
        val pfd = job.document.data ?: run { job.fail("Belge okunamadı"); return }
        val title = info.label ?: "Belge"

        // Belgeyi kopyala, sonra ortak kuyruğa ekle: işler sırayla basılır
        thread(name = "otg-print-$jobId") {
            val file = File(cacheDir, "sistem-$jobId.pdf")
            try {
                pfd.use { p -> java.io.FileInputStream(p.fileDescriptor).use { inp -> file.outputStream().use { inp.copyTo(it) } } }
                val count = PdfPageSource(file).use { it.pageCount }
                val pages = selectedPages(info.pages, count)
                val request = PrintRequest(title, DocumentSpec.Pdf(file.absolutePath, deleteAfter = true), pages, settings)
                // Önce kimliği kaydet ki iptal, iş kuyruktayken de çalışsın
                synchronized(queueIds) {
                    // Kopyalama sürerken kullanıcı iptal ettiyse kuyruğa hiç ekleme
                    if (cancelledEarly.remove(jobId)) { file.delete(); return@thread }
                    val e = PrintQueue.enqueue(this, request) { success, wasCancelled, message ->
                        queueIds.remove(jobId)
                        main.post {
                            when {
                                success -> job.complete()
                                wasCancelled -> job.cancel()
                                else -> job.fail(message)
                            }
                        }
                    }
                    queueIds[jobId] = e.id
                }
            } catch (e: Exception) {
                file.delete()
                main.post { job.fail(e.message ?: "Yazdırma hatası") }
            }
        }
    }

    override fun onRequestCancelPrintJob(job: PrintJob) {
        val jobId = job.id.toString()
        val qid = synchronized(queueIds) {
            queueIds[jobId].also { if (it == null) cancelledEarly.add(jobId) }
        }
        if (qid != null) PrintQueue.cancel(qid) else job.cancel()
    }

    private fun selectedPages(ranges: Array<PageRange>?, count: Int): List<Int> {
        if (ranges.isNullOrEmpty() || ranges.any { it == PageRange.ALL_PAGES }) return (0 until count).toList()
        return ranges.flatMap { (it.start..minOf(it.end, count - 1)).toList() }.distinct().sorted()
    }

    companion object { const val PRINTER_LOCAL_ID = "usb-otg-printer" }
}

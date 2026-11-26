package com.kahraman.kolaybaski.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.usb.UsbDevice
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kahraman.kolaybaski.bridge.BridgeService
import com.kahraman.kolaybaski.bridge.BridgeStatus
import com.kahraman.kolaybaski.printer.JobSettings
import com.kahraman.kolaybaski.printer.SettingsStore
import com.kahraman.kolaybaski.printer.CleaningLog
import com.kahraman.kolaybaski.printer.MaintenanceCommand
import com.kahraman.kolaybaski.net.BridgeAddress
import com.kahraman.kolaybaski.net.ConnectionMode
import com.kahraman.kolaybaski.print.PrintLayout
import com.kahraman.kolaybaski.print.PrintRunner
import com.kahraman.kolaybaski.print.DocumentSpec
import com.kahraman.kolaybaski.print.PrintQueue
import com.kahraman.kolaybaski.print.QueueItem
import com.kahraman.kolaybaski.print.PrintRequest
import com.kahraman.kolaybaski.print.DuplexPhase
import com.kahraman.kolaybaski.print.SheetComposer
import com.kahraman.kolaybaski.print.deleteTempFiles
import com.kahraman.kolaybaski.print.PrinterWait
import com.kahraman.kolaybaski.printer.DuplexPrefs
import com.kahraman.kolaybaski.render.ImagePageSource
import com.kahraman.kolaybaski.render.PageSource
import com.kahraman.kolaybaski.render.PdfPageSource
import com.kahraman.kolaybaski.render.TestPageSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PrinterState(val connected: Boolean = false, val name: String = "", val permitted: Boolean = false)

sealed interface BridgeLink {
    data object Idle : BridgeLink
    data object Searching : BridgeLink
    data class Found(val address: BridgeAddress) : BridgeLink
    data object NotFound : BridgeLink
}

data class DocumentState(
    val title: String,
    val pageCount: Int,
    /** Önizlemedeki kağıt yüzü sayısı (sayfaya çoklu sayfa ve sayfa aralığına göre) */
    val sheetCount: Int = pageCount,
    /** Kağıt yüzü numarası → önizleme */
    val previews: Map<Int, Bitmap> = emptyMap(),
    val isPhoto: Boolean = false,
)

/** Elle çift taraflı baskının adımları */
sealed interface DuplexStep {
    /** Ön yüzler basılıyor */
    data class Fronts(val queueId: Long, val calibration: Boolean) : DuplexStep
    /** Ön yüzler bitti; kullanıcı kağıtları çevirip "Arka yüzleri bas"a basacak */
    data class Flip(val calibration: Boolean) : DuplexStep
    /** Arka yüzler basılıyor */
    data class Backs(val queueId: Long, val calibration: Boolean) : DuplexStep
    /** Deneme bitti; kullanıcı sonucu söyleyecek */
    data object Calibrate : DuplexStep
}

data class PrintProgress(
    val title: String, val page: Int, val total: Int, val fraction: Float, val queued: Int,
    /** false = sayfa hazırlanıyor, true = yazıcıya gönderiliyor */
    val sending: Boolean = false,
    val remainingMs: Long? = null,
)

/** Hata kartında gösterilecek çözüm düğmesi */
enum class ErrorFix(val label: String) {
    RETRY("Tekrar dene"),
    REFRESH_PRINTER("Yazıcıyı yeniden ara"),
    GRANT_PERMISSION("İzin ver"),
    SEARCH_BRIDGE("Köprüyü yeniden ara"),
    NOZZLE_CHECK("Nozul kontrolü"),
}

/** Kullanıcı kapatana kadar ekranda kalan hata */
data class AppError(val title: String, val detail: String, val fix: ErrorFix?)

enum class Screen { HOME, BRIDGE, MAINTENANCE }

data class UiState(
    val printer: PrinterState = PrinterState(),
    val mode: ConnectionMode = ConnectionMode.USB,
    val bridgeLink: BridgeLink = BridgeLink.Idle,
    val manualHost: String = "",
    val screen: Screen = Screen.HOME,
    val document: DocumentState? = null,
    val settings: JobSettings = JobSettings(),
    val pageRangeText: String = "",
    val loading: Boolean = false,
    val printing: PrintProgress? = null,
    val printingHidden: Boolean = false,
    val queue: List<QueueItem> = emptyList(),
    /** Son 12 saatteki kafa temizliği sayısı ve aşırı temizlik uyarısı */
    val recentCleanings: Int = 0,
    val cleanWarning: Boolean = false,
    val duplex: DuplexStep? = null,
    val duplexCalibrated: Boolean = false,
    val message: String? = null,
    /** Kapatılana kadar görünen hata kartı */
    val error: AppError? = null,
    /** Ana ekrandaki son belgeler */
    val recent: List<RecentStore.Item> = emptyList(),
    /** null değilse kuyruk yazıcıyı bekliyor ([waitingJob] sırası gelmiş ama basılamayan iş) */
    val printerWait: PrinterWait? = null,
    val waitingJob: QueueItem? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val runner = PrintRunner(app)
    private val _state = MutableStateFlow(
        UiState(
            mode = runner.prefs.mode, manualHost = runner.prefs.manualHost, settings = SettingsStore.load(app),
            duplexCalibrated = DuplexPrefs.isCalibrated(app),
            recent = RecentStore.load(app),
        )
    )
    val state: StateFlow<UiState> = _state

    /** Bu telefon köprü olarak çalışıyorsa durumu. */
    val bridgeStatus: StateFlow<BridgeStatus> = BridgeService.status

    private var source: PageSource? = null
    private var previewJob: Job? = null
    private var searchJob: Job? = null
    private var spec: DocumentSpec? = null
    /** Ön yüzleri basılmış, arka yüzleri bekleyen iş */
    private var pendingBacks: PrintRequest? = null

    init {
        refreshPrinter()
        if (runner.prefs.mode == ConnectionMode.WIFI) searchBridge()
        observePrintJobs()
    }

    fun refreshPrinter() {
        val dev: UsbDevice? = runner.usb.findPrinter()
        _state.update {
            it.copy(
                printer = if (dev == null) PrinterState()
                else PrinterState(true, runner.usb.displayName(dev), runner.usb.hasPermission(dev))
            )
        }
        // Yazıcı takıldıysa / izin verildiyse bekleyen kuyruk hemen başlasın
        PrintQueue.printerChanged()
    }

    /** Yazıcı takılı ama izin verilmemişse Android'in izin penceresini açar. */
    fun requestUsbPermission() {
        viewModelScope.launch {
            val dev = runner.usb.findPrinter()
            if (dev == null) { refreshPrinter(); return@launch }
            if (runner.usb.requestPermission(dev)) dismissError()
            else showError("Yazıcıya erişim izni verilmedi.")
            refreshPrinter()
        }
    }

    // ---------- hata kartı ----------

    /** Hata metnini başlık + açıklama + çözüm düğmesine çevirip kartta gösterir. */
    private fun showError(text: String) {
        val t = text.lowercase()
        val err = when {
            "izin" in t -> AppError("Yazıcı izni yok", text, ErrorFix.GRANT_PERMISSION)
            "köprü" in t -> AppError("Köprüye ulaşılamadı", text, ErrorFix.SEARCH_BRIDGE)
            "bulunamadı" in t || "bağlı değil" in t || "bağlanılamadı" in t ->
                AppError(
                    "Yazıcı bulunamadı",
                    if ("yazıcı bulunamadı" in t) "Yazıcı açık mı, OTG adaptörü ve kablo takılı mı? Takınca kart kendiliğinden güncellenir."
                    else text,
                    ErrorFix.REFRESH_PRINTER,
                )
            "veri almıyor" in t -> AppError(
                "Yazıcı yanıt vermiyor",
                "$text\nKağıt bitmiş ya da sıkışmış olabilir; yazıcının ışığı yanıp sönüyorsa kağıdı düzeltip düğmeye bas.",
                ErrorFix.RETRY,
            )
            "belge" in t || "açılamadı" in t || "fotoğraf" in t -> AppError("Belge açılamadı", text, null)
            else -> AppError("Yazdırma başarısız", text, ErrorFix.RETRY)
        }
        _state.update { it.copy(error = err) }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    /** Hata kartındaki çözüm düğmesi */
    fun applyFix(fix: ErrorFix) {
        dismissError()
        when (fix) {
            ErrorFix.RETRY -> if (source != null) print() else _state.update { it.copy(message = "Belgeyi açıp yeniden yazdır.") }
            ErrorFix.REFRESH_PRINTER -> {
                refreshPrinter()
                if (!_state.value.printer.connected) _state.update { it.copy(message = "Yazıcı hâlâ görünmüyor.") }
            }
            ErrorFix.GRANT_PERMISSION -> requestUsbPermission()
            ErrorFix.SEARCH_BRIDGE -> searchBridge()
            ErrorFix.NOZZLE_CHECK -> openMaintenance()
        }
    }

    // ---------- bağlantı ----------

    fun setMode(mode: ConnectionMode) {
        runner.prefs.mode = mode
        _state.update { it.copy(mode = mode) }
        if (mode == ConnectionMode.WIFI) searchBridge() else refreshPrinter()
    }

    fun searchBridge() {
        searchJob?.cancel()
        _state.update { it.copy(bridgeLink = BridgeLink.Searching) }
        searchJob = viewModelScope.launch {
            val addr = runner.locateBridge()
            _state.update { it.copy(bridgeLink = if (addr != null) BridgeLink.Found(addr) else BridgeLink.NotFound) }
        }
    }

    fun setManualHost(host: String) {
        runner.prefs.manualHost = host
        _state.update { it.copy(manualHost = host.trim()) }
        searchBridge()
    }

    // ---------- köprü (bu telefon yazıcıya bağlı) ----------

    fun openBridgeScreen() = _state.update { it.copy(screen = Screen.BRIDGE) }
    fun closeBridgeScreen() = _state.update { it.copy(screen = Screen.HOME) }

    fun startBridge() {
        viewModelScope.launch {
            val dev = runner.usb.findPrinter()
            if (dev != null && !runner.usb.requestPermission(dev)) {
                _state.update { it.copy(message = "Yazıcı izni verilmedi; köprü yazdıramaz.") }
                return@launch
            }
            if (dev == null) {
                _state.update { it.copy(message = "Köprü açıldı ama yazıcı bağlı değil. OTG ile tak.") }
            }
            refreshPrinter()
            BridgeService.start(getApplication())
        }
    }

    fun stopBridge() = BridgeService.stop(getApplication())

    // ---------- yazıcı bakımı ----------

    fun openMaintenance() = _state.update {
        it.copy(screen = Screen.MAINTENANCE, recentCleanings = CleaningLog.recentCount(getApplication<Application>()))
    }
    fun closeMaintenance() = _state.update { it.copy(screen = Screen.HOME, cleanWarning = false) }

    fun nozzleCheck() = enqueueMaintenance(
        PrintRequest("Nozul kontrolü", DocumentSpec.Maintenance(MaintenanceCommand.NOZZLE_CHECK), listOf(0), JobSettings(),
            doneMessage = "Nozul kontrol deseni basılıyor. Kesik ya da eksik çizgi var mı bak.")
    )

    /** [force]: art arda çok temizlik uyarısına rağmen devam et */
    fun headClean(force: Boolean = false) {
        val app = getApplication<Application>()
        if (!force && CleaningLog.recentCount(app) >= CleaningLog.LIMIT) {
            _state.update { it.copy(cleanWarning = true) }
            return
        }
        _state.update { it.copy(cleanWarning = false) }
        enqueueMaintenance(
            PrintRequest("Kafa temizliği", DocumentSpec.Maintenance(MaintenanceCommand.HEAD_CLEAN), listOf(0), JobSettings(),
                doneMessage = "Kafa temizliği başladı. Yazıcının ışığı yanıp sönmeyi bırakana kadar (1–2 dk) bekle, sonra nozul kontrolü yap.")
        ) { id -> cleanJobId = id }   // sayaç iş başarıyla bitince artar (observePrintJobs)
    }

    /** Kuyruktaki kafa temizliği işi; yalnızca başarılı biterse sayılır. */
    private var cleanJobId: Long? = null

    fun dismissCleanWarning() = _state.update { it.copy(cleanWarning = false) }

    fun printCleaningPage() = enqueueMaintenance(
        PrintRequest("Mürekkep tazeleme sayfası", DocumentSpec.CleaningPage, listOf(0),
            JobSettings(paper = _state.value.settings.paper, color = true))
    )

    /** Bağlantıyı hazırlar (USB izni / köprü adresi) ve işi kuyruğa ekler. */
    private fun enqueueMaintenance(request: PrintRequest, onQueued: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val conn = prepareConnection() ?: return@launch
            val e = PrintQueue.enqueue(getApplication(), request.copy(bridge = conn.bridge))
            onQueued(e.id)
            queuedMessage(e, conn)?.let { m -> _state.update { it.copy(message = m) } }
        }
    }

    /**
     * [waitsFor]: USB modunda yazıcı hazır değil; iş yine de sıraya girer ve yazıcı
     * takılınca / izin verilince kendiliğinden basılır.
     */
    private class Conn(val bridge: BridgeAddress?, val waitsFor: PrinterWait? = null)

    /** Sıraya ekleme sonrası kullanıcıya gösterilecek kısa bilgi (gerekmiyorsa null) */
    private fun queuedMessage(e: PrintQueue.Enqueued, conn: Conn): String? = when {
        conn.waitsFor == PrinterWait.NOT_CONNECTED ->
            "Yazıcı bağlı değil — iş sıraya alındı. Yazıcıyı OTG ile takınca kendiliğinden basılacak."
        conn.waitsFor == PrinterWait.NO_PERMISSION ->
            "İş sıraya alındı. Yazıcı kartındaki \"İzin ver\"e dokununca basılacak."
        e.position > 0 -> "Sıraya eklendi — önünde ${e.position} iş var."
        else -> null
    }

    /**
     * USB izni alır ya da köprüyü bulur. Wi-Fi'de köprü yoksa hata gösterip null döner;
     * USB'de yazıcı takılı değilse ya da izin yoksa işi bekletmek üzere yine bağlantı döner.
     */
    private suspend fun prepareConnection(): Conn? {
        if (runner.prefs.mode == ConnectionMode.WIFI) {
            var bridge = (_state.value.bridgeLink as? BridgeLink.Found)?.address
            if (bridge == null) {
                _state.update { it.copy(bridgeLink = BridgeLink.Searching) }
                bridge = runner.locateBridge()
                _state.update { it.copy(bridgeLink = bridge?.let { b -> BridgeLink.Found(b) } ?: BridgeLink.NotFound) }
            }
            if (bridge == null) {
                showError("Köprü telefon bulunamadı. Köprüyü açıp aynı Wi-Fi'ye bağlayın.")
                return null
            }
            dismissError()
            return Conn(bridge)
        }
        dismissError()
        val dev = runner.usb.findPrinter()
        if (dev == null) {
            // Hata değil: iş sırada bekler, yazıcı takılınca basılır
            refreshPrinter()
            return Conn(null, PrinterWait.NOT_CONNECTED)
        }
        if (!runner.usb.requestPermission(dev)) {
            refreshPrinter()
            return Conn(null, PrinterWait.NO_PERMISSION)
        }
        refreshPrinter()
        return Conn(null)
    }

    // ---------- elle çift taraflı ----------

    /** Çift taraflı ayar denemesi: 2 kağıt, ön yüzde 1 ve 3, arkada 2 ve 4. */
    fun startDuplexCalibration() {
        if (_state.value.duplex != null) return
        val settings = JobSettings(
            paper = _state.value.settings.paper, color = false, quality = com.kahraman.kolaybaski.printer.PrintQuality.DRAFT,
            duplex = true, autoRotate = false,
        )
        startDuplex(PrintRequest("Çift taraflı deneme", DocumentSpec.DuplexTest, (0 until 4).toList(), settings), calibration = true)
    }

    private fun startDuplex(request: PrintRequest, calibration: Boolean) {
        viewModelScope.launch {
            val conn = prepareConnection() ?: return@launch
            val jobSpec = copyForQueue(request.document) ?: return@launch
            // Ön yüz işi kopyayı silmez; arka yüzler de aynı kopyayı kullanır ve sonunda siler
            val frontSpec = when (jobSpec) {
                is DocumentSpec.Pdf -> jobSpec.copy(deleteAfter = false)
                is DocumentSpec.Images -> jobSpec.copy(deleteAfter = false)
                else -> jobSpec
            }
            val front = request.copy(
                document = frontSpec,
                bridge = conn.bridge, duplexPhase = DuplexPhase.FRONT,
                title = request.title + " (ön yüzler)", doneMessage = "Ön yüzler gönderildi.",
            )
            pendingBacks = request.copy(
                document = jobSpec, bridge = conn.bridge, duplexPhase = DuplexPhase.BACK,
                title = request.title + " (arka yüzler)",
            )
            val e = PrintQueue.enqueue(getApplication(), front)
            _state.update {
                it.copy(
                    duplex = DuplexStep.Fronts(e.id, calibration),
                    printingHidden = false,
                    message = queuedMessage(e, conn) ?: it.message,
                )
            }
        }
    }

    /** Kullanıcı kağıtları çevirip tepsiye koydu */
    fun printBacks() {
        val step = _state.value.duplex as? DuplexStep.Flip ?: return
        val req = pendingBacks ?: run { _state.update { it.copy(duplex = null) }; return }
        pendingBacks = null
        val e = PrintQueue.enqueue(getApplication(), req)
        _state.update { it.copy(duplex = DuplexStep.Backs(e.id, step.calibration), printingHidden = false) }
    }

    fun abandonDuplex() {
        pendingBacks?.document?.deleteTempFiles()
        pendingBacks = null
        _state.update { it.copy(duplex = null) }
    }

    /**
     * Deneme sonucu. [orderOk]: 1'in arkasında 2 var mı; [uprightOk]: kağıt yan kenarından
     * çevrilince arka yüzdeki ok da yukarıyı gösteriyor mu.
     */
    fun finishCalibration(orderOk: Boolean, uprightOk: Boolean) {
        val app = getApplication<Application>()
        val reverse = DuplexPrefs.reverseBacks(app).let { if (orderOk) it else !it }
        val rotate = DuplexPrefs.rotateBacks(app).let { if (uprightOk) it else !it }
        DuplexPrefs.save(app, reverse, rotate)
        _state.update {
            it.copy(
                duplex = null, duplexCalibrated = true,
                message = if (orderOk && uprightOk) "Ayar tamam — çift taraflı baskı hazır."
                else "Ayar düzeltildi. İstersen denemeyi bir kez daha yap.",
            )
        }
    }

    // ---------- belge açma ----------

    /**
     * [fromPicker]: dosya seçiciyle açıldıysa kalıcı okuma izni alınır ve "Son belgeler"e eklenir.
     * Paylaşımla gelenlerin izni kalıcı yapılamaz; onlar listeye girmez.
     */
    fun openPdf(uri: Uri, fromPicker: Boolean = false) {
        val name = nameOf(uri) ?: "Belge.pdf"
        load(name, onOpened = {
            if (fromPicker) {
                val app = getApplication<Application>()
                val persisted = runCatching {
                    app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }.isSuccess
                if (persisted) {
                    RecentStore.add(app, RecentStore.Item(uri.toString(), name))
                    _state.update { it.copy(recent = RecentStore.load(app)) }
                }
            }
        }) { openPdfSource(uri) }
    }

    /** "Son belgeler"den aç; erişim kalmadıysa listeden çıkar. */
    fun openRecent(item: RecentStore.Item) {
        val app = getApplication<Application>()
        val uri = Uri.parse(item.uri)
        load(item.name, onOpened = {
            RecentStore.add(app, item)                      // en üste taşı
            _state.update { it.copy(recent = RecentStore.load(app)) }
        }, onFailed = {
            RecentStore.remove(app, item.uri)
            _state.update { it.copy(recent = RecentStore.load(app)) }
        }) { openPdfSource(uri) }
    }

    fun removeRecent(item: RecentStore.Item) {
        val app = getApplication<Application>()
        RecentStore.remove(app, item.uri)
        runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(item.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        _state.update { it.copy(recent = RecentStore.load(app)) }
    }

    private fun openPdfSource(uri: Uri): Pair<PageSource, DocumentSpec> = run {
        // Her açılışta yeni dosya: açık PdfRenderer'ın okuduğu dosyanın üzerine yazılmasın
        // (eskiden hep "current.pdf" kullanılıyordu; önizleme çizilirken kırpılan dosya çökme yapabiliyordu).
        val file = File(getApplication<Application>().cacheDir, "acik-${System.nanoTime()}.pdf")
        try {
            getApplication<Application>().contentResolver.openInputStream(uri)!!.use { inp ->
                file.outputStream().use { inp.copyTo(it) }
            }
            PdfPageSource(file) to DocumentSpec.Pdf(file.absolutePath, deleteAfter = true)
        } catch (e: Exception) {
            file.delete(); throw e
        }
    }

    fun openImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val title = if (uris.size == 1) nameOf(uris[0]) ?: "Fotoğraf" else "${uris.size} fotoğraf"
        load(title) { ImagePageSource(getApplication(), uris) to DocumentSpec.Images(uris) }
    }

    fun openTestPage() = load("Test sayfası") { TestPageSource() to DocumentSpec.TestPage }

    /** [factory] kaynağı ve tarifini birlikte döndürür; [spec] yalnızca açma başarılıysa değişir. */
    private fun load(
        title: String,
        onOpened: () -> Unit = {},
        onFailed: () -> Unit = {},
        factory: () -> Pair<PageSource, DocumentSpec>,
    ) {
        _state.update { it.copy(loading = true, screen = Screen.HOME) }
        viewModelScope.launch {
            try {
                val (src, newSpec) = withContext(Dispatchers.IO) { factory() }
                onOpened()
                previewJob?.cancel()
                source?.close()
                spec?.deleteTempFiles()           // önceki belgenin açık kopyası
                source = src
                spec = newSpec
                _state.update {
                    it.copy(
                        loading = false, pageRangeText = "",
                        document = DocumentState(title, src.pageCount, isPhoto = newSpec is DocumentSpec.Images),
                    )
                }
                renderPreviews()
            } catch (e: Exception) {
                _state.update { it.copy(loading = false) }
                onFailed()
                showError("Açılamadı: ${e.message ?: "bilinmeyen hata"}")
            }
        }
    }

    fun closeDocument() {
        previewJob?.cancel()
        source?.close(); source = null
        spec?.deleteTempFiles(); spec = null
        _state.update { it.copy(document = null) }
    }

    /** Ayar değişince önizlemeler yeniden çizilir (kağıt boyu / renk / döndürme görünür). */
    private fun renderPreviews(delayMs: Long = 0) {
        val src = source ?: return
        val settings = _state.value.settings.copy(copies = 1)
        val pages = selectedPages() ?: return          // geçersiz aralıkta eski önizleme kalır
        // Önizleme kağıt yüzlerini gösterir (sayfaya çoklu sayfa + ölçek uygulanmış)
        val sheets = SheetComposer.compose(src, pages, settings, DuplexPhase.NONE, false, false,
            allowActual = spec !is DocumentSpec.Images)
        previewJob?.cancel()
        _state.update { s -> s.copy(document = s.document?.copy(sheetCount = sheets.pageCount, previews = emptyMap())) }
        previewJob = viewModelScope.launch(Dispatchers.Default) {
            if (delayMs > 0) delay(delayMs)
            for (i in 0 until minOf(sheets.pageCount, PREVIEW_LIMIT)) {
                val bmp = runCatching { PrintLayout.renderPreview(sheets, i, settings, 520) }.getOrNull() ?: continue
                _state.update { s ->
                    val doc = s.document ?: return@update s
                    s.copy(document = doc.copy(previews = doc.previews + (i to bmp)))
                }
            }
        }
    }

    // ---------- ayarlar ----------

    fun updateSettings(transform: (JobSettings) -> JobSettings) {
        val old = _state.value.settings
        val new = transform(old)
        _state.update { it.copy(settings = new) }
        SettingsStore.save(getApplication(), new)
        if (new.paper != old.paper || new.color != old.color || new.autoRotate != old.autoRotate ||
            new.scale != old.scale || new.pagesPerSheet != old.pagesPerSheet || new.fillAlign != old.fillAlign
        ) renderPreviews()
    }

    /** Önizlemedeki kağıt yüzünün fotoğrafını 90° döndürür (yalnızca kağıda 1 fotoğrafta). */
    fun rotatePhoto(sheetIndex: Int) {
        val img = source as? ImagePageSource ?: return
        val docSpec = spec as? DocumentSpec.Images ?: return
        if (_state.value.settings.pagesPerSheet != 1) return
        val page = selectedPages()?.getOrNull(sheetIndex) ?: return
        val turns = MutableList(docSpec.uris.size) { docSpec.turns.getOrNull(it) ?: 0 }
        turns[page] = (turns[page] + 1) % 4
        img.setTurns(page, turns[page])
        spec = docSpec.copy(turns = turns)
        renderPreviews()
    }

    fun setPageRange(text: String) {
        _state.update { it.copy(pageRangeText = text) }
        renderPreviews(delayMs = 400)
    }

    /** Toplam kullanılacak kağıt (yaprak) sayısı; aralık geçersizse 0 */
    fun paperCount(): Int {
        val pages = selectedPages() ?: return 0
        val s = _state.value.settings
        return SheetComposer.paperCount(pages.size, s) * s.copies
    }

    fun selectedPages(): List<Int>? {
        val count = _state.value.document?.pageCount ?: return null
        return PageRangeParser.parse(_state.value.pageRangeText, count)
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    // ---------- yazdırma ----------

    fun print() {
        if (source == null) return
        val docSpec = spec ?: return
        val pages = selectedPages()
        if (pages.isNullOrEmpty()) {
            _state.update { it.copy(message = "Sayfa aralığı geçersiz. Örnek: 1-3, 5") }
            return
        }
        val title = _state.value.document?.title ?: "Belge"
        val settings = _state.value.settings
        if (settings.duplex) {
            if (_state.value.duplex != null) {
                _state.update { it.copy(message = "Önce süren çift taraflı baskıyı bitir.") }
                return
            }
            startDuplex(PrintRequest(title, docSpec, pages, settings), calibration = false)
            return
        }
        viewModelScope.launch {
            val conn = prepareConnection() ?: return@launch
            // Servis belgenin kendi kopyasıyla çalışır; ekranda başka belge açılsa da baskı etkilenmez
            val jobSpec = copyForQueue(docSpec) ?: return@launch
            val wasBusy = PrintQueue.state.value.busy
            val e = PrintQueue.enqueue(getApplication(), PrintRequest(title, jobSpec, pages, settings, conn.bridge))
            val info = queuedMessage(e, conn)
            if (info != null) {
                _state.update { it.copy(message = info) }
            } else if (!wasBusy) {
                _state.update { it.copy(printingHidden = false) }
            }
        }
    }

    /** Kuyruk kopyasını hazırlar; olmazsa mesaj gösterip null döner (eskiden hata uygulamayı çökertirdi). */
    private suspend fun copyForQueue(docSpec: DocumentSpec): DocumentSpec? =
        try {
            withContext(Dispatchers.IO) { privateCopy(docSpec) }
        } catch (e: Exception) {
            showError("Belge hazırlanamadı: ${e.message ?: "bilinmeyen hata"}")
            null
        }

    /**
     * Ekrandaki belgenin kuyruk için ayrı kopyası. Fotoğraflar da kopyalanır: paylaşılan/seçilen
     * fotoğrafların okuma izni ekrana bağlıdır, uygulama kapatılınca sıradaki iş onları açamayabilir.
     */
    private fun privateCopy(docSpec: DocumentSpec): DocumentSpec = when (docSpec) {
        is DocumentSpec.Pdf -> {
            val copy = File(getApplication<Application>().cacheDir, "baski-${System.nanoTime()}.pdf")
            File(docSpec.path).copyTo(copy, overwrite = true)
            DocumentSpec.Pdf(copy.absolutePath)
        }
        is DocumentSpec.Images -> {
            val app = getApplication<Application>()
            val stamp = System.nanoTime()
            val made = ArrayList<File>()
            try {
                docSpec.uris.forEachIndexed { i, uri ->
                    val f = File(app.cacheDir, "foto-$stamp-$i").also { made += it }
                    app.contentResolver.openInputStream(uri)!!.use { inp -> f.outputStream().use { inp.copyTo(it) } }
                }
            } catch (e: Exception) {
                made.forEach { it.delete() }; throw e
            }
            DocumentSpec.Images(made.map { Uri.fromFile(it) }, deleteAfter = true, turns = docSpec.turns)
        }
        else -> docSpec
    }

    fun cancelPrint() = PrintQueue.cancelCurrent()
    fun cancelQueued(id: Long) = PrintQueue.cancel(id)
    fun cancelAll() = PrintQueue.cancelAll()

    /** Yazdırma penceresini kapatır; baskı bildirim panelinde sürer. */
    fun hidePrintingDialog() = _state.update { it.copy(printingHidden = true) }

    private fun observePrintJobs() {
        viewModelScope.launch {
            var lastSeq = PrintQueue.state.value.lastFinished?.seq ?: 0L
            PrintQueue.state.collect { st ->
                val r = st.running
                _state.update {
                    it.copy(
                        // Yazıcı beklenirken "Yazdırılıyor" penceresi açılmasın; kuyruk kartı bekleme durumunu gösterir
                        printing = r?.takeIf { st.printerWait == null }?.let { x ->
                            PrintProgress(x.item.title, x.page, x.total, x.fraction, st.waiting.size, x.sending, x.remainingMs())
                        },
                        printerWait = st.printerWait,
                        waitingJob = r?.item?.takeIf { st.printerWait != null },
                        queue = st.waiting,
                        // Kuyruk boşalınca bir sonraki baskıda pencere yine görünsün
                        printingHidden = if (!st.busy) false else it.printingHidden,
                    )
                }
                st.lastFinished?.takeIf { f -> f.seq != lastSeq }?.let { f ->
                    lastSeq = f.seq
                    onDuplexJobFinished(f.item.id, f.success)
                    if (f.item.id == cleanJobId) {
                        cleanJobId = null
                        if (f.success) {
                            val app = getApplication<Application>()
                            CleaningLog.record(app)
                            _state.update { it.copy(recentCleanings = CleaningLog.recentCount(app)) }
                        }
                    }
                    val msg = if (st.busy) "${f.item.title}: ${f.message}" else f.message
                    // Başarı ve iptal kısa bildirim; hata kapatılana kadar kalan kart
                    if (f.success || f.cancelled) _state.update { it.copy(message = msg) } else showError(msg)
                    if (!f.success && runner.prefs.mode == ConnectionMode.WIFI) {
                        _state.update { it.copy(bridgeLink = BridgeLink.NotFound) } // adres değişmiş olabilir
                    }
                }
            }
        }
    }

    private fun onDuplexJobFinished(id: Long, success: Boolean) {
        when (val d = _state.value.duplex) {
            is DuplexStep.Fronts -> if (d.queueId == id) {
                if (success) _state.update { it.copy(duplex = DuplexStep.Flip(d.calibration)) } else abandonDuplex()
            }
            is DuplexStep.Backs -> if (d.queueId == id) {
                _state.update { it.copy(duplex = if (success && d.calibration) DuplexStep.Calibrate else null) }
            }
            else -> {}
        }
    }

    private fun nameOf(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    override fun onCleared() {
        source?.close()
        spec?.deleteTempFiles()
    }

    companion object {
        /** Önizlemesi çizilen en fazla kağıt yüzü (bellek için) */
        const val PREVIEW_LIMIT = 60
    }
}

object PageRangeParser {
    /** "1-3, 5" -> [0,1,2,4]. Boş metin = tüm sayfalar. Geçersizse null. */
    fun parse(text: String, count: Int): List<Int>? {
        if (text.isBlank()) return (0 until count).toList()
        val out = sortedSetOf<Int>()
        for (part in text.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }) {
            val bits = part.split('-').map { it.trim() }
            val a = bits[0].toIntOrNull() ?: return null
            val b = if (bits.size > 1) bits[1].toIntOrNull() ?: return null else a
            if (bits.size > 2 || a < 1 || b < a || a > count) return null
            for (p in a..minOf(b, count)) out += p - 1
        }
        return out.toList().ifEmpty { null }
    }
}

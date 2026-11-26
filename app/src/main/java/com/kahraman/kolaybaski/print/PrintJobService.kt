package com.kahraman.kolaybaski.print

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kahraman.kolaybaski.R
import com.kahraman.kolaybaski.net.BridgeAddress
import com.kahraman.kolaybaski.net.ConnectionMode
import com.kahraman.kolaybaski.printer.JobSettings
import com.kahraman.kolaybaski.render.ImagePageSource
import com.kahraman.kolaybaski.render.PageSource
import com.kahraman.kolaybaski.render.PdfPageSource
import com.kahraman.kolaybaski.render.TestPageSource
import com.kahraman.kolaybaski.render.CleaningPageSource
import com.kahraman.kolaybaski.render.DuplexTestSource
import com.kahraman.kolaybaski.printer.DuplexPrefs
import com.kahraman.kolaybaski.printer.MaintenanceCommand
import com.kahraman.kolaybaski.ui.MainActivity
import com.kahraman.kolaybaski.usb.UsbPrinterConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import com.kahraman.kolaybaski.usb.UsbPrinterManager
import kotlin.concurrent.thread

/** Yazdırılacak belgenin tarifi. Kuyruk belgeyi kendisi açar; ekrandaki önizlemeden bağımsızdır. */
sealed interface DocumentSpec {
    /** [deleteAfter]: iş bitince dosya silinsin mi (geçici kopyalar için). */
    data class Pdf(val path: String, val deleteAfter: Boolean = true) : DocumentSpec
    /**
     * [deleteAfter]: [uris] uygulamanın kendi geçici kopyalarıysa (file://) iş bitince silinir.
     * Kuyruk her zaman kopyalarla çalışır: paylaşılan/seçilen fotoğrafların okuma izni ekrana bağlıdır,
     * uygulama kapatılınca sıradaki iş fotoğrafı açamayabilir.
     */
    data class Images(
        val uris: List<Uri>,
        val deleteAfter: Boolean = false,
        /** Kullanıcının fotoğraf başına verdiği ek döndürme (90° adım sayısı, saat yönünde) */
        val turns: List<Int> = emptyList(),
    ) : DocumentSpec
    data object TestPage : DocumentSpec
    /** Tüm nozulları çalıştıran renk şeritleri (hafif tıkanıklıklar için) */
    data object CleaningPage : DocumentSpec
    /** Elle çift taraflı ayar denemesi (4 sayfa = 2 yaprak) */
    data object DuplexTest : DocumentSpec
    /** Sayfa değil, yazıcıya doğrudan bakım komutu */
    data class Maintenance(val command: MaintenanceCommand) : DocumentSpec
}

/** Belgenin geçici kopyalarını siler (yalnızca deleteAfter işaretliyse). */
fun DocumentSpec.deleteTempFiles() {
    when (this) {
        is DocumentSpec.Pdf -> if (deleteAfter) File(path).delete()
        is DocumentSpec.Images -> if (deleteAfter) uris.forEach { u ->
            if (u.scheme == "file") u.path?.let { File(it).delete() }
        }
        else -> {}
    }
}

data class PrintRequest(
    val title: String,
    val document: DocumentSpec,
    val pages: List<Int>,
    val settings: JobSettings,
    /** Wi-Fi modunda köprü adresi; null ise sıra gelince aranır. */
    val bridge: BridgeAddress? = null,
    /** Başarılı bitişte gösterilecek mesaj (bakım işleri için) */
    val doneMessage: String? = null,
    /** Elle çift taraflıda hangi yüzler basılacak */
    val duplexPhase: DuplexPhase = DuplexPhase.NONE,
) {
    /** Basılacak kağıt yüzü sayısı (kopyalar dahil) */
    val sheetCount: Int
        get() = if (document is DocumentSpec.Maintenance) 0
        else SheetComposer.plan(pages, settings, duplexPhase).sheets.size
}

/** Sistem "Yazdır" menüsünden gelen işlerin sonucunu Android'e bildirmek için. */
fun interface JobCallback { fun finished(success: Boolean, cancelled: Boolean, message: String) }

data class QueueItem(val id: Long, val title: String, val totalPages: Int)

/**
 * [sending]: false = sayfa hazırlanıyor, true = yazıcıya gönderiliyor.
 * [startedAt]: işin başladığı an (SystemClock.elapsedRealtime), kalan süre tahmini için.
 */
data class RunningJob(
    val item: QueueItem, val page: Int, val total: Int, val fraction: Float,
    val sending: Boolean = false, val startedAt: Long = SystemClock.elapsedRealtime(),
) {
    /** Kalan süre tahmini (ms); henüz tahmin için yeterli veri yoksa null */
    fun remainingMs(now: Long = SystemClock.elapsedRealtime()): Long? {
        val elapsed = now - startedAt
        if (fraction < 0.03f || elapsed < 8_000) return null
        return (elapsed / fraction * (1f - fraction)).toLong()
    }
}

/** Kalan süreyi kısa metne çevirir: "1 dk'dan az kaldı", "Yaklaşık 4 dk kaldı" */
fun remainingText(ms: Long?): String? = when {
    ms == null -> null
    ms < 60_000 -> "1 dk'dan az kaldı"
    else -> "Yaklaşık ${(ms + 30_000) / 60_000} dk kaldı"
}

data class FinishedJob(
    val seq: Long, val item: QueueItem, val success: Boolean, val message: String,
    val cancelled: Boolean = false,
)

/** Sıradaki iş neden bekliyor (USB modunda) */
enum class PrinterWait {
    /** OTG kablosu / yazıcı takılı değil: takılınca kendiliğinden basılır */
    NOT_CONNECTED,
    /** Yazıcı takılı ama Android erişim izni verilmemiş */
    NO_PERMISSION,
}

data class QueueState(
    val running: RunningJob? = null,
    val waiting: List<QueueItem> = emptyList(),
    val lastFinished: FinishedJob? = null,
    /** null değilse [running] işi yazıcıyı bekliyor, henüz basılmıyor */
    val printerWait: PrinterWait? = null,
) {
    val busy get() = running != null || waiting.isNotEmpty()
}

/**
 * Tek yazıcı için ortak yazdırma kuyruğu. Uygulamadan ve sistem Yazdır menüsünden gelen
 * işler buraya eklenir ve sırayla, tek tek basılır.
 */
object PrintQueue {
    private class Entry(val item: QueueItem, val request: PrintRequest, val callback: JobCallback?)

    private val lock = Any()
    private val waiting = ArrayDeque<Entry>()
    private var current: Entry? = null
    private val ids = AtomicLong(1)
    private val finishSeq = AtomicLong(1)
    @Volatile private var cancelCurrent = false
    private var worker: Thread? = null

    private val _state = MutableStateFlow(QueueState())
    val state: StateFlow<QueueState> = _state

    data class Enqueued(val id: Long, val position: Int)

    /** İşi kuyruğa ekler. position: önündeki iş sayısı (0 = hemen basılıyor). */
    fun enqueue(context: Context, request: PrintRequest, callback: JobCallback? = null): Enqueued {
        val app = context.applicationContext
        val item = QueueItem(ids.getAndIncrement(), request.title, request.sheetCount)
        val position: Int
        synchronized(lock) {
            waiting.addLast(Entry(item, request, callback))
            position = waiting.size + (if (current != null) 1 else 0) - 1
            publish()
            if (worker?.isAlive != true) worker = thread(name = "baski-kuyrugu") { workLoop(app) }
        }
        PrintJobService.ensureRunning(app)
        return Enqueued(item.id, position)
    }

    fun cancel(id: Long) {
        val removed = synchronized(lock) {
            if (current?.item?.id == id) { cancelCurrent = true; printerChanged(); return }
            val e = waiting.firstOrNull { it.item.id == id } ?: return
            waiting.remove(e)
            publish()
            e
        }
        // Geri çağrıyı kilit dışında yap (kilitlenmeyi önler)
        finishEntry(removed, success = false, cancelled = true, message = "Yazdırma iptal edildi.")
    }

    fun cancelCurrent() { cancelCurrent = true; printerChanged() }

    fun cancelAll() {
        val removed: List<Entry>
        synchronized(lock) {
            removed = waiting.toList()
            waiting.clear()
            cancelCurrent = current != null
            publish()
        }
        printerChanged()
        removed.forEach { finishEntry(it, false, true, "Yazdırma iptal edildi.") }
    }

    // ---- yazıcı bekleme ----

    private val signalLock = ReentrantLock()
    private val signal = signalLock.newCondition()

    /**
     * Yazıcı takıldı / çıkarıldı / izin verildi ya da iş iptal edildi: bekleyen kuyruk hemen
     * yeniden baksın. (Haber gelmese de kuyruk birkaç saniyede bir kendisi kontrol eder.)
     */
    fun printerChanged() {
        signalLock.withLock { signal.signalAll() }
    }

    /**
     * USB modunda yazıcı takılı ve izinli olana kadar bekler. Wi-Fi köprü modunda beklemez.
     * @return false: iş beklerken iptal edildi
     */
    private fun awaitPrinter(runner: PrintRunner): Boolean {
        try {
            while (true) {
                if (cancelCurrent) return false
                if (runner.prefs.mode != ConnectionMode.USB) return true
                val dev = runner.usb.findPrinter()
                val wait = when {
                    dev == null -> PrinterWait.NOT_CONNECTED
                    !runner.usb.hasPermission(dev) -> PrinterWait.NO_PERMISSION
                    else -> null
                } ?: return true
                if (_state.value.printerWait != wait) _state.update { it.copy(printerWait = wait) }
                signalLock.withLock { signal.await(WAIT_POLL_SECONDS, TimeUnit.SECONDS) }
            }
        } finally {
            if (_state.value.printerWait != null) _state.update { it.copy(printerWait = null) }
        }
    }

    private const val WAIT_POLL_SECONDS = 3L

    private fun workLoop(app: Context) {
        val runner = PrintRunner(app)
        while (true) {
            val e = synchronized(lock) {
                val next = waiting.removeFirstOrNull()
                current = next
                cancelCurrent = false
                if (next == null) worker = null
                publish()
                next
            } ?: return

            val result = runCatching {
                // Yazıcı takılı değilse burada bekler; takılınca kaldığı yerden sırayla basar
                if (!awaitPrinter(runner)) return@runCatching false
                // Kalan süre tahmini bekleme süresini değil, baskının kendisini saysın
                _state.update { it.copy(running = RunningJob(e.item, 1, e.item.totalPages, 0f)) }
                val bridge = e.request.bridge
                    ?: if (runner.prefs.mode == ConnectionMode.WIFI) runBlocking { runner.locateBridge() } else null
                val doc = e.request.document
                if (doc is DocumentSpec.Maintenance) {
                    runner.sendRaw(doc.command.bytes(), bridge)
                } else openSource(app, doc).use { src ->
                    val r = e.request
                    val sheets = SheetComposer.compose(
                        src, r.pages, r.settings, r.duplexPhase,
                        reverseBacks = DuplexPrefs.reverseBacks(app),
                        rotateBacks = DuplexPrefs.rotateBacks(app),
                        allowActual = doc !is DocumentSpec.Images,
                    )
                    runner.run(sheets, (0 until sheets.pageCount).toList(), r.settings.copy(copies = 1), { page, total, fraction, sending ->
                        _state.update {
                            val started = it.running?.takeIf { x -> x.item.id == e.item.id }?.startedAt
                                ?: SystemClock.elapsedRealtime()
                            it.copy(running = RunningJob(e.item, page, total, fraction, sending, started))
                        }
                    }, { cancelCurrent }, bridge)
                }
            }
            val ok = result.getOrNull() == true
            val cancelled = (result.isSuccess && !ok) || result.exceptionOrNull() is UsbPrinterConnection.CancelledException
            val message = when {
                ok -> e.request.doneMessage ?: "Gönderildi — yazıcı basıyor."
                cancelled -> "Yazdırma iptal edildi."
                else -> result.exceptionOrNull()?.message ?: "Yazdırma sırasında hata oluştu."
            }
            synchronized(lock) { current = null }
            finishEntry(e, ok, cancelled, message)
        }
    }

    private fun finishEntry(e: Entry, success: Boolean, cancelled: Boolean, message: String) {
        e.request.document.deleteTempFiles()
        runCatching { e.callback?.finished(success, cancelled, message) }
        _state.update { it.copy(lastFinished = FinishedJob(finishSeq.getAndIncrement(), e.item, success, message, cancelled)) }
    }

    /** lock içinde çağrılır */
    private fun publish() {
        _state.update {
            it.copy(
                running = current?.let { c -> it.running?.takeIf { r -> r.item.id == c.item.id } ?: RunningJob(c.item, 1, c.item.totalPages, 0f) },
                waiting = waiting.map { w -> w.item },
            )
        }
    }

    private fun openSource(context: Context, spec: DocumentSpec): PageSource = when (spec) {
        is DocumentSpec.Pdf -> PdfPageSource(File(spec.path))
        is DocumentSpec.Images -> ImagePageSource(context, spec.uris, spec.turns)
        DocumentSpec.TestPage -> TestPageSource()
        DocumentSpec.CleaningPage -> CleaningPageSource()
        DocumentSpec.DuplexTest -> DuplexTestSource()
        is DocumentSpec.Maintenance -> error("Bakım komutu sayfa değildir")
    }
}

/**
 * Kuyrukta iş olduğu sürece ön planda çalışır: uygulama kapatılsa ya da ekran kilitlense de
 * baskı sürer. Bildirimde ilerleme, sıradaki iş sayısı ve İptal düğmeleri görünür.
 */
class PrintJobService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotify = 0L
    private var started = false
    @Volatile private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Her başlatmada güncellenmeli: stopSelfResult yalnızca EN SON startId ile servisi durdurur.
        // (Eskiden bildirimdeki "İptal" yeni bir startId getirip bunu atladığı için servis hiç durmuyordu.)
        lastStartId = startId
        when (intent?.action) {
            ACTION_CANCEL -> { PrintQueue.cancelCurrent(); return START_NOT_STICKY }
            ACTION_CANCEL_ALL -> { PrintQueue.cancelAll(); return START_NOT_STICKY }
        }
        createChannel()
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, NOTIF_RUNNING, progressNotification(PrintQueue.state.value), type)
        if (!started) {
            started = true
            registerUsbReceiver()
            scope.launch { observe() }
        }
        return START_NOT_STICKY
    }

    private suspend fun observe() {
        var lastSeq = 0L
        var lastWait: PrinterWait? = null
        PrintQueue.state.collect { st ->
            st.lastFinished?.takeIf { it.seq != lastSeq }?.let {
                lastSeq = it.seq
                notify(NOTIF_DONE, doneNotification(it))
            }
            if (!st.busy) {
                holdWakeLock(false)
                // Bu arada yeni bir iş geldiyse (daha yeni startId) servis durmaz
                if (stopSelfResult(lastStartId)) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                return@collect
            }
            // Yazıcı beklenirken telefonu uyanık tutmaya gerek yok (pil); takılınca sistem bizi uyandırır
            holdWakeLock(st.printerWait == null)
            val now = SystemClock.elapsedRealtime()
            // Bekleme durumu değişince hemen, ilerlemede saniyede ~1 kez güncelle
            if (st.printerWait != lastWait || now - lastNotify > 700) {
                lastWait = st.printerWait
                lastNotify = now
                notify(NOTIF_RUNNING, progressNotification(st))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun holdWakeLock(hold: Boolean) {
        val wl = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KolayBaski:baski")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        if (hold && !wl.isHeld) wl.acquire(3 * 60 * 60 * 1000L)
        else if (!hold && wl.isHeld) runCatching { wl.release() }
    }

    // ---- yazıcı takılınca ----

    private val main = Handler(Looper.getMainLooper())

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            PrintQueue.printerChanged()
            // Takılınca izin yoksa iste. Biraz bekle: Android'in kendi "Kolay Baskı açılsın mı?"
            // penceresi izni verebilir, iki pencere üst üste çıkmasın.
            if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) main.postDelayed({ askPermissionIfWaiting() }, 2_500)
        }
    }

    private fun registerUsbReceiver() {
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(UsbPrinterManager.ACTION_USB_PERMISSION)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }

    private var receiverRegistered = false

    private fun askPermissionIfWaiting() {
        if (PrintQueue.state.value.printerWait == null) return
        val usb = UsbPrinterManager(this)
        val dev = usb.findPrinter() ?: return
        if (!usb.hasPermission(dev)) runCatching { usb.requestPermissionAsync(dev) }
        else PrintQueue.printerChanged()
    }

    override fun onDestroy() {
        scope.cancel()
        main.removeCallbacksAndMessages(null)
        if (receiverRegistered) runCatching { unregisterReceiver(usbReceiver) }
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        super.onDestroy()
    }

    // ---- bildirimler ----

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Yazdırma", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun openAppIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE
    )

    private fun actionIntent(action: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, PrintJobService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE
    )

    private fun progressNotification(st: QueueState): Notification {
        val r = st.running
        val queued = st.waiting.size
        st.printerWait?.let { wait -> return waitingNotification(st, wait) }
        val title = when {
            r == null -> "Baskı hazırlanıyor"
            r.sending -> "Yazıcıya gönderiliyor · Kağıt ${r.page} / ${r.total}"
            else -> "Sayfa hazırlanıyor · Kağıt ${r.page} / ${r.total}"
        }
        val text = buildString {
            append(r?.item?.title ?: st.waiting.firstOrNull()?.title ?: "")
            remainingText(r?.remainingMs())?.let { append(" · $it") }
            if (queued > 0) append(" · sırada $queued iş daha")
        }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_print)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, ((r?.fraction ?: 0f) * 100).toInt(), r == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(0, "İptal", actionIntent(ACTION_CANCEL, 2))
        if (queued > 0) b.addAction(0, "Tümünü iptal", actionIntent(ACTION_CANCEL_ALL, 3))
        return b.build()
    }

    /** İşler sırada, yazıcı bekleniyor */
    private fun waitingNotification(st: QueueState, wait: PrinterWait): Notification {
        val jobs = st.waiting.size + (if (st.running != null) 1 else 0)
        val title = when (wait) {
            PrinterWait.NOT_CONNECTED -> "Yazıcı bekleniyor · $jobs iş sırada"
            PrinterWait.NO_PERMISSION -> "Yazıcı izni bekleniyor · $jobs iş sırada"
        }
        val text = when (wait) {
            PrinterWait.NOT_CONNECTED -> "Yazıcıyı OTG ile takınca sırayla basılacak."
            PrinterWait.NO_PERMISSION -> "İzin vermek için dokun."
        }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_print)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(0, if (jobs > 1) "Tümünü iptal" else "İptal",
                if (jobs > 1) actionIntent(ACTION_CANCEL_ALL, 3) else actionIntent(ACTION_CANCEL, 2))
        return b.build()
    }

    private fun doneNotification(f: FinishedJob) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_print)
            .setContentTitle(f.message)
            .setContentText(f.item.title)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()

    private fun notify(id: Int, n: Notification) {
        runCatching { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n) }
    }

    companion object {
        private const val CHANNEL = "baski"
        private const val NOTIF_RUNNING = 7
        private const val NOTIF_DONE = 8
        private const val ACTION_CANCEL = "com.kahraman.kolaybaski.BASKI_IPTAL"
        private const val ACTION_CANCEL_ALL = "com.kahraman.kolaybaski.BASKI_TUMUNU_IPTAL"

        /**
         * Servisi ön plana alır. Arka plandan başlatma kısıtlı olduğunda (ör. sistem Yazdır menüsü
         * işi bizi arka planda çağırdığında) sessizce geçer: kuyruk yine çalışır, ilerlemeyi o
         * durumda Android'in kendi yazdırma bildirimi gösterir.
         */
        fun ensureRunning(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, PrintJobService::class.java)) }
        }
    }
}

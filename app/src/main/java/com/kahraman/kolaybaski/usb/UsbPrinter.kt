package com.kahraman.kolaybaski.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.kahraman.kolaybaski.printer.ByteSink
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException
import kotlin.coroutines.resume

const val EPSON_VENDOR_ID = 0x04B8

/** OTG ile takılı USB yazıcıyı bulur, izin ister ve bağlantı açar. */
class UsbPrinterManager(private val context: Context) {

    private val usb = context.getSystemService(Context.USB_SERVICE) as UsbManager

    fun findPrinter(): UsbDevice? =
        usb.deviceList.values
            .filter { it.printerInterface() != null }
            .sortedByDescending { it.vendorId == EPSON_VENDOR_ID }
            .firstOrNull()

    fun displayName(device: UsbDevice): String {
        val product = runCatching { device.productName }.getOrNull()?.trim()
        val maker = runCatching { device.manufacturerName }.getOrNull()?.trim()
        return when {
            !product.isNullOrBlank() && product.startsWith("EPSON", true) -> product.replace("EPSON", "Epson")
            !product.isNullOrBlank() -> listOfNotNull(maker, product).joinToString(" ")
            device.vendorId == EPSON_VENDOR_ID -> "Epson yazıcı"
            else -> "USB yazıcı"
        }
    }

    fun hasPermission(device: UsbDevice) = usb.hasPermission(device)

    /** Kullanıcıya Android'in USB izin penceresini gösterir; sonucu döndürür. */
    suspend fun requestPermission(device: UsbDevice): Boolean {
        if (usb.hasPermission(device)) return true
        return suspendCancellableCoroutine { cont ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    if (intent.action != ACTION_USB_PERMISSION) return
                    runCatching { context.unregisterReceiver(this) }
                    if (cont.isActive) cont.resume(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
                }
            }
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(ACTION_USB_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED
            )
            cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
            usb.requestPermission(device, permissionIntent())
        }
    }

    /**
     * İzin penceresini açar, sonucu beklemez (arka plandaki kuyruk için). Sonuç
     * [ACTION_USB_PERMISSION] yayınıyla gelir.
     */
    fun requestPermissionAsync(device: UsbDevice) {
        if (!usb.hasPermission(device)) usb.requestPermission(device, permissionIntent())
    }

    private fun permissionIntent(): PendingIntent {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(
            context, 0, Intent(ACTION_USB_PERMISSION).setPackage(context.packageName), flags
        )
    }

    fun open(device: UsbDevice): UsbPrinterConnection {
        val intf = device.printerInterface() ?: throw IOException("Bu cihaz bir yazıcı arayüzü sunmuyor")
        val out = (0 until intf.endpointCount).map { intf.getEndpoint(it) }.firstOrNull {
            it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT
        } ?: throw IOException("Yazıcının veri ucu bulunamadı")
        val conn = usb.openDevice(device) ?: throw IOException("Yazıcıya bağlanılamadı (izin verildi mi?)")
        if (!conn.claimInterface(intf, true)) {
            conn.close()
            throw IOException("Yazıcı başka bir uygulama tarafından kullanılıyor olabilir")
        }
        return UsbPrinterConnection(conn, intf, out)
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.kahraman.kolaybaski.USB_PERMISSION"

        fun UsbDevice.printerInterface(): UsbInterface? =
            (0 until interfaceCount).map { getInterface(it) }
                .filter { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER }
                // çift yönlü (protokol 2) arayüzü tercih et
                .sortedByDescending { it.interfaceProtocol == 2 }
                .firstOrNull()
    }
}

/**
 * Yazıcıya giden veri hattı. Veriyi 16 KB'lık paketler halinde gönderir.
 * Yazıcı meşgulken (kağıt çekerken, kafa temizlerken) bir süre veri almayabilir;
 * bu yüzden zaman aşımlarında hemen pes etmez.
 */
class UsbPrinterConnection(
    private val conn: UsbDeviceConnection,
    private val intf: UsbInterface,
    private val endpoint: UsbEndpoint,
) : ByteSink, Closeable {

    private val buffer = ByteArray(CHUNK)
    private var filled = 0
    /**
     * İptal sorgusu. Yalnızca yazıcı veri almadığında (takıldığında) bakılır; normal akışta iptali
     * sürücü sayfa sonunda yapar ki kağıt düzgün çıksın.
     */
    @Volatile var cancelCheck: () -> Boolean = { false }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        var off = offset
        var left = length
        while (left > 0) {
            val n = minOf(left, CHUNK - filled)
            System.arraycopy(bytes, off, buffer, filled, n)
            filled += n; off += n; left -= n
            if (filled == CHUNK) flush()
        }
    }

    /*
     * v2.9.1 düzeltmesi: eskiden 16 KB'lık parça tek bulkTransfer ile 5 sn zaman aşımıyla gönderiliyordu.
     * Yazıcı meşgulken (kağıt çekerken, yavaş geçişlerde tamponu doluyken) aktarım zaman aşımına
     * uğrayınca Android -1 döndürür ve parçanın o ana kadar GİTMİŞ kısmını bildirmez. Parça baştan
     * yeniden gönderilince yazıcıya aynı baytlar iki kez gidiyor, komut akışı kayıyor, sayfanın
     * geri kalanı boş çıkıyordu (en çok Normal / Yüksek kalitede, dolu sayfalarda).
     *
     * Artık:
     *  - Android 8+: eşzamansız UsbRequest. Zaman aşımında istek iptal edilmez, beklemeye devam edilir;
     *    hiçbir bayt kaybolmaz ya da tekrarlanmaz.
     *  - Android 6–7: her aktarım tek USB paketi (maxPacketSize); paket ya tamamen gider ya hiç gitmez.
     */
    private val request: UsbRequest? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            UsbRequest().takeIf { it.initialize(conn, endpoint) }
        } else null
    private val direct: ByteBuffer? = request?.let { ByteBuffer.allocateDirect(CHUNK) }
    private val packet = endpoint.maxPacketSize.coerceIn(8, CHUNK)

    override fun flush() {
        if (filled == 0) return
        try {
            if (request != null && direct != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                sendAsync(request, direct)
            } else {
                sendByPacket()
            }
        } finally {
            filled = 0
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun sendAsync(req: UsbRequest, buf: ByteBuffer) {
        buf.clear()
        buf.put(buffer, 0, filled)
        buf.flip()
        var stalledMs = 0L
        while (buf.hasRemaining()) {
            val before = buf.position()
            if (!req.queue(buf)) throw IOException("Yazıcıya veri gönderilemedi. Kabloyu kontrol edin.")
            // İstek tamamlanana kadar bekle; zaman aşımı yalnızca iptal / takılma kontrolü içindir
            while (true) {
                val timedOut = try {
                    val done = conn.requestWait(TIMEOUT_MS.toLong())
                    // null = bağlantı hatası (ör. kablo çekildi); istek çekirdekte kalmasın
                    if (done == null) {
                        abort(req)
                        throw IOException("Yazıcıyla bağlantı kesildi. Kabloyu kontrol edin.")
                    }
                    // Tek istek var; yine de başka bir istek dönerse beklemeye devam et
                    done !== req
                } catch (e: TimeoutException) {
                    true
                }
                if (!timedOut) break
                if (cancelCheck()) { abort(req); throw CancelledException() }
                stalledMs += TIMEOUT_MS
                if (stalledMs >= MAX_STALL_MS) {
                    abort(req)
                    throw IOException("Yazıcı veri almıyor. Kağıt ve kabloyu kontrol edin.")
                }
            }
            // Tamamlanan istek tamponun konumunu giden bayt kadar ilerletir
            if (buf.position() > before) stalledMs = 0
            else throw IOException("Yazıcıyla bağlantı kesildi. Kabloyu kontrol edin.")
        }
    }

    /** Bekleyen isteği iptal edip sonucunu toplar (bağlantı kapanmadan önce). */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun abort(req: UsbRequest) {
        runCatching { req.cancel() }
        runCatching { conn.requestWait(1_000L) }
    }

    private fun sendByPacket() {
        var sent = 0
        var stalledMs = 0L
        var quickFails = 0
        while (sent < filled) {
            val t0 = SystemClock.elapsedRealtime()
            val n = conn.bulkTransfer(endpoint, buffer, sent, minOf(packet, filled - sent), TIMEOUT_MS)
            if (n > 0) {
                sent += n; stalledMs = 0; quickFails = 0
            } else {
                // Yazıcı takıldıysa iptal 90 sn beklemeden hemen (en geç bir zaman aşımında) işlesin
                if (cancelCheck()) throw CancelledException()
                val waited = SystemClock.elapsedRealtime() - t0
                // Zaman aşımı beklemeden hemen dönen hata = kablo çekildi / uç kilitlendi
                if (waited < TIMEOUT_MS / 5 && ++quickFails >= 3) {
                    throw IOException("Yazıcıyla bağlantı kesildi. Kabloyu kontrol edin.")
                }
                stalledMs += maxOf(waited, 1L)
                if (stalledMs >= MAX_STALL_MS) {
                    throw IOException("Yazıcı veri almıyor. Kağıt ve kabloyu kontrol edin.")
                }
            }
        }
    }

    override fun close() {
        runCatching { request?.cancel() }
        runCatching { request?.close() }
        runCatching { conn.releaseInterface(intf) }
        conn.close()
    }

    class CancelledException : IOException("İptal edildi")

    companion object {
        private const val CHUNK = 16 * 1024
        private const val TIMEOUT_MS = 5_000
        private const val MAX_STALL_MS = 90_000L
    }
}

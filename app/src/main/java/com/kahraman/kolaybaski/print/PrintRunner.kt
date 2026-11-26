package com.kahraman.kolaybaski.print

import android.content.Context
import com.kahraman.kolaybaski.printer.JobSettings
import com.kahraman.kolaybaski.net.BridgeAddress
import com.kahraman.kolaybaski.net.BridgeFinder
import com.kahraman.kolaybaski.net.ConnectionMode
import com.kahraman.kolaybaski.net.ConnectionPrefs
import com.kahraman.kolaybaski.net.NetworkSink
import com.kahraman.kolaybaski.render.PageSource
import com.kahraman.kolaybaski.usb.UsbPrinterManager
import java.io.IOException

/** Uygulama ekranı ve sistem yazdırma servisi için ortak "bul → bağlan → yazdır" adımı. */
class PrintRunner(context: Context) {
    private val appContext = context.applicationContext
    val usb = UsbPrinterManager(appContext)
    val prefs = ConnectionPrefs(appContext)

    /**
     * Wi-Fi modunda köprünün adresini bulur: önce elle girilen IP, sonra ağda arama,
     * bulunamazsa son bilinen adres.
     */
    suspend fun locateBridge(): BridgeAddress? {
        prefs.manualHost.takeIf { it.isNotBlank() }?.let { return BridgeAddress(it) }
        BridgeFinder.find(appContext)?.let {
            prefs.lastFoundHost = it.host
            return it
        }
        return prefs.lastFoundHost.takeIf { it.isNotBlank() }?.let { BridgeAddress(it) }
    }

    /**
     * Engelleyen (blocking) çağrı; arka planda çalıştırın.
     * USB modunda izin önceden alınmış olmalı. Wi-Fi modunda [bridge] verilmeli.
     */
    fun run(
        source: PageSource,
        pages: List<Int>,
        settings: JobSettings,
        progress: PrintEngine.Progress,
        isCancelled: () -> Boolean,
        bridge: BridgeAddress? = null,
    ): Boolean {
        if (prefs.mode == ConnectionMode.WIFI) {
            val addr = bridge ?: throw IOException("Köprü telefon bulunamadı. Köprü açık mı, aynı Wi-Fi'de misiniz?")
            return NetworkSink(addr).use { sink ->
                val ok = PrintEngine(sink).print(source, pages, settings, progress, isCancelled)
                sink.finish()
                ok
            }
        }
        val device = usb.findPrinter() ?: throw IOException("Yazıcı bulunamadı. OTG kablosunu kontrol edin.")
        if (!usb.hasPermission(device)) throw IOException("Yazıcıya erişim izni yok. Kolay Baskı'yı açıp izin verin.")
        return usb.open(device).use { conn ->
            conn.cancelCheck = isCancelled
            PrintEngine(conn).print(source, pages, settings, progress, isCancelled)
        }
    }

    /** Hazır bayt dizisini (bakım komutu gibi) olduğu gibi yazıcıya gönderir. */
    fun sendRaw(bytes: ByteArray, bridge: BridgeAddress? = null): Boolean {
        if (prefs.mode == ConnectionMode.WIFI) {
            val addr = bridge ?: throw IOException("Köprü telefon bulunamadı. Köprü açık mı, aynı Wi-Fi'de misiniz?")
            NetworkSink(addr).use { sink -> sink.write(bytes); sink.finish() }
            return true
        }
        val device = usb.findPrinter() ?: throw IOException("Yazıcı bulunamadı. OTG kablosunu kontrol edin.")
        if (!usb.hasPermission(device)) throw IOException("Yazıcıya erişim izni yok. Kolay Baskı'yı açıp izin verin.")
        usb.open(device).use { conn -> conn.write(bytes); conn.flush() }
        return true
    }
}

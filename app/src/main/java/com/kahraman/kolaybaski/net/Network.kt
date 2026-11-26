package com.kahraman.kolaybaski.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.kahraman.kolaybaski.printer.ByteSink
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import kotlin.coroutines.resume

/** Köprünün dinlediği port. 9100 = standart "ham yazdırma" (JetDirect / AppSocket) portu. */
const val BRIDGE_PORT = 9100
const val NSD_TYPE = "_pdl-datastream._tcp."
const val NSD_NAME_PREFIX = "KolayBaski"
/** Köprünün "bitti" onayı için en uzun bekleme */
private const val ACK_TIMEOUT_MS = 15 * 60_000

data class BridgeAddress(val host: String, val port: Int = BRIDGE_PORT, val name: String = host)

/** Baskı verisini Wi-Fi üzerinden köprü telefona gönderir. */
class NetworkSink(address: BridgeAddress) : ByteSink, Closeable {
    private val socket = Socket().apply {
        try {
            connect(InetSocketAddress(address.host, address.port), 5_000)
        } catch (e: IOException) {
            close()
            throw IOException("Köprü telefona bağlanılamadı (${address.host}). İki telefon aynı Wi-Fi'de mi, köprü açık mı?")
        }
        soTimeout = 60_000
        tcpNoDelay = false
    }
    private val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
    @Volatile var cancelled = false

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (cancelled) throw IOException("İptal edildi")
        try {
            out.write(bytes, offset, length)
        } catch (e: IOException) {
            throw IOException("Köprü bağlantısı koptu. Köprü telefonda yazıcı bağlı mı?")
        }
    }

    override fun flush() {
        try { out.flush() } catch (e: IOException) {
            throw IOException("Köprü bağlantısı koptu. Köprü telefonda yazıcı bağlı mı?")
        }
    }

    /**
     * Verinin bittiğini bildirir ve köprünün işi yazıcıya aktarmasını bekler.
     * Köprü başarıyla bitirince tek bir 0 baytı gönderir; göndermeden kapatırsa hata vardır.
     */
    fun finish() {
        flush()
        socket.shutdownOutput()
        // Ağ tamponlarında birkaç MB veri bekleyebilir; köprü bunu yazıcıya aktarırken (özellikle
        // Yüksek kalitede) 60 sn'yi aşabilir. Onayı uzun bekle ki başarılı baskı hata gibi görünmesin.
        runCatching { socket.soTimeout = ACK_TIMEOUT_MS }
        val ack = try { socket.getInputStream().read() } catch (e: IOException) { -1 }
        if (ack != 0) throw IOException("Köprü işi yazıcıya aktaramadı. Köprü telefonda yazıcı bağlı ve açık mı?")
    }

    override fun close() {
        runCatching { socket.close() }
    }
}

/** Ağdaki köprü telefonu otomatik bulur (mDNS / NSD). */
object BridgeFinder {
    suspend fun find(context: Context, timeoutMs: Long = 6_000): BridgeAddress? {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        var listener: NsdManager.DiscoveryListener? = null
        val found = try {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<NsdServiceInfo?> { cont ->
                    val l = object : NsdManager.DiscoveryListener {
                        override fun onDiscoveryStarted(serviceType: String) {}
                        override fun onDiscoveryStopped(serviceType: String) {}
                        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                            listener = null // başlamadı, durdurmaya gerek yok
                            if (cont.isActive) cont.resume(null)
                        }
                        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                        override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
                        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                            if (!serviceInfo.serviceName.startsWith(NSD_NAME_PREFIX)) return
                            if (cont.isActive) cont.resume(serviceInfo)
                        }
                    }
                    listener = l
                    nsd.discoverServices(NSD_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
                }
            }
        } finally {
            listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        }
        if (found == null) return null
        return resolve(nsd, found)
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(nsd: NsdManager, info: NsdServiceInfo): BridgeAddress? =
        withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine<BridgeAddress?> { cont ->
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        val host = serviceInfo.host?.hostAddress
                        if (cont.isActive) cont.resume(host?.let { BridgeAddress(it, serviceInfo.port, serviceInfo.serviceName) })
                    }
                })
            }
        }

    /** Bu telefonun Wi-Fi'deki IPv4 adresi (köprü ekranında göstermek için). */
    fun localIpAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .sortedByDescending { it.name.startsWith("wlan") }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()
}

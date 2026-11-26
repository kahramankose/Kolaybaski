package com.kahraman.kolaybaski.bridge

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kahraman.kolaybaski.R
import com.kahraman.kolaybaski.net.BRIDGE_PORT
import com.kahraman.kolaybaski.net.BridgeFinder
import com.kahraman.kolaybaski.net.NSD_NAME_PREFIX
import com.kahraman.kolaybaski.net.NSD_TYPE
import com.kahraman.kolaybaski.ui.MainActivity
import com.kahraman.kolaybaski.usb.UsbPrinterManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

data class BridgeStatus(
    val running: Boolean = false,
    val ip: String? = null,
    val jobs: Int = 0,
    val busy: Boolean = false,
    val lastMessage: String = "",
)

/**
 * Köprü modu: bu telefon OTG ile yazıcıya bağlı kalır, evdeki Wi-Fi'den 9100 portuna
 * gelen ham baskı verisini olduğu gibi yazıcıya aktarır.
 *
 * Veri yazıcının kendi dilinde (ESC/P2) geldiği için köprü içeriğe bakmaz; bu yüzden
 * "ham TCP/IP (9100)" yazıcısı olarak eklenmiş bir bilgisayar da Epson sürücüsüyle buraya basabilir.
 */
class BridgeService : Service() {

    private var server: ServerSocket? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val usb by lazy { UsbPrinterManager(this) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (server != null) return START_STICKY

        startInForeground("Başlatılıyor…")
        acquireLocks()
        try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(BRIDGE_PORT))
            server = ss
        } catch (e: IOException) {
            _status.update { it.copy(running = false, lastMessage = "Port açılamadı: ${e.message}") }
            stopSelf()
            return START_NOT_STICKY
        }
        val ip = BridgeFinder.localIpAddress()
        _status.update { BridgeStatus(running = true, ip = ip, lastMessage = "Baskı bekleniyor") }
        updateNotification("Baskı bekleniyor · ${ip ?: "Wi-Fi yok"}")
        registerNsd()
        thread(name = "kopru-sunucu") { acceptLoop() }
        return START_STICKY
    }

    private fun acceptLoop() {
        val ss = server ?: return
        while (!ss.isClosed) {
            val client = try { ss.accept() } catch (e: IOException) { break }
            handle(client) // işler sırayla: yazıcı aynı anda tek iş basar
        }
    }

    private fun handle(client: Socket) {
        _status.update { it.copy(busy = true, lastMessage = "Baskı alınıyor…") }
        updateNotification("Yazdırılıyor…")
        var total = 0L
        try {
            client.use { sock ->
                sock.soTimeout = 120_000
                val device = usb.findPrinter() ?: throw IOException("Yazıcı bağlı değil")
                if (!usb.hasPermission(device)) throw IOException("Yazıcı izni yok. Köprü telefonda uygulamayı açıp izin verin.")
                usb.open(device).use { conn ->
                    val input = sock.getInputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        conn.write(buf, 0, n)
                        total += n
                    }
                    conn.flush()
                }
                runCatching { sock.getOutputStream().write(0); sock.getOutputStream().flush() } // "bitti" işareti
            }
            _status.update { it.copy(busy = false, jobs = it.jobs + 1, lastMessage = "Son iş gönderildi (${total / 1024} KB)") }
        } catch (e: Exception) {
            _status.update { it.copy(busy = false, lastMessage = "Hata: ${e.message}") }
        }
        updateNotification(_status.value.lastMessage)
    }

    private fun registerNsd() {
        val nsd = getSystemService(Context.NSD_SERVICE) as NsdManager
        val info = NsdServiceInfo().apply {
            serviceName = "$NSD_NAME_PREFIX-${Build.MODEL}".take(60)
            serviceType = NSD_TYPE
            port = BRIDGE_PORT
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l); nsdListener = l }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KolayBaski:kopru").apply { acquire() }
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wm.createWifiLock(mode, "KolayBaski:kopru").apply { acquire() }
    }

    override fun onDestroy() {
        runCatching { server?.close() }
        server = null
        nsdListener?.let { l ->
            runCatching { (getSystemService(Context.NSD_SERVICE) as NsdManager).unregisterService(l) }
        }
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
        _status.value = BridgeStatus(running = false, lastMessage = "Köprü kapalı")
        super.onDestroy()
    }

    // ---- bildirim ----

    private fun notification(text: String) = run {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Köprü modu", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, BridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_print)
            .setContentTitle("Kolay Baskı köprüsü açık")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Durdur", stop)
            .build()
    }

    private fun startInForeground(text: String) {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification(text), type)
    }

    private fun updateNotification(text: String) {
        runCatching {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, notification(text))
        }
    }

    companion object {
        private const val CHANNEL = "kopru"
        private const val NOTIF_ID = 42
        private const val ACTION_STOP = "com.kahraman.kolaybaski.KOPRU_DURDUR"

        private val _status = MutableStateFlow(BridgeStatus())
        val status: StateFlow<BridgeStatus> = _status

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, BridgeService::class.java))

        fun stop(context: Context) {
            context.stopService(Intent(context, BridgeService::class.java))
        }
    }
}

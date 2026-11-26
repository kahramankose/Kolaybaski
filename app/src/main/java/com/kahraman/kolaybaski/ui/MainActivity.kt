package com.kahraman.kolaybaski.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.kahraman.kolaybaski.ui.theme.KolayBaskiTheme

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = vm.refreshPrinter()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent { KolayBaskiTheme { App(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        vm.refreshPrinter()
    }

    override fun onStop() {
        super.onStop()
        runCatching { unregisterReceiver(usbReceiver) }
    }

    /** Başka uygulamadan "Paylaş → Kolay Baskı" ile gelen dosyalar. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        // Yazıcı takılınca Android bu aktiviteyi açar (manifest'teki USB filtresi)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) { vm.refreshPrinter(); return }
        val type = intent.type ?: ""
        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.parcelable(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> intent.parcelableList(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        if (type == "application/pdf" || uris.first().toString().endsWith(".pdf", true)) vm.openPdf(uris.first())
        else vm.openImages(uris)
    }

    @Suppress("DEPRECATION")
    private fun Intent.parcelable(key: String): Uri? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(key, Uri::class.java) else getParcelableExtra<Parcelable>(key) as? Uri

    @Suppress("DEPRECATION")
    private fun Intent.parcelableList(key: String): List<Uri> =
        if (Build.VERSION.SDK_INT >= 33) getParcelableArrayListExtra(key, Uri::class.java) ?: emptyList()
        else getParcelableArrayListExtra<Parcelable>(key)?.filterIsInstance<Uri>() ?: emptyList()
}

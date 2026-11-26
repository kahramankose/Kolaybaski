package com.kahraman.kolaybaski.net

import android.content.Context

enum class ConnectionMode { USB, WIFI }

/** Bağlantı tercihi: USB kablo mu, Wi-Fi köprüsü mü. Köprünün son bilinen adresi de burada. */
class ConnectionPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("baglanti", Context.MODE_PRIVATE)

    var mode: ConnectionMode
        get() = runCatching { ConnectionMode.valueOf(prefs.getString("mode", null) ?: "USB") }.getOrDefault(ConnectionMode.USB)
        set(v) = prefs.edit().putString("mode", v.name).apply()

    /** Kullanıcının elle girdiği IP. Boşsa otomatik aranır. */
    var manualHost: String
        get() = prefs.getString("manualHost", "") ?: ""
        set(v) = prefs.edit().putString("manualHost", v.trim()).apply()

    /** Otomatik bulunan son adres (hızlı başlangıç için). */
    var lastFoundHost: String
        get() = prefs.getString("lastFound", "") ?: ""
        set(v) = prefs.edit().putString("lastFound", v).apply()
}

package com.kahraman.kolaybaski.printer

import android.content.Context

/**
 * Epson bakım komutları. Bayt dizileri Gutenprint'in `escputil` aracından birebir alınmıştır
 * (L210 ailesi "SupportsPacketMode" olduğu için paket modundan çıkış ön eki eklenir).
 *
 *  - Nozul kontrolü: yazıcı kendi test desenini basar (kağıt gerekir).
 *  - Kafa temizliği: yazıcı pompayla kafayı temizler (kağıt gerekmez, biraz mürekkep harcar).
 *
 * Epson'ın "güçlü temizlik" (power cleaning) komutu açık kaynaklarda yer almadığı için eklenmedi.
 */
enum class MaintenanceCommand(val title: String) {
    NOZZLE_CHECK("Nozul kontrolü"),
    HEAD_CLEAN("Kafa temizliği");

    fun bytes(): ByteArray {
        val body = when (this) {
            NOZZLE_CHECK -> remote("VI", 0, 0) + remote("NC", 0, 0x10) + remote("NC", 0, 0)
            HEAD_CLEAN -> remote("CH", 0, 0)
        }
        return PREFIX + REMOTE_START + body + REMOTE_END + TRAILER
    }

    private fun remote(cmd: String, a: Int, b: Int) =
        cmd.toByteArray(Charsets.US_ASCII) + byteArrayOf(2, 0, a.toByte(), b.toByte())

    private companion object {
        val PREFIX = byteArrayOf(0, 0, 0, 0x1B, 0x01) + "@EJL 1284.4\n@EJL     \n".toByteArray(Charsets.US_ASCII) + byteArrayOf(0x1B, 0x40)
        val REMOTE_START = byteArrayOf(0x1B, 0x40, 0x1B, 0x28, 0x52, 8, 0, 0) + "REMOTE1".toByteArray(Charsets.US_ASCII)
        val REMOTE_END = byteArrayOf(0x1B, 0, 0, 0, 0x1B, 0)
        val TRAILER = byteArrayOf(0x0C, 0x1B, 0, 0x1B, 0)
    }
}

/**
 * Art arda yapılan kafa temizliklerini sayar. Epson, birkaç temizlikten sonra düzelme yoksa
 * yazıcının kapatılıp uzun süre (en az 6 saat, tercihen bir gece) bekletilmesini önerir;
 * gereksiz temizlik mürekkep harcar ve atık mürekkep pedini doldurur.
 */
object CleaningLog {
    private const val FILE = "bakim"
    private const val WINDOW_MS = 12 * 60 * 60 * 1000L
    const val LIMIT = 3

    fun recentCount(context: Context): Int {
        val now = System.currentTimeMillis()
        return times(context).count { now - it < WINDOW_MS }
    }

    fun record(context: Context) {
        val now = System.currentTimeMillis()
        val kept = times(context).filter { now - it < WINDOW_MS } + now
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("temizlikler", kept.joinToString(",")).apply()
    }

    private fun times(context: Context): List<Long> =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("temizlikler", "")!!
            .split(',').mapNotNull { it.toLongOrNull() }
}

package com.kahraman.kolaybaski.printer

import android.content.Context

/** Son kullanılan baskı ayarlarını hatırlar (kopya sayısı hariç). */
object SettingsStore {
    private const val FILE = "baski_ayarlari"

    fun load(context: Context): JobSettings {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        fun <T : Enum<T>> enumOf(values: Array<T>, key: String, def: T) =
            values.firstOrNull { it.name == p.getString(key, null) } ?: def
        return JobSettings(
            paper = enumOf(PaperSize.entries.toTypedArray(), "paper", PaperSize.A4),
            color = p.getBoolean("color", true),
            quality = enumOf(PrintQuality.entries.toTypedArray(), "quality", PrintQuality.NORMAL),
            unidirectional = p.getBoolean("unidirectional", false),
            autoRotate = p.getBoolean("autoRotate", true),
            scale = enumOf(ScaleMode.entries.toTypedArray(), "scale", ScaleMode.FIT),
            pagesPerSheet = p.getInt("pagesPerSheet", 1).takeIf { it in listOf(1, 2, 4) } ?: 1,
            duplex = p.getBoolean("duplex", false),
            fillAlign = p.getInt("fillAlign", 0).coerceIn(-1, 1),
        )
    }

    fun save(context: Context, s: JobSettings) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("paper", s.paper.name)
            .putBoolean("color", s.color)
            .putString("quality", s.quality.name)
            .putBoolean("unidirectional", s.unidirectional)
            .putBoolean("autoRotate", s.autoRotate)
            .putString("scale", s.scale.name)
            .putInt("pagesPerSheet", s.pagesPerSheet)
            .putBoolean("duplex", s.duplex)
            .putInt("fillAlign", s.fillAlign)
            .apply()
    }
}

/**
 * Elle çift taraflı baskı ayarı (yazıcıya göre değişir, deneme sayfasıyla belirlenir):
 *  - reverseBacks: arka yüzler ters sırayla gönderilsin (yığın çevrilince sıra tersine dönüyorsa)
 *  - rotateBacks: arka yüzler 180° döndürülsün (arka yüz baş aşağı çıkıyorsa)
 */
object DuplexPrefs {
    private const val FILE = "cift_taraf"
    fun reverseBacks(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("reverse", false)
    fun rotateBacks(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("rotate", false)
    fun isCalibrated(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("calibrated", false)
    fun save(c: Context, reverse: Boolean, rotate: Boolean) {
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("reverse", reverse).putBoolean("rotate", rotate).putBoolean("calibrated", true).apply()
    }
}

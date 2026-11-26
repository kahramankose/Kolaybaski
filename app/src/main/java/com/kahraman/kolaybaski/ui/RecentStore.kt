package com.kahraman.kolaybaski.ui

import android.content.Context

/**
 * Son açılan PDF'ler (ana ekrandaki "Son belgeler"). Yalnızca kalıcı okuma izni alınabilen
 * belgeler (dosya seçiciyle açılanlar) kaydedilir; paylaşımla gelenler sonradan açılamaz.
 */
object RecentStore {
    private const val FILE = "son_belgeler"
    private const val KEY = "liste"
    const val MAX = 6

    data class Item(val uri: String, val name: String)

    fun load(context: Context): List<Item> =
        prefs(context).getString(KEY, "").orEmpty()
            .split('\n')
            .mapNotNull { line ->
                val i = line.indexOf('\t')
                if (i <= 0) null else Item(line.substring(0, i), line.substring(i + 1))
            }

    fun add(context: Context, item: Item) {
        val clean = item.copy(name = item.name.replace('\t', ' ').replace('\n', ' '))
        save(context, (listOf(clean) + load(context).filter { it.uri != clean.uri }).take(MAX))
    }

    fun remove(context: Context, uri: String) = save(context, load(context).filter { it.uri != uri })

    private fun save(context: Context, items: List<Item>) {
        prefs(context).edit().putString(KEY, items.joinToString("\n") { "${it.uri}\t${it.name}" }).apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

package dev.waveplayer

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

enum class Quality(val kbps: Int, val label: String) {
    AUTO(0, "Автоматически — лучшее, что тянет сеть"),
    LOSSLESS(9999, "Без потерь — FLAC (~30 МБ на трек)"),
    HIGH(320, "Высокое — 320 кбит/с"),
    NORMAL(192, "Нормальное — 192 кбит/с"),
    LOW(128, "Экономное — 128 кбит/с"),
    MIN(64, "Минимальное — 64 кбит/с"),
}

object Prefs {
    private lateinit var sp: SharedPreferences
    private lateinit var cm: ConnectivityManager

    fun init(ctx: Context) {
        cm = ctx.getSystemService(ConnectivityManager::class.java)
        sp = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
    }

    var token: String?
        get() = sp.getString("token", null)
        set(v) = sp.edit().putString("token", v).apply()

    var uid: Long
        get() = sp.getLong("uid", 0L)
        set(v) = sp.edit().putLong("uid", v).apply()

    var quality: Quality
        get() = runCatching { Quality.valueOf(sp.getString("quality", null)!!) }.getOrDefault(Quality.HIGH)
        set(v) = sp.edit().putString("quality", v.name).apply()

    /** Размер кэша музыки в мегабайтах. */
    var cacheSizeMb: Long
        get() = sp.getLong("cacheMb", 2048L)
        set(v) = sp.edit().putLong("cacheMb", v).apply()

    /** Скачивать треки из «Мне нравится» на телефон. */
    var downloadLikes: Boolean
        get() = sp.getBoolean("downloadLikes", true)
        set(v) = sp.edit().putBoolean("downloadLikes", v).apply()

    /** Формат файлов при сохранении в «Музыку»: FLAC (без потерь) или MP3. */
    var saveFlac: Boolean
        get() = sp.getBoolean("saveFlac", false)
        set(v) = sp.edit().putBoolean("saveFlac", v).apply()

    /** Всё скачанное (лайки, альбомы, плейлисты) сохранять ещё и файлами в «Музыку». */
    var saveAll: Boolean
        get() = sp.getBoolean("saveAll", false)
        set(v) = sp.edit().putBoolean("saveAll", v).apply()

    /** Показывать текст песни в плеере. */
    var lyrics: Boolean
        get() = sp.getBoolean("lyrics", true)
        set(v) = sp.edit().putBoolean("lyrics", v).apply()

    /** Длительность плавного перехода между треками, секунды (0 — выключено). */
    var crossfadeSec: Int
        get() = sp.getInt("crossfade", 0)
        set(v) = sp.edit().putInt("crossfade", v).apply()

    /** Акцентный цвет интерфейса берётся из обложки текущего трека. */
    var coverColors: Boolean
        get() = sp.getBoolean("coverColors", true)
        set(v) = sp.edit().putBoolean("coverColors", v).apply()

    /** Проверять обновления на GitHub при запуске. */
    var autoUpdate: Boolean
        get() = sp.getBoolean("autoUpdate", true)
        set(v) = sp.edit().putBoolean("autoUpdate", v).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) = sp.edit().putLong("lastUpdateCheck", v).apply()

    /** Выравнивать громкость треков. */
    var normalize: Boolean
        get() = sp.getBoolean("normalize", true)
        set(v) = sp.edit().putBoolean("normalize", v).apply()

    /** Сейчас Wi‑Fi или другая безлимитная сеть. */
    val unmetered: Boolean
        get() = cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true

    /** Оценка скорости сети в бит/с (ставит плеер по реальным загрузкам). */
    var bandwidthEstimate: () -> Long = { 0L }

    /**
     * Реальное качество для воспроизведения. «Автоматически» трафик не экономит:
     * берёт без потерь, если скорость позволяет, иначе 320 или 192 кбит/с.
     */
    val effectiveQuality: Quality
        get() {
            val q = quality
            if (q != Quality.AUTO) return q
            val bps = bandwidthEstimate()
            return when {
                unmetered || bps >= 3_000_000 -> Quality.LOSSLESS
                bps >= 900_000 -> Quality.HIGH
                else -> Quality.NORMAL
            }
        }

    /** Качество для скачивания лайков: скорость тут не важна, поэтому в «Автоматически» — без потерь. */
    val downloadQuality: Quality
        get() = if (quality == Quality.AUTO) Quality.LOSSLESS else quality
}

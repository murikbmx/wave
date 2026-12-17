package dev.waveplayer

import android.media.audiofx.Visualizer
import android.util.Log
import kotlin.math.log10

/**
 * Спектр того, что играет, для визуального эквалайзера — как в LineageOS (экран блокировки
 * SystemUI, плеер Twelve): системный [Visualizer] на звуковой сессии плеера. Система сама
 * отдаёт спектр в такт тому, что звучит. Нужно разрешение RECORD_AUDIO, микрофон не используется.
 */
object Spectrum {
    const val BARS = 32

    /** Новые уровни полос в дБ (0…~45), от низких частот к высоким. Вызывается в главном потоке. */
    var onData: ((FloatArray) -> Unit)? = null

    private var visualizer: Visualizer? = null
    private var session = -1
    private val db = FloatArray(BARS)

    private val listener = object : Visualizer.OnDataCaptureListener {
        override fun onWaveFormDataCapture(v: Visualizer, waveform: ByteArray, samplingRate: Int) = Unit

        override fun onFftDataCapture(v: Visualizer, fft: ByteArray, samplingRate: Int) {
            for (i in 0 until BARS) {
                // Ячейка 0 — постоянная составляющая и Найквист, полосы начинаются с ячейки 1.
                val index = i * 2 + 2
                if (index + 1 >= fft.size) { db[i] = 0f; continue }
                val re = fft[index].toFloat()
                val im = fft[index + 1].toFloat()
                val magnitude = re * re + im * im
                db[i] = if (magnitude > 0f) 10f * log10(magnitude) else 0f
            }
            onData?.invoke(db)
        }
    }

    /** Подключается к звуковой сессии плеера. Вызывать из главного потока. */
    fun start(sessionId: Int) {
        if (visualizer != null && session == sessionId) return
        stop()
        session = sessionId
        visualizer = try {
            Visualizer(sessionId).apply {
                enabled = false
                captureSize = Visualizer.getCaptureSizeRange()[0]
                setDataCaptureListener(listener, Visualizer.getMaxCaptureRate(), false, true)
                enabled = true
            }
        } catch (e: Exception) {
            Log.e("Spectrum", "Visualizer на сессии $sessionId не запустился", e)
            null
        }
    }

    fun stop() {
        visualizer?.run {
            runCatching { enabled = false }
            release()
        }
        visualizer = null
        session = -1
    }
}

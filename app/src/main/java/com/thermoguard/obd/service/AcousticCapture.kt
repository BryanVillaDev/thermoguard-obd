package com.thermoguard.obd.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.thermoguard.obd.core.acoustic.AcousticSpectrum
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Captura de 10 s del microfono para la firma acustica del ventilador. El audio queda solo en memoria el tiempo
 * de calcular el espectro: se guardan el espectro y los picos, nunca el sonido.
 */
object AcousticCapture {
    const val SAMPLE_RATE = 44_100
    const val DURATION_MS = 10_000L

    fun granted(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Null si falta el permiso o el microfono no se pudo abrir (otra app lo tiene, por ejemplo). */
    @SuppressLint("MissingPermission")
    suspend fun capture(ctx: Context): AcousticSpectrum? = withContext(Dispatchers.IO) {
        if (!granted(ctx)) return@withContext null
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return@withContext null
        // UNPROCESSED evita en lo posible el control de ganancia y la supresion de ruido; si no existe, MIC.
        val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4) }
            .getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            ?: runCatching { AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4) }
                .getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            ?: return@withContext null
        val pcm = ShortArray((SAMPLE_RATE * DURATION_MS / 1000).toInt())
        try {
            rec.startRecording()
            var n = 0
            while (n < pcm.size && coroutineContext.isActive) {
                val r = rec.read(pcm, n, minOf(4096, pcm.size - n))
                if (r <= 0) break
                n += r
            }
            if (n < 4096) null else AcousticSpectrum.fromPcm(if (n == pcm.size) pcm else pcm.copyOf(n), SAMPLE_RATE)
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }
}

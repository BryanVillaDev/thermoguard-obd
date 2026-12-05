package com.thermoguard.obd.alerts

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import com.thermoguard.obd.core.alerts.AlertDecision
import com.thermoguard.obd.core.alerts.AlertLevel
import com.thermoguard.obd.core.alerts.AlertMessages
import com.thermoguard.obd.data.preferences.AppSettings
import java.util.Locale

/**
 * Sonido, vibracion, voz y notificacion de alerta. Todo el estado vive en el hilo principal:
 * los metodos publicos solo encolan trabajo, asi se puede llamar desde cualquier hilo.
 * Una alarma critica nunca queda en silencio total: sin sonido, vibra y notifica.
 */
class AlertNotifier(context: Context) {

    private enum class Loop { NONE, ALARM, BEEP }

    private val ctx = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)

    private val alarmAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(alarmAttrs)
        .build()

    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    private var beepRunnable: Runnable? = null
    private var loop = Loop.NONE
    private var vibrationLooping = false
    private var notificationKey: String? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null
    private var released = false

    private val stopOneShot = Runnable { stopSound() }

    fun handle(decision: AlertDecision, simulated: Boolean, settings: AppSettings) {
        main.post { if (!released) apply(decision, simulated, settings) }
    }

    fun stopAll() {
        main.post { clear() }
    }

    fun release() {
        main.post {
            clear()
            released = true
            tone?.release(); tone = null
            tts?.let { runCatching { it.stop(); it.shutdown() } }
            tts = null; ttsReady = false
        }
    }

    fun testSound() {
        main.post { playOnce() }
    }

    fun testVibration() {
        main.post { vibrate(WARNING_PATTERN, repeat = false) }
    }

    fun testVoice() {
        main.post { speak(AlertMessages.CRITICAL) }
    }

    private fun apply(d: AlertDecision, simulated: Boolean, s: AppSettings) {
        if (d.level < AlertLevel.WARNING) { clear(); return }
        val critical = d.level == AlertLevel.CRITICAL
        val lost = d.level == AlertLevel.MONITORING_LOST

        // Sonido continuo mientras la politica lo pida (se corta al reconocer o al desaparecer la condicion).
        val wantLoop = when {
            !d.continuousSound || !s.soundEnabled -> Loop.NONE
            critical -> Loop.ALARM
            lost -> Loop.BEEP
            else -> Loop.NONE
        }
        if (wantLoop != loop) {
            stopSound()
            when (wantLoop) {
                Loop.ALARM -> if (!startPlayer(looping = true)) startBeeps(ToneGenerator.TONE_CDMA_HIGH_L, 700, 1200)
                Loop.BEEP -> startBeeps(ToneGenerator.TONE_PROP_BEEP2, 400, 2500)
                Loop.NONE -> {}
            }
            loop = wantLoop
        }

        // Sin sonido, la alarma continua se sostiene con vibracion (la critica, aunque la vibracion este apagada).
        val wantVibLoop = d.continuousSound && !s.soundEnabled && (critical || s.vibrationEnabled)
        if (wantVibLoop != vibrationLooping) {
            if (wantVibLoop) vibrate(LOOP_PATTERN, repeat = true) else vibrator?.cancel()
            vibrationLooping = wantVibLoop
        }

        if (d.fireNow) {
            if (d.level == AlertLevel.WARNING && s.soundEnabled && loop == Loop.NONE) playOnce()
            if (!vibrationLooping && (s.vibrationEnabled || (critical && !s.soundEnabled))) {
                vibrate(if (critical || lost) CRITICAL_PATTERN else WARNING_PATTERN, repeat = false)
            }
            if (critical && s.ttsEnabled) speak(AlertMessages.CRITICAL)
        }

        val key = "${d.level}|${d.reason}|${d.acknowledged}|$simulated"
        if (d.fireNow || key != notificationKey) {
            notificationKey = key
            notify(Notifications.alert(ctx, d, simulated, reAlert = d.fireNow))
        }
    }

    /** Sonido de advertencia de unos 4 s. */
    private fun playOnce() {
        stopSound()
        if (!startPlayer(looping = false)) startBeeps(ToneGenerator.TONE_CDMA_ABBR_ALERT, 600, 1000, times = 3)
        main.postDelayed(stopOneShot, 4000)
    }

    private fun clear() {
        stopSound()
        if (vibrationLooping) vibrator?.cancel()
        vibrationLooping = false
        tts?.let { runCatching { it.stop() } }
        pendingSpeech = null
        if (notificationKey != null) runCatching { nm.cancel(Notifications.ALERT_ID) }
        notificationKey = null
    }

    private fun notify(n: android.app.Notification) {
        // Sin POST_NOTIFICATIONS el sistema la descarta; nunca debe tumbar la alarma sonora.
        runCatching { nm.notify(Notifications.ALERT_ID, n) }
    }

    private fun startPlayer(looping: Boolean): Boolean {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return false
        return try {
            requestFocus()
            player = MediaPlayer().apply {
                setAudioAttributes(alarmAttrs)
                setDataSource(ctx, uri)
                isLooping = looping
                prepare()
                start()
            }
            true
        } catch (e: Exception) {
            player?.release(); player = null
            false
        }
    }

    /** Pitidos por ToneGenerator en el flujo de alarma; [times] null = hasta stopSound(). */
    private fun startBeeps(toneType: Int, durationMs: Int, periodMs: Long, times: Int? = null) {
        val gen = tone ?: runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()?.also { tone = it } ?: return
        requestFocus()
        var left = times
        val r = object : Runnable {
            override fun run() {
                runCatching { gen.startTone(toneType, durationMs) }
                left = left?.minus(1)
                if (left == null || left!! > 0) main.postDelayed(this, periodMs)
            }
        }
        beepRunnable = r
        r.run()
    }

    private fun stopSound() {
        main.removeCallbacks(stopOneShot)
        beepRunnable?.let { main.removeCallbacks(it) }
        beepRunnable = null
        runCatching { tone?.stopTone() }
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        loop = Loop.NONE
        runCatching { audio.abandonAudioFocusRequest(focusRequest) }
    }

    private fun requestFocus() {
        runCatching { audio.requestAudioFocus(focusRequest) }
    }

    private fun vibrate(pattern: LongArray, repeat: Boolean) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val effect = VibrationEffect.createWaveform(pattern, if (repeat) 0 else -1)
        @Suppress("DEPRECATION")
        runCatching { v.vibrate(effect, alarmAttrs) }
    }

    private fun speak(text: String) {
        pendingSpeech = text
        val t = tts
        if (t == null) {
            tts = try {
                TextToSpeech(ctx) { status -> main.post { onTtsInit(status) } }
            } catch (e: Exception) {
                null
            }
            return
        }
        if (ttsReady) flushSpeech()
    }

    private fun onTtsInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) {
            // Sin motor de voz: se descarta y se reintenta en la proxima alarma.
            runCatching { t.shutdown() }
            tts = null
            pendingSpeech = null
            return
        }
        val co = runCatching { t.setLanguage(Locale.forLanguageTag("es-CO")) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (co < TextToSpeech.LANG_AVAILABLE) runCatching { t.setLanguage(Locale.forLanguageTag("es")) }
        runCatching { t.setAudioAttributes(alarmAttrs) }
        ttsReady = true
        flushSpeech()
    }

    private fun flushSpeech() {
        val text = pendingSpeech ?: return
        pendingSpeech = null
        runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "thermoguard-alert") }
    }

    private companion object {
        val WARNING_PATTERN = longArrayOf(0, 400, 200, 400)
        val CRITICAL_PATTERN = longArrayOf(0, 800, 300, 800, 300, 800)
        val LOOP_PATTERN = longArrayOf(0, 900, 700)
    }
}

package com.thermoguard.obd.service

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Nota por voz desde el hub (sin teclado ni dialogos): reconocimiento del sistema, en el hilo principal.
 * [onResult] recibe el texto, o null si no se entendio, no hay reconocedor o falta el permiso del microfono.
 */
class VoiceNote(private val ctx: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    fun listen(onResult: (String?) -> Unit) = main.post {
        if (!AcousticCapture.granted(ctx) || !SpeechRecognizer.isRecognitionAvailable(ctx)) { onResult(null); return@post }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(ctx).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                onResult(results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() })
                r.destroy(); if (recognizer === r) recognizer = null
            }
            override fun onError(error: Int) { onResult(null); r.destroy(); if (recognizer === r) recognizer = null }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO"))
    }

    fun release() = main.post { recognizer?.destroy(); recognizer = null }
}

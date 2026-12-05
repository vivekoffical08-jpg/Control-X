package com.controlx.input

import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class AndroidVoiceRecognitionService : RecognitionService() {
    private var recognizer: SpeechRecognizer? = null
    private var activeCallback: Callback? = null

    override fun onStartListening(intent: Intent, callback: Callback) {
        activeCallback = callback
        onCancel(callback)

        val created = RecognizerProvider.createExternalRecognizer(applicationContext)
        if (created == null) {
            runCatching { callback.error(SpeechRecognizer.ERROR_CLIENT) }
            return
        }
        recognizer = created
        created.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                runCatching { callback.readyForSpeech(params) }
            }

            override fun onBeginningOfSpeech() {
                runCatching { callback.beginningOfSpeech() }
            }

            override fun onRmsChanged(rmsdB: Float) {
                runCatching { callback.rmsChanged(rmsdB) }
            }

            override fun onBufferReceived(buffer: ByteArray?) {
                runCatching { callback.bufferReceived(buffer) }
            }

            override fun onEndOfSpeech() {
                runCatching { callback.endOfSpeech() }
            }

            override fun onPartialResults(results: Bundle?) {
                runCatching { callback.partialResults(results) }
            }

            override fun onResults(results: Bundle?) {
                runCatching { callback.results(results) }
            }

            override fun onError(error: Int) {
                runCatching { callback.error(error) }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val forwardedIntent = Intent(intent).apply {
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, applicationContext.packageName)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            if (!hasExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL)) {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
            }
            if (!hasExtra(RecognizerIntent.EXTRA_LANGUAGE)) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            }
        }
        runCatching { created.startListening(forwardedIntent) }
            .onFailure {
                runCatching { callback.error(SpeechRecognizer.ERROR_CLIENT) }
            }
    }

    override fun onCancel(callback: Callback) {
        if (activeCallback === callback) activeCallback = null
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    override fun onStopListening(callback: Callback) {
        runCatching { recognizer?.stopListening() }
    }

    override fun onDestroy() {
        runCatching { recognizer?.destroy() }
        recognizer = null
        super.onDestroy()
    }
}

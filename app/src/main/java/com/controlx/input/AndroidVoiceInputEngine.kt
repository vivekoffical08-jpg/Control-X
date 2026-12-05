package com.controlx.input

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class AndroidVoiceInputEngine(
    context: Context,
) : VoiceInputEngine {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var listener: VoiceInputEngine.Listener? = null
    private var latestPartial: String? = null

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    private fun createFreshRecognizer(): SpeechRecognizer? {
        runCatching { recognizer?.destroy() }
        recognizer = null
        val created = RecognizerProvider.createExternalRecognizer(appContext) ?: return null
        latestPartial = null
        created.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!text.isNullOrEmpty()) {
                    latestPartial = text
                    listener?.onPartialResult(text)
                }
            }

            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: latestPartial
                if (!text.isNullOrEmpty()) listener?.onFinalResult(text)
                else listener?.onError("Speech recognition returned no result.")
            }

            override fun onError(error: Int) {
                val fallback = latestPartial?.takeIf { it.isNotBlank() }
                if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                    fallback != null
                ) {
                    listener?.onFinalResult(fallback)
                } else {
                    listener?.onError(RecognizerProvider.humanReadableError(error))
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer = created
        return created
    }

    override fun start(listener: VoiceInputEngine.Listener) {
        runOnMain {
            this.listener = listener
            val activeRecognizer = createFreshRecognizer()
            if (activeRecognizer == null) {
                listener.onError("Speech recognition is unavailable on this device.")
                return@runOnMain
            }
            activeRecognizer.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                },
            )
        }
    }

    override fun stop() {
        runOnMain {
            runCatching { recognizer?.cancel() }
            listener = null
        }
    }

    fun destroy() {
        runOnMain {
            runCatching { recognizer?.destroy() }
            recognizer = null
            listener = null
        }
    }
}

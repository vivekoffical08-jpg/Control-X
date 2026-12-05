package com.controlx.input

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class VoiceInputManager(
    context: Context,
    private val onDeviceOnly: Boolean = false,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var partialCallback: (String) -> Unit = {}
    private var finalCallback: (String) -> Unit = {}
    private var errorCallback: (Int) -> Unit = {}
    private var latestPartialTranscript: String? = null
    private var completedTurn = false

    fun isAvailable(): Boolean =
        RecognizerProvider.isAnyRecognizerAvailable(appContext) ||
            (onDeviceOnly && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext))

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    private fun createFreshRecognizer(): SpeechRecognizer? {
        runCatching { recognizer?.destroy() }
        recognizer = null

        val useOnDevice = onDeviceOnly &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)

        val created = if (useOnDevice) {
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext) }.getOrNull()
                ?: RecognizerProvider.createExternalRecognizer(appContext)
        } else {
            RecognizerProvider.createExternalRecognizer(appContext)
        } ?: return null

        latestPartialTranscript = null
        completedTurn = false

        created.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (recognizer !== created || completedTurn) return
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!text.isNullOrEmpty()) {
                    latestPartialTranscript = text
                    partialCallback(text)
                }
            }

            override fun onResults(results: Bundle?) {
                if (recognizer !== created || completedTurn) return
                completedTurn = true
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: latestPartialTranscript?.takeIf { it.isNotBlank() }
                if (text.isNullOrBlank()) {
                    errorCallback(SpeechRecognizer.ERROR_NO_MATCH)
                } else {
                    finalCallback(text)
                }
            }

            override fun onError(error: Int) {
                if (recognizer !== created || completedTurn) return
                completedTurn = true
                val partial = latestPartialTranscript?.takeIf { it.isNotBlank() }
                if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                    partial != null
                ) {
                    finalCallback(partial)
                    return
                }
                if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    runCatching { created.destroy() }
                    if (recognizer === created) recognizer = null
                }
                errorCallback(error)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer = created
        return created
    }

    fun startListening(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (Int) -> Unit,
    ) {
        runOnMain {
            partialCallback = onPartial
            finalCallback = onFinal
            errorCallback = onError

            val activeRecognizer = createFreshRecognizer()
            if (activeRecognizer == null) {
                onError(SpeechRecognizer.ERROR_CLIENT)
                return@runOnMain
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            }
            val started = runCatching {
                activeRecognizer.startListening(intent)
                true
            }.getOrDefault(false)
            if (!started) {
                destroy()
                onError(SpeechRecognizer.ERROR_CLIENT)
            }
        }
    }

    fun stopListening() {
        destroy()
    }

    fun destroy() {
        runOnMain {
            partialCallback = {}
            finalCallback = {}
            errorCallback = {}
            latestPartialTranscript = null
            completedTurn = true
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }
}

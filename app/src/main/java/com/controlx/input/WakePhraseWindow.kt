package com.controlx.input

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer

/** A user-started, time-limited listening window on the visible dashboard. */
class WakePhraseWindow(context: Context) {
    private val input = VoiceInputManager(context, onDeviceOnly = true)
    private val handler = Handler(Looper.getMainLooper())
    private var completion: ((Boolean, String) -> Unit)? = null
    private val phrase = Regex("""(?i)^hey[ ,]+control[ -]+(?:x|ex)[.!?]*$""")

    fun start(onFinish: (Boolean, String) -> Unit) {
        stop()
        completion = onFinish
        handler.postDelayed({ finish(false, "Wake phrase window ended.") }, 60_000)
        listen()
    }

    private fun listen() {
        if (completion == null) return
        runCatching {
            input.startListening(
                onPartial = {},
                onFinal = { words ->
                    if (phrase.matches(words.trim())) finish(true, "") else retry()
                },
                onError = { error ->
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> retry()
                        else -> finish(false, RecognizerProvider.humanReadableError(error) + " Tap Ask Control X.")
                    }
                },
            )
        }.onFailure { finish(false, "Could not start on-device listening.") }
    }

    private fun retry() {
        input.stopListening()
        handler.postDelayed({ listen() }, 350)
    }

    private fun finish(matched: Boolean, message: String) {
        val callback = completion
        stop()
        callback?.invoke(matched, message)
    }

    fun stop() {
        completion = null
        handler.removeCallbacksAndMessages(null)
        input.stopListening()
    }
}

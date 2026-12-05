package com.controlx.overlay

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

internal class AssistantSpeech(context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pending: String? = null
    private var ready: Boolean? = null
    private var replyId = 0L
    private var onSpoken: (() -> Unit)? = null
    private var closed = false
    private val engine = TextToSpeech(context.applicationContext) { status ->
        mainHandler.post { onInitialized(status) }
    }

    fun speak(text: String, onSpoken: (() -> Unit)?) {
        replyId++
        pending = text
        this.onSpoken = onSpoken
        speakPending()
    }

    fun stop() {
        pending = null
        onSpoken = null
        replyId++
        if (ready == true) engine.stop()
    }

    fun close() {
        stop()
        closed = true
        engine.shutdown()
    }

    private fun fireCallbackFor(utteranceId: String) {
        if (utteranceId == replyId.toString()) {
            val callback = onSpoken
            onSpoken = null
            callback?.invoke()
        }
    }

    private fun onInitialized(status: Int) {
        if (closed) return
        ready = status == TextToSpeech.SUCCESS
        if (ready == true) {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit

                override fun onDone(utteranceId: String) {
                    mainHandler.post { fireCallbackFor(utteranceId) }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String) {
                    mainHandler.post { fireCallbackFor(utteranceId) }
                }

                override fun onError(utteranceId: String, errorCode: Int) {
                    mainHandler.post { fireCallbackFor(utteranceId) }
                }
            })
        }
        speakPending()
    }

    private fun speakPending() {
        val available = ready ?: return
        val text = pending ?: return
        pending = null
        if (!available || engine.speak(
                text.take(TextToSpeech.getMaxSpeechInputLength()),
                TextToSpeech.QUEUE_FLUSH,
                null,
                replyId.toString(),
            ) != TextToSpeech.SUCCESS
        ) {
            val callback = onSpoken
            onSpoken = null
            callback?.invoke()
        }
    }
}

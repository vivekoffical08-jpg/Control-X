package com.controlx.assistant

import android.service.voice.VoiceInteractionService

class ControlXVoiceService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        isServiceReady = true
    }

    override fun onShutdown() {
        isServiceReady = false
        super.onShutdown()
    }

    companion object {
        @Volatile
        var isServiceReady: Boolean = false
            private set

        @Volatile
        var lastSessionShowMs: Long = 0L
            internal set
    }
}

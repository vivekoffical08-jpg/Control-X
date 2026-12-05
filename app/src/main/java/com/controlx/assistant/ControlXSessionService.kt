package com.controlx.assistant

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.controlx.overlay.OverlayControllerService

class ControlXSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(bundle: Bundle?): VoiceInteractionSession =
        ControlXVoiceSession(this)
}

class ControlXVoiceSession(context: android.content.Context) :
    VoiceInteractionSession(context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val deferredHide = Runnable {
        runCatching { hide() }
    }
    private var lastTriggerElapsedMs = 0L

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, flags: Int) {
        super.onShow(args, flags)
        ControlXVoiceService.lastSessionShowMs = System.currentTimeMillis()
        launchAssistUi()
    }

    override fun onHide() {
        mainHandler.removeCallbacks(deferredHide)
        lastTriggerElapsedMs = 0L
        super.onHide()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(deferredHide)
        super.onDestroy()
    }

    private fun launchAssistUi() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTriggerElapsedMs < 500L) return
        lastTriggerElapsedMs = now
        mainHandler.removeCallbacks(deferredHide)

        val assistIntent = Intent(context, AssistTriggerActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        val launchedViaSession = runCatching {
            startAssistantActivity(assistIntent)
            true
        }.getOrDefault(false)

        if (!launchedViaSession) {
            val startedDirect = runCatching {
                context.startActivity(assistIntent)
                true
            }.getOrDefault(false)
            if (!startedDirect && Settings.canDrawOverlays(context)) {
                runCatching { OverlayControllerService.start(context) }
            }
        }

        // Allow ActivityTaskManager to bind AssistTriggerActivity before dismissing the headless session.
        mainHandler.postDelayed(deferredHide, 400L)
    }
}

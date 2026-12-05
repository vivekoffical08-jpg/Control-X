package com.controlx.assistant

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

class ControlXSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(bundle: Bundle?): VoiceInteractionSession =
        ControlXVoiceSession(this)
}

class ControlXVoiceSession(context: android.content.Context) :
    VoiceInteractionSession(context) {

    private var lastTriggerElapsedMs = 0L

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        setUiEnabled(false)
    }

    override fun onHandleAssist(
        data: Bundle?,
        structure: AssistStructure?,
        content: AssistContent?,
    ) {
        super.onHandleAssist(data, structure, content)
        triggerAssistant()
    }

    override fun onShow(args: Bundle?, flags: Int) {
        super.onShow(args, flags)
        triggerAssistant()
    }

    override fun onHide() {
        super.onHide()
        lastTriggerElapsedMs = 0L
    }

    private fun triggerAssistant() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTriggerElapsedMs < 600L) {
            hide()
            return
        }
        lastTriggerElapsedMs = now

        val intent = Intent(context, AssistTriggerActivity::class.java)
        val launched = runCatching {
            startAssistantActivity(intent)
            true
        }.getOrDefault(false)
        if (!launched) {
            runCatching {
                context.startActivity(
                    Intent(context, AssistTriggerActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        hide()
    }
}

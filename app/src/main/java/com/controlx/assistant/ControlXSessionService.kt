package com.controlx.assistant

import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

class ControlXSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(bundle: Bundle?): VoiceInteractionSession =
        ControlXVoiceSession(this)
}

class ControlXVoiceSession(context: android.content.Context) :
    VoiceInteractionSession(context) {

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        setUiEnabled(false)
    }

    override fun onShow(args: Bundle?, flags: Int) {
        super.onShow(args, flags)
        try {
            startAssistantActivity(Intent(context, AssistTriggerActivity::class.java))
        } finally {
            hide()
        }
    }
}

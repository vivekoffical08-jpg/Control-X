package com.controlx.assistant

import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.controlx.MainActivity
import com.controlx.overlay.OverlayControllerService
import com.controlx.platform.PermissionRepository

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
        launchAssistant()
    }

    private fun launchAssistant() {
        val permissions = PermissionRepository(context).snapshot()
        val launchedDirectly = if (permissions.microphoneGranted && permissions.overlayGranted) {
            runCatching {
                OverlayControllerService.start(context)
                true
            }.getOrDefault(false)
        } else {
            false
        }

        if (!launchedDirectly) {
            runCatching {
                val intent = Intent(context, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_LAUNCH_OVERLAY
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }
        hide()
    }
}

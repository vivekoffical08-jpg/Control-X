package com.controlx.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.WindowManager
import com.controlx.overlay.OverlayController
import java.util.Locale

class AssistTriggerActivity : Activity() {
    companion object {
        const val EXTRA_USE_SYSTEM_VOICE = "com.controlx.extra.USE_SYSTEM_VOICE"
        private const val REQUEST_MIC_PERMISSION = 1
        private const val REQUEST_SYSTEM_VOICE = 2
    }

    private var controller: OverlayController? = null
    private var waitingForPermission = false
    private var waitingForSystemVoice = false
    private var pendingSystemVoiceStart = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xff0b1121.toInt()
        window.navigationBarColor = 0xff10182a.toInt()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        waitingForPermission = savedInstanceState?.getBoolean("waiting_perm") == true
        waitingForSystemVoice = savedInstanceState?.getBoolean("waiting_voice") == true
        pendingSystemVoiceStart = intent?.getBooleanExtra(EXTRA_USE_SYSTEM_VOICE, false) == true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_USE_SYSTEM_VOICE, false)) {
            pendingSystemVoiceStart = true
        }
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (controller == null && !isFinishing) {
                val current = OverlayController(this)
                current.keepVisibleForSwitch = {
                    isInPictureInPictureMode || (packageManager.hasSystemFeature(
                        PackageManager.FEATURE_PICTURE_IN_PICTURE,
                    ) && runCatching {
                        enterPictureInPictureMode(
                            android.app.PictureInPictureParams.Builder()
                                .setAspectRatio(android.util.Rational(16, 9))
                                .build(),
                        )
                    }.getOrDefault(false))
                }
                current.onOverlayVisibilityChanged = { visible ->
                    if (!visible && !waitingForSystemVoice) finish()
                }
                current.onSystemVoiceFallbackRequested = {
                    launchSystemVoiceDialog()
                }
                controller = current
                if (!current.show()) {
                    finish()
                    return
                }
            }
            if (pendingSystemVoiceStart && !waitingForSystemVoice) {
                pendingSystemVoiceStart = false
                launchSystemVoiceDialog()
            }
        } else if (!waitingForPermission) {
            waitingForPermission = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC_PERMISSION)
        }
    }

    private fun launchSystemVoiceDialog() {
        if (waitingForSystemVoice || isFinishing) return
        val voiceIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a command for Control X")
        }
        waitingForSystemVoice = true
        val launched = runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(voiceIntent, REQUEST_SYSTEM_VOICE)
            true
        }.getOrDefault(false)
        if (!launched) {
            waitingForSystemVoice = false
            controller?.notifyVoiceFallbackUnavailable()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SYSTEM_VOICE) {
            waitingForSystemVoice = false
            if (resultCode == RESULT_OK) {
                val spoken = data
                    ?.getStringArrayListExtra(RecognizerIntent.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!spoken.isNullOrEmpty()) {
                    controller?.submitExternalTranscript(spoken)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("waiting_perm", waitingForPermission)
        outState.putBoolean("waiting_voice", waitingForSystemVoice)
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(
        code: Int,
        permissions: Array<out String>,
        results: IntArray,
    ) {
        super.onRequestPermissionsResult(code, permissions, results)
        waitingForPermission = false
        if (code == REQUEST_MIC_PERMISSION && results.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            finish()
        }
    }

    override fun onPictureInPictureModeChanged(
        inPip: Boolean,
        config: android.content.res.Configuration,
    ) {
        super.onPictureInPictureModeChanged(inPip, config)
        controller?.setCompact(inPip)
    }

    override fun onStop() {
        if (!waitingForPermission && !waitingForSystemVoice && !isChangingConfigurations) {
            controller?.onOverlayVisibilityChanged = null
            controller?.destroy()
            controller = null
            finish()
        }
        super.onStop()
    }
}

package com.controlx.input

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

internal object RecognizerProvider {
    private val preferredPackages = listOf(
        "com.google.android.tts",
        "com.google.android.as",
        "com.google.android.googlequicksearchbox",
        "com.samsung.android.bixby.agent",
    )

    fun externalServices(context: Context): List<ComponentName> {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val pm = context.packageManager
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, 0)
        }
        return resolved
            .mapNotNull { it.serviceInfo }
            .filter { it.packageName != context.packageName && it.enabled }
            .map { ComponentName(it.packageName, it.name) }
    }

    fun findExternalComponent(context: Context): ComponentName? {
        val candidates = externalServices(context)
        if (candidates.isEmpty()) return null
        for (pkg in preferredPackages) {
            candidates.firstOrNull { it.packageName == pkg }?.let { return it }
        }
        return candidates.firstOrNull()
    }

    fun isAnyRecognizerAvailable(context: Context): Boolean =
        findExternalComponent(context) != null ||
            SpeechRecognizer.isRecognitionAvailable(context)

    fun createExternalRecognizer(context: Context): SpeechRecognizer? {
        val component = findExternalComponent(context)
        if (component != null) {
            return runCatching {
                SpeechRecognizer.createSpeechRecognizer(context, component)
            }.getOrNull()
        }
        return if (SpeechRecognizer.isRecognitionAvailable(context)) {
            runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        } else {
            null
        }
    }

    fun humanReadableError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error (code $error)."
        SpeechRecognizer.ERROR_CLIENT -> "Speech service unavailable on this phone (code $error)."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Grant Microphone permission (code $error)."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Speech recognition needs internet or an offline voice pack (code $error)."
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech heard. Speak clearly and try again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer was busy. Tap Speak again."
        SpeechRecognizer.ERROR_SERVER -> "Speech server error (code $error)."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't hear anything. Tap Speak and try again."
        else -> "Speech recognition failed (code $error)."
    }

    fun shouldTrySystemDialogFallback(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_CLIENT ||
            error == SpeechRecognizer.ERROR_SERVER ||
            error == 11 ||
            error == 12 ||
            error == 13
}

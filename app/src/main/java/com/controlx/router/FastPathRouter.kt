package com.controlx.router

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.AlarmClock
import android.provider.Settings
import android.text.format.DateUtils
import android.net.Uri
import android.content.IntentFilter
import android.os.BatteryManager
import com.controlx.accessibility.ControlAccessibilityService
import com.controlx.domain.ScrollDirection
import com.controlx.domain.ActionId
import com.controlx.domain.ActionRequest
import com.controlx.domain.FastPathResult
import com.controlx.domain.RequestSource
import com.controlx.domain.VolumeDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.controlx.security.SensitiveActionPolicy
import com.controlx.security.SensitiveActionDecision
import android.app.admin.DevicePolicyManager
import android.content.ComponentName

class FastPathRouter(private val context: Context) {
    private val sensitiveActionPolicy = SensitiveActionPolicy()
    private val audioManager by lazy {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    private val cameraManager by lazy {
        context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    }

    suspend fun route(command: String): FastPathResult = withContext(Dispatchers.Default) {
        when (val sensitive = sensitiveActionPolicy.evaluate(command)) {
            is SensitiveActionDecision.Blocked -> {
                return@withContext FastPathResult.Error(sensitive.reason)
            }
            SensitiveActionDecision.Allowed -> Unit
        }
        val started = System.nanoTime()
        val trimmedRaw = command.trim()
        val normalized = OfflineCommandParser.normalizeSpokenCommand(trimmedRaw).lowercase()
        val offlineCommand = OfflineCommandParser.parse(trimmedRaw)
        val targeted = TargetedCommand.parse(trimmedRaw)
        val result = when {
            offlineCommand != null -> executeOfflineCommand(offlineCommand)
            targeted != null -> if (targeted.playback) {
                MediaPlaybackController.playInApp(context, targeted)
            } else {
                AppActionDispatcher.searchInApp(context, targeted.app, targeted.query)
            }
            normalized.matches(Regex("""^(close|exit)\b.*""")) ->
                if (ControlAccessibilityService.performGlobalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME,
                    )
                ) FastPathResult.Executed("Returned Home.", 0)
                else launch(Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) })
            normalized.matches(Regex("""^(go )?home$""")) ->
                if (ControlAccessibilityService.performGlobalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME,
                    )
                ) FastPathResult.Executed("Home opened.", 0)
                else launch(Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME) })
            normalized.matches(Regex("""^(go )?back$""")) ->
                if (ControlAccessibilityService.performGlobalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK,
                    )
                ) FastPathResult.Executed("Back completed.", 0)
                else FastPathResult.Error("Enable Accessibility to use Back.")
            normalized.matches(Regex("""^(open )?recents$""")) ->
                if (ControlAccessibilityService.performGlobalAction(
                        android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS,
                    )
                ) FastPathResult.Executed("Recents opened.", 0)
                else FastPathResult.Error("Enable Accessibility to use Recents.")
            normalized.contains("quick settings") ->
                globalNavigation(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS,
                    "Quick Settings",
                )
            normalized.contains("notifications") ||
                normalized.contains("notification panel") ->
                globalNavigation(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
                    "Notifications",
                )
            normalized.matches(Regex("""^(?:search|find)\s+(.+?)\s+(?:on|in)\s+([a-z0-9 ._-]+)$""")) -> {
                val match = Regex("""^(?:search|find)\s+(.+?)\s+(?:on|in)\s+([a-z0-9 ._-]+)$""")
                    .find(normalized)
                val query = match?.groupValues?.get(1).orEmpty()
                val app = match?.groupValues?.get(2).orEmpty()
                AppActionDispatcher.searchInApp(context, app, query)
            }
            normalized.matches(Regex("""^(search|google|look up|find)\b.*""")) ->
                searchInternet(normalized)
            normalized.matches(Regex("""^(play)\b.*""")) ->
                playMedia(normalized)
            normalized.matches(Regex("""^(call|dial)\b.*""")) ->
                dialCommand(normalized)
            normalized.matches(Regex("""^(type|write)\b.*""")) ->
                typeTextCommand(trimmedRaw)
            normalized.matches(Regex("""^(lock|lock screen)$""")) ->
                lockScreen()
            normalized.contains("screenshot") ||
                normalized.contains("take screen") ->
                globalNavigation(
                    android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT,
                    "Screenshot captured",
                )
            normalized.contains("scroll up") ->
                coordinateScroll(ScrollDirection.UP, "Scrolled up.")
            normalized.contains("scroll down") ->
                coordinateScroll(ScrollDirection.DOWN, "Scrolled down.")
            normalized.contains("scroll left") ->
                coordinateScroll(ScrollDirection.LEFT, "Scrolled left.")
            normalized.contains("scroll right") ->
                coordinateScroll(ScrollDirection.RIGHT, "Scrolled right.")
            normalized.contains("flashlight") ||
                normalized.contains("torch") ->
                setTorch(normalized.contains("on") || normalized.contains("enable"))
            isSimpleOpenAppCommand(normalized) ->
                openAppCommand(normalized)
            normalized.contains("wifi") ->
                launchSettings(Settings.Panel.ACTION_WIFI)
            normalized.contains("bluetooth") ->
                launchSettings(Settings.ACTION_BLUETOOTH_SETTINGS)
            normalized.contains("brightness") ->
                launchSettings(Settings.ACTION_DISPLAY_SETTINGS)
            normalized.contains("hotspot") ||
                normalized.contains("tether") ->
                launchHotspot(normalized)
            normalized.contains("do not disturb") ||
                normalized.contains("dnd") ->
                launchSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            normalized.contains("set alarm") || normalized.contains("alarm at") ->
                setAlarm(normalized)
            normalized.contains("set timer") || normalized.contains("timer for") ->
                setTimer(normalized)
            normalized.contains("battery") ->
                batteryStatus()
            normalized.contains("volume") ->
                adjustVolumeByCommand(normalized)
            else -> FastPathResult.Unhandled
        }

        if (result is FastPathResult.Executed) {
            result.copy(latencyMs = (System.nanoTime() - started) / 1_000_000)
        } else {
            result
        }
    }

    private suspend fun executeOfflineCommand(command: OfflineCommand): FastPathResult =
        when (command) {
            is OfflineCommand.Call -> dialQuery(command.target)
            is OfflineCommand.WhatsAppMessage ->
                AppActionDispatcher.whatsappMessage(context, command.recipient, command.message)
            is OfflineCommand.DraftSms -> draftSms(command.recipient, command.message)
            is OfflineCommand.DraftEmail ->
                AppActionDispatcher.draftEmail(context, command.recipient, command.subject, command.body)
            is OfflineCommand.MapsAction ->
                AppActionDispatcher.mapsAction(context, command.query, command.navigate)
            is OfflineCommand.OpenCamera -> AppActionDispatcher.openCamera(context, command.video)
            is OfflineCommand.CreateCalendarEvent ->
                AppActionDispatcher.createCalendarEvent(context, command.title, null)
            is OfflineCommand.OpenAppAndShareText ->
                AppActionDispatcher.shareTextInApp(context, command.appQuery, command.text)
            is OfflineCommand.OpenAppAndType -> {
                if (ControlAccessibilityService.isActive()) {
                    if (!launchApp(command.appQuery)) {
                        FastPathResult.Error("No installed app matched '${command.appQuery}'.")
                    } else {
                        kotlinx.coroutines.delay(900)
                        if (ControlAccessibilityService.activeInstance()?.typeIntoFocusedNode(command.text) == true) {
                            FastPathResult.Executed("Opened ${command.appQuery} and entered text.", 0)
                        } else {
                            FastPathResult.Executed(
                                "Opened ${command.appQuery}. Tap an input field or ask me to share text instead.",
                                0,
                            )
                        }
                    }
                } else {
                    AppActionDispatcher.shareTextInApp(context, command.appQuery, command.text)
                }
            }
            is OfflineCommand.OpenAppAndScroll -> {
                if (!ControlAccessibilityService.isActive()) {
                    FastPathResult.Error(
                        "Enable Optional Screen Automation in Settings to scroll inside ${command.appQuery}.",
                    )
                } else if (!launchApp(command.appQuery)) {
                    FastPathResult.Error("No installed app matched '${command.appQuery}'.")
                } else {
                    kotlinx.coroutines.delay(850)
                    if (ControlAccessibilityService.scroll(command.direction)) {
                        FastPathResult.Executed("Opened ${command.appQuery} and scrolled ${command.direction.name.lowercase()}.", 0)
                    } else {
                        FastPathResult.Error("No scrollable view found in ${command.appQuery}.")
                    }
                }
            }
        }

    fun launchApp(query: String): Boolean {
        return AppLauncher.launch(context, query)
    }

    fun setTorch(enabled: Boolean): FastPathResult {
        val cameraId = cameraManager.cameraIdList.firstOrNull {
            cameraManager.getCameraCharacteristics(it)
                .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return FastPathResult.Error("No torch-capable camera found.")
        return try {
            cameraManager.setTorchMode(cameraId, enabled)
            FastPathResult.Executed(
                if (enabled) "Flashlight on." else "Flashlight off.",
                0,
            )
        } catch (error: Exception) {
            FastPathResult.Error(error.message ?: "Unable to control flashlight.")
        }
    }

    fun adjustVolume(
        stream: Int,
        direction: VolumeDirection,
    ) {
        val adjustment = if (direction == VolumeDirection.UP) {
            AudioManager.ADJUST_RAISE
        } else {
            AudioManager.ADJUST_LOWER
        }
        audioManager.adjustStreamVolume(
            stream,
            adjustment,
            AudioManager.FLAG_SHOW_UI,
        )
    }

    fun setExactVolume(stream: Int, percent: Int): FastPathResult {
        val bounded = percent.coerceIn(0, 100)
        val max = audioManager.getStreamMaxVolume(stream)
        val index = (bounded * max / 100.0).toInt()
        audioManager.setStreamVolume(stream, index, AudioManager.FLAG_SHOW_UI)
        return FastPathResult.Executed("Volume set to $bounded%.", 0)
    }

    private fun adjustVolumeByCommand(normalized: String): FastPathResult {
        val stream = when {
            normalized.contains("ring") -> AudioManager.STREAM_RING
            normalized.contains("alarm") -> AudioManager.STREAM_ALARM
            else -> AudioManager.STREAM_MUSIC
        }
        val direction = if (normalized.contains("down") || normalized.contains("lower")) {
            VolumeDirection.DOWN
        } else {
            VolumeDirection.UP
        }
        val percentMatch = Regex("""(?i)(?:set|to)\s*(\d{1,3})(?:\s*%|\s*percent)?""")
            .find(normalized)
        val percent = percentMatch?.groupValues?.get(1)?.toIntOrNull()
        return if (percent != null) {
            setExactVolume(stream, percent)
        } else {
            adjustVolume(stream, direction)
            FastPathResult.Executed("Volume adjusted.", 0)
        }
    }

    private fun isSimpleOpenAppCommand(normalized: String): Boolean {
        val query = Regex("""^(?:open|launch)\s+(.+)$""")
            .find(normalized)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?: return false
        return !isCompoundTaskClause(query)
    }

    private fun openAppCommand(normalized: String): FastPathResult {
        val query = Regex("""(?i)^(?:open|launch)\s+(.+)$""")
            .find(normalized)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?: return FastPathResult.Unhandled
        return if (launchApp(query)) {
            FastPathResult.Executed("Opened $query.", 0)
        } else {
            FastPathResult.Unhandled
        }
    }

    companion object {
        private val COMPOUND_CONNECTOR_REGEX = Regex(
            """(?i)\b(?:and|then|to|on|in|for|search|find|message|send|play|call|scroll|tap|click|post|comment|order|book|check|turn)\b|,""",
        )

        fun isCompoundTaskClause(trailingText: String): Boolean =
            COMPOUND_CONNECTOR_REGEX.containsMatchIn(trailingText.trim())
    }

    fun searchWebQuery(query: String): FastPathResult {
        val trimmed = query.trim().takeIf { it.isNotEmpty() }
            ?: return FastPathResult.Error("Say 'search for' followed by a topic.")
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=${Uri.encode(trimmed)}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launch(intent, "Opened browser search for '$trimmed'.")
    }

    private fun searchInternet(normalized: String): FastPathResult {
        val query = Regex("""(?i)^(?:search|google|look up|find)(?:\s+(?:for|about|on))?\s+(.+)""")
            .find(normalized)
            ?.groupValues
            ?.get(1)
            ?.trim()
            .orEmpty()
        return searchWebQuery(query)
    }

    private fun globalNavigation(action: Int, message: String): FastPathResult =
        if (ControlAccessibilityService.performGlobalAction(action)) {
            FastPathResult.Executed(message, 0)
        } else {
            FastPathResult.Error("Enable optional Screen Automation in Settings to use $message.")
        }

    fun lockDeviceScreen(): FastPathResult = lockScreen()

    private fun lockScreen(): FastPathResult {
        val policyManager =
            context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val component = ComponentName(
            context,
            com.controlx.admin.ControlXDeviceAdminReceiver::class.java,
        )
        if (policyManager.isAdminActive(component)) {
            return try {
                policyManager.lockNow()
                FastPathResult.Executed("Screen locked through Device Admin.", 0)
            } catch (error: Exception) {
                FastPathResult.Error(error.message ?: "Unable to lock the screen.")
            }
        }
        return if (ControlAccessibilityService.isActive()) {
            globalNavigation(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN,
                "Screen locked",
            )
        } else {
            FastPathResult.Error(
                "Enable Device Admin in Control X Settings to lock screen safely without Accessibility.",
            )
        }
    }

    private fun coordinateScroll(direction: ScrollDirection, message: String): FastPathResult =
        if (ControlAccessibilityService.scroll(direction)) {
            FastPathResult.Executed(message, 0)
        } else {
            FastPathResult.Error("Enable optional Screen Automation and keep a scrollable screen visible.")
        }

    fun dialQuery(query: String): FastPathResult {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            return FastPathResult.Error("Say 'call' or 'dial' followed by a name or number.")
        }
        val isPhoneNumber = trimmed.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
            .let { it.count(Char::isDigit) >= 6 || (it.startsWith("*") && it.endsWith("#")) }
        if (!isPhoneNumber && !ContactCaller.hasContactsPermission(context)) {
            return FastPathResult.Error(
                "Grant Contacts permission to call '$trimmed' by name, or dial a phone number directly.",
            )
        }
        if (ContactCaller.dial(context, trimmed)) {
            return FastPathResult.Executed("Dialer opened for $trimmed.", 0)
        }
        val matches = if (!isPhoneNumber) ContactCaller.ambiguousNames(context, trimmed) else emptyList()
        return if (matches.size > 1) {
            FastPathResult.Error(
                "Multiple contacts match '$trimmed': ${matches.joinToString(", ")}. Say the full name.",
            )
        } else {
            FastPathResult.Error("No matching contact or valid phone number found for '$trimmed'.")
        }
    }

    fun draftSms(recipientQuery: String, messageBody: String?): FastPathResult {
        val trimmed = recipientQuery.trim()
        if (trimmed.isBlank()) {
            return FastPathResult.Error("Specify a recipient name or phone number.")
        }
        val isPhoneNumber = trimmed.filter { it.isDigit() || it == '+' }.length >= 6
        if (!isPhoneNumber && !ContactCaller.hasContactsPermission(context)) {
            return FastPathResult.Error(
                "Grant Contacts permission to message a contact by name.",
            )
        }
        return if (ContactCaller.draftSms(context, trimmed, messageBody)) {
            FastPathResult.Executed("SMS draft opened for $trimmed.", 0)
        } else {
            FastPathResult.Error("No matching contact or valid phone number found.")
        }
    }

    private fun dialCommand(normalized: String): FastPathResult {
        val query = Regex("""(?i)^(?:call|dial)\s+(.+)$""")
            .find(normalized)
            ?.groupValues
            ?.get(1)
            ?.trim()
            .orEmpty()
        return dialQuery(query)
    }

    private fun typeTextCommand(command: String): FastPathResult {
        val text = Regex("""(?i)^(?:type|write)\s+(.+)$""")
            .find(command)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: return FastPathResult.Error("Say 'type' followed by the text to enter.")
        return if (ControlAccessibilityService.activeInstance()?.typeIntoFocusedNode(text) == true) {
            FastPathResult.Executed("Text entered in the focused field.", 0)
        } else {
            FastPathResult.Error(
                "Text was not entered. Check optional Screen Automation, the focused field, and sensitive-screen protections.",
            )
        }
    }

    fun playMediaQuery(query: String): FastPathResult {
        val trimmed = query.trim()
        TargetedCommand.parse("play $trimmed")?.let { return MediaPlaybackController.playInApp(context, it) }
        return if (trimmed.isNotBlank() && MediaPlaybackController.play(context, trimmed)) {
            FastPathResult.Executed("Opened media search for $trimmed.", 0)
        } else {
            FastPathResult.Error("No supported media app or browser could open the request.")
        }
    }

    private fun playMedia(normalized: String): FastPathResult {
        val query = Regex("""(?i)^play\s+(.+)$""")
            .find(normalized)
            ?.groupValues
            ?.get(1)
            ?.trim()
            .orEmpty()
        return playMediaQuery(query)
    }

    private fun batteryStatus(): FastPathResult {
        val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return FastPathResult.Error("Battery status is unavailable.")
        val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val charging = status.getIntExtra(BatteryManager.EXTRA_STATUS, -1) in
            listOf(BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL)
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
        return if (percent >= 0) {
            FastPathResult.Executed(
                "Battery is $percent percent${if (charging) " and charging" else ""}.",
                0,
            )
        } else {
            FastPathResult.Error("Battery percentage is unavailable.")
        }
    }

    suspend fun openSettingsTarget(target: String): FastPathResult =
        when (target.trim().lowercase()) {
            "wifi", "wi-fi" -> launchSettings(Settings.Panel.ACTION_WIFI)
            "bluetooth" -> launchSettings(Settings.ACTION_BLUETOOTH_SETTINGS)
            "display", "brightness" -> launchSettings(Settings.ACTION_DISPLAY_SETTINGS)
            "hotspot", "tether" -> launchHotspot("hotspot")
            "dnd", "do not disturb" -> launchSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            "notifications" -> launchSettings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            "accessibility" -> launchSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            else -> launchSettings(Settings.ACTION_SETTINGS)
        }

    private fun launchSettings(action: String): FastPathResult =
        launch(
            Intent(action).apply {
                if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )

    private suspend fun launchHotspot(normalized: String): FastPathResult {
        if (!ControlAccessibilityService.isActive()) {
            launchSettings(Settings.ACTION_WIRELESS_SETTINGS)
            return FastPathResult.Executed("Hotspot Settings opened.", 0)
        }
        return if (HotspotAutomation.toggle(context)) {
            FastPathResult.Executed("Hotspot toggle completed.", 0)
        } else {
            launchSettings(Settings.ACTION_WIRELESS_SETTINGS)
            FastPathResult.Executed("Tethering Settings opened.", 0)
        }
    }

    private fun launch(intent: Intent): FastPathResult {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            FastPathResult.Executed("Action dispatched.", 0)
        } catch (error: Exception) {
            FastPathResult.Error(error.message ?: "Unable to dispatch action.")
        }
    }

    private fun launch(intent: Intent, successMessage: String): FastPathResult {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            FastPathResult.Executed(successMessage, 0)
        } catch (error: Exception) {
            FastPathResult.Error(error.message ?: "Unable to dispatch action.")
        }
    }

    fun openAlarmAt(hour: Int, minute: Int): FastPathResult {
        val boundedHour = hour.coerceIn(0, 23)
        val boundedMinute = minute.coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, boundedHour)
            putExtra(AlarmClock.EXTRA_MINUTES, boundedMinute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launch(
            intent,
            "Opened alarm setup for %02d:%02d.".format(boundedHour, boundedMinute),
        )
    }

    private fun setAlarm(command: String): FastPathResult {
        val time = Regex("""(?i)\b([01]?\d|2[0-3]):([0-5]\d)\b""")
            .find(command)
        val hour: Int
        val minute: Int
        if (time != null) {
            hour = time.groupValues[1].toInt()
            minute = time.groupValues[2].toInt()
        } else {
            val words = Regex("""(?i)\b(\d{1,2})\s+(am|pm)\b""").find(command)
            if (words == null) return FastPathResult.Error("No valid alarm time found.")
            val parsedHour = words.groupValues[1].toInt()
            hour = parsedHour % 12 + if (words.groupValues[2].equals("pm", true)) 12 else 0
            minute = 0
        }
        return openAlarmAt(hour, minute)
    }

    fun openTimerSeconds(seconds: Long): FastPathResult {
        if (seconds <= 0) return FastPathResult.Error("Timer duration must be positive.")
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtMost(86_400L).toInt())
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launch(intent, "Opened timer setup for ${seconds}s.")
    }

    private fun setTimer(command: String): FastPathResult {
        val minuteMatch = Regex("""(?i)\b(\d{1,4})\s*(minute|min)s?\b""").find(command)
        val secondMatch = Regex("""(?i)\b(\d{1,4})\s*(second|sec)s?\b""").find(command)
        val seconds = minuteMatch?.groupValues?.get(1)?.toLongOrNull()?.times(60)
            ?: secondMatch?.groupValues?.get(1)?.toLongOrNull()
            ?: return FastPathResult.Error("No valid timer duration found.")
        return openTimerSeconds(seconds)
    }
}

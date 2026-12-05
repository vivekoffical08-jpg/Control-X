package com.controlx.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import android.os.PowerManager
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import com.controlx.accessibility.ControlAccessibilityService
import android.app.admin.DevicePolicyManager
import android.content.ComponentName

class PermissionRepository(
    private val context: Context,
) {
    fun snapshot(): PermissionSnapshot {
        val microphoneGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        val notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        val contactsGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED

        return PermissionSnapshot(
            microphoneGranted = microphoneGranted,
            notificationsGranted = notificationsGranted,
            contactsGranted = contactsGranted,
            overlayGranted = Settings.canDrawOverlays(context),
            writeSettingsGranted = Settings.System.canWrite(context),
            accessibilityGranted = isAccessibilityServiceEnabled(),
            batteryOptimizationIgnored = isBatteryOptimizationIgnored(),
            digitalAssistantGranted = isDigitalAssistantSelected(),
            deviceAdminActive = isDeviceAdminActive(),
        )
    }

    private fun isDigitalAssistantSelected(): Boolean {
        val roleHeld = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val roles = context.getSystemService(android.app.role.RoleManager::class.java)
                roles?.isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT) == true &&
                    roles.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)
            }.getOrDefault(false)
        } else {
            false
        }
        if (roleHeld) return true
        return listOf("assistant", "voice_interaction_service").any { key ->
            runCatching {
                Settings.Secure.getString(context.contentResolver, key)?.let { value ->
                    ComponentName.unflattenFromString(value)?.packageName == context.packageName ||
                        value.contains(context.packageName)
                } == true
            }.getOrDefault(false)
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val accessibilityManager =
            context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabledServices = accessibilityManager.getEnabledAccessibilityServiceList(
            AccessibilityServiceInfo.FEEDBACK_GENERIC,
        )
        val expectedName = "${context.packageName}/${ControlAccessibilityService::class.java.name}"
        return enabledServices.any { enabled ->
            enabled.id == expectedName ||
                enabled.resolveInfo.serviceInfo.name == ControlAccessibilityService::class.java.name
        }
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    private fun isDeviceAdminActive(): Boolean {
        val policyManager =
            context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val component = ComponentName(
            context,
            com.controlx.admin.ControlXDeviceAdminReceiver::class.java,
        )
        return policyManager.isAdminActive(component)
    }
}

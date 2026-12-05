package com.controlx.router

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.controlx.platform.AppCatalogManager
import com.controlx.platform.CommandApiClient
import com.controlx.platform.PermissionRepository

internal sealed interface AppRequest {
    data class Help(val app: String) : AppRequest
    data class Share(val text: String, val app: String) : AppRequest
    data class Payment(val amount: String, val payee: String, val app: String) : AppRequest
    data object PaymentUsage : AppRequest

    companion object {
        private val help = Regex("""what can (?:I|you) do (?:in|with) (.+?)\??""", RegexOption.IGNORE_CASE)
        private val share = Regex("""share (.+) (?:using|via) (.+)""", RegexOption.IGNORE_CASE)
        private val payment = Regex("""pay (?:₹|rs\.?\s*)?([1-9]\d{0,7}(?:\.\d{1,2})?|0\.\d{1,2}) to ([a-z0-9][a-z0-9._-]{1,127}@[a-z0-9][a-z0-9.-]{1,63}) (?:using|via) (.+)""", RegexOption.IGNORE_CASE)

        fun parse(input: String): AppRequest? {
            val text = input.trim()
            if (text.startsWith("pay ", ignoreCase = true)) {
                val match = payment.matchEntire(text) ?: return PaymentUsage
                val (amount, payee, app) = match.destructured
                return if (amount.toBigDecimal().signum() > 0) Payment(amount, payee, app) else PaymentUsage
            }
            help.matchEntire(text)?.let { return Help(it.groupValues[1]) }
            share.matchEntire(text)?.let { return Share(it.groupValues[1], it.groupValues[2]) }
            return null
        }
    }
}

internal object InstalledAppActions {
    fun response(context: Context, request: AppRequest): String {
        if (AppCatalogManager.snapshot().isEmpty()) AppCatalogManager.refresh(context)
        val name = when (request) {
            is AppRequest.Help -> request.app
            is AppRequest.Share -> request.app
            is AppRequest.Payment -> request.app
            AppRequest.PaymentUsage -> return "Use: pay <rupees> to <UPI ID> using <app name>."
        }
        val app = AppCatalogManager.findLaunchable(name)
            ?: return "I couldn't identify one installed app named $name."
        return when (request) {
            is AppRequest.Help -> buildList {
                add("Open ${app.label}")
                if (app.canPlayMedia) add("Play <song> in ${app.label}")
                if (app.canSearch) add("Search <words> in ${app.label}")
                if (app.canShareText) add("Share <text> via ${app.label}")
                if (app.canHandleUpi) add("Enable UPI drafts in Settings to use this payment app")
            }.joinToString(". ")
            is AppRequest.Share -> {
                if (!app.canShareText) return "${app.label} doesn't advertise text sharing."
                val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, request.text)
                launch(context, intent, app.packageName, "Opened text sharing in ${app.label}.")
            }
            is AppRequest.Payment -> {
                if (!context.getSharedPreferences("voice_style", Context.MODE_PRIVATE)
                        .getBoolean("upi_drafts", false)) return "UPI drafts are off. Enable them under Before a payment."
                if (!app.canHandleUpi || !(name.equals(app.label, true) || name == app.packageName))
                    return "Use the exact name of an installed UPI payment app."
                if (PermissionRepository(context).snapshot().accessibilityGranted ||
                    CommandApiClient(context).floatingBubbleEnabled())
                    return "Tap Stop floating tools and turn off Control X Accessibility before starting a payment."
                val uri = Uri.Builder().scheme("upi").authority("pay")
                    .appendQueryParameter("pa", request.payee)
                    .appendQueryParameter("am", request.amount)
                    .appendQueryParameter("cu", "INR").build()
                launch(context, Intent(Intent.ACTION_VIEW, uri), app.packageName,
                    "Review the recipient and amount in ${app.label}.")
            }
            AppRequest.PaymentUsage -> error("Handled above")
        }
    }

    private fun launch(context: Context, intent: Intent, pkg: String, message: String): String =
        runCatching {
            context.startActivity(intent.setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            message
        }.getOrDefault("This app can't handle that request right now.")
}

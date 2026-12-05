package com.controlx.router

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import com.controlx.platform.ContactCatalogManager

object ContactCaller {
    fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED

    fun resolveNumber(context: Context, query: String): String? {
        val raw = query.trim()
        if (raw.isEmpty()) return null

        val directDigits = raw.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        if (directDigits.count(Char::isDigit) >= 6 ||
            (directDigits.startsWith("*") && directDigits.endsWith("#") && directDigits.length >= 3)
        ) {
            return directDigits
        }

        if (!hasContactsPermission(context)) return null
        if (ContactCatalogManager.snapshot().isEmpty()) {
            ContactCatalogManager.refresh(context)
        }
        return ContactCatalogManager.findUnique(raw)?.phoneNumber
    }

    fun ambiguousNames(context: Context, query: String): List<String> {
        if (!hasContactsPermission(context)) return emptyList()
        if (ContactCatalogManager.snapshot().isEmpty()) {
            ContactCatalogManager.refresh(context)
        }
        return ContactCatalogManager.findAmbiguousCandidates(query).map { it.displayName }
    }

    internal fun cleanDialableNumber(number: String): String? {
        val trimmed = number.trim()
        if (trimmed.isEmpty()) return null
        val cleaned = buildString {
            trimmed.forEachIndexed { index, ch ->
                when {
                    ch.isDigit() -> append(ch)
                    ch == '+' && isEmpty() && index == 0 -> append(ch)
                    ch == '*' || ch == '#' -> append(ch)
                }
            }
        }
        return cleaned.takeIf { it.count(Char::isDigit) >= 3 || (it.startsWith("*") && it.length >= 3) }
    }

    fun dial(context: Context, query: String): Boolean {
        val resolved = resolveNumber(context, query) ?: return false
        val dialable = cleanDialableNumber(resolved) ?: return false
        val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", dialable, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun draftSms(context: Context, recipientQuery: String, messageBody: String?): Boolean {
        val resolved = resolveNumber(context, recipientQuery) ?: return false
        val dialable = cleanDialableNumber(resolved) ?: return false
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", dialable, null)).apply {
            if (!messageBody.isNullOrBlank()) {
                putExtra("sms_body", messageBody.trim())
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}

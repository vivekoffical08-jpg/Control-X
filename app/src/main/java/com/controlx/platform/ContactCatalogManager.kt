package com.controlx.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

data class CatalogContact(
    val displayName: String,
    val phoneNumber: String,
    val isPrimary: Boolean = false,
)

object ContactCatalogManager {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile
    private var catalog: List<CatalogContact> = emptyList()

    fun snapshot(): List<CatalogContact> = catalog

    fun refreshAsync(context: Context) {
        val appContext = context.applicationContext
        executor.execute { refresh(appContext) }
    }

    fun findUnique(query: String): CatalogContact? =
        LocalCatalogMatcher.uniqueBestMatch(
            query = query,
            candidates = catalog,
            label = CatalogContact::displayName,
        )

    fun findAmbiguousCandidates(query: String, limit: Int = 3): List<CatalogContact> =
        LocalCatalogMatcher.topMatches(
            query = query,
            candidates = catalog,
            label = CatalogContact::displayName,
            limit = limit,
        )

    @Synchronized
    fun refresh(context: Context): Boolean {
        val appContext = context.applicationContext
        if (ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.READ_CONTACTS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            catalog = emptyList()
            return false
        }

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
        )
        val contacts: List<CatalogContact> = try {
            val cursor = appContext.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC, ${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
            ) ?: run {
                catalog = emptyList()
                return false
            }
            cursor.use {
                val nameIndex = cursor.getColumnIndexOrThrow(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                )
                val numberIndex = cursor.getColumnIndexOrThrow(
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                )
                val primaryIndex = cursor.getColumnIndex(
                    ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
                )
                val result = mutableListOf<CatalogContact>()
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex)?.trim().orEmpty()
                    val number = cursor.getString(numberIndex)?.trim().orEmpty()
                    val primary = primaryIndex >= 0 && cursor.getInt(primaryIndex) > 0
                    if (name.isNotEmpty() && number.isNotEmpty()) {
                        result += CatalogContact(name, number, isPrimary = primary)
                    }
                }
                result
            }
        } catch (_: SecurityException) {
            catalog = emptyList()
            return false
        }

        catalog = deduplicateContacts(contacts)
        return true
    }

    internal fun deduplicateContacts(rawContacts: List<CatalogContact>): List<CatalogContact> {
        val sorted = rawContacts.sortedWith(
            compareByDescending<CatalogContact> { it.isPrimary }
                .thenByDescending { it.phoneNumber.trim().startsWith("+") }
                .thenBy { LocalCatalogMatcher.normalize(it.displayName) },
        )
        val seenKeys = mutableSetOf<String>()
        return sorted.filter { contact ->
            val normalizedName = LocalCatalogMatcher.normalize(contact.displayName)
            val digits = contact.phoneNumber.filter(Char::isDigit)
            val tailKey = if (digits.length >= 10) digits.takeLast(10) else digits
            seenKeys.add("$normalizedName|$tailKey")
        }
    }
}

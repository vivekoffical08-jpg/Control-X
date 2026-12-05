package com.controlx.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.concurrent.Executors

data class CatalogApp(
    val packageName: String,
    val label: String,
    val launchable: Boolean,
    val canSearch: Boolean = false,
    val canPlayMedia: Boolean = false,
    val canShareText: Boolean = false,
    val canHandleUpi: Boolean = false,
)

object AppCatalogManager {
    private val executor = Executors.newSingleThreadExecutor()
    private val catalogState = kotlinx.coroutines.flow.MutableStateFlow<List<CatalogApp>>(emptyList())
    val apps: kotlinx.coroutines.flow.StateFlow<List<CatalogApp>> = catalogState
    private val catalog get() = catalogState.value

    fun snapshot(): List<CatalogApp> = catalog

    fun findLaunchable(query: String): CatalogApp? =
        catalog.firstOrNull { it.launchable && it.packageName == query } ?: LocalCatalogMatcher.uniqueBestMatch(
            query = query,
            candidates = catalog.filter(CatalogApp::launchable),
            label = CatalogApp::label,
        )

    fun refreshAsync(context: Context, onComplete: () -> Unit = {}) {
        val appContext = context.applicationContext
        executor.execute {
            try {
                refresh(appContext)
            } finally {
                onComplete()
            }
        }
    }

    @Synchronized
    fun refresh(context: Context) {
        val appContext = context.applicationContext
        val packageManager = appContext.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        }
        val launchablePackages = launchers.mapNotNull {
            it.activityInfo?.packageName
        }.toSet()
        val installed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getInstalledApplications(
                PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getInstalledApplications(PackageManager.MATCH_ALL)
        }

        fun handlers(intent: Intent): Set<String> {
            @Suppress("DEPRECATION")
            return packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { it.activityInfo }
                .filter { it.exported && it.enabled && (it.permission == null ||
                    appContext.checkSelfPermission(it.permission) == PackageManager.PERMISSION_GRANTED) }
                .map { it.packageName }.toSet()
        }
        val mediaPlayers = handlers(Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH))
        val searchable = handlers(Intent(Intent.ACTION_SEARCH))
        val textTargets = handlers(Intent(Intent.ACTION_SEND).setType("text/plain"))
        val upiTargets = handlers(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("upi://pay")))
        catalogState.value = installed.mapNotNull { applicationInfo ->
            val packageName = applicationInfo.packageName ?: return@mapNotNull null
            if (packageName == appContext.packageName) return@mapNotNull null
            val label = runCatching {
                packageManager.getApplicationLabel(applicationInfo).toString()
            }.getOrDefault(packageName)
            CatalogApp(packageName, label, launchable = packageName in launchablePackages,
                canPlayMedia = packageName in mediaPlayers,
                canSearch = packageName in searchable, canShareText = packageName in textTargets,
                canHandleUpi = packageName in upiTargets)
        }.distinctBy(CatalogApp::packageName)
            .sortedBy { it.packageName }
    }
}

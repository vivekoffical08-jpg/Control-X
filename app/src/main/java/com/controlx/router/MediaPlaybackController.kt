package com.controlx.router

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.app.SearchManager
import android.provider.MediaStore
import com.controlx.domain.FastPathResult
import com.controlx.platform.AppCatalogManager

object MediaPlaybackController {
    internal fun playInApp(context: Context, request: TargetedCommand): FastPathResult {
        val catalog = AppCatalogManager
        if (catalog.snapshot().isEmpty()) catalog.refresh(context)
        val app = catalog.findLaunchable(request.app)
            ?: return FastPathResult.Error("Could not match one installed app named ${request.app}.")
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            setPackage(app.packageName)
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            putExtra(SearchManager.QUERY, if (request.query.equals("music", true)) "" else request.query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            return FastPathResult.Executed("Requested playback in ${app.label}.", 0)
        } catch (_: android.content.ActivityNotFoundException) {
            // The installed version may expose search without exposing playback.
        } catch (_: SecurityException) {
            return FastPathResult.Error("${app.label} denied the playback request.")
        }
        val search = AppActionDispatcher.searchInApp(context, app.packageName, request.query)
        return if (search is FastPathResult.Executed && app.packageName == "com.google.android.youtube") {
            search.copy(youtubeSelectionQuery = request.query)
        } else search
    }

    fun play(context: Context, query: String): Boolean {
        val spotifyRequested = Regex("""(?i)\bon\s+spotify\b""").containsMatchIn(query)
        val youtubeRequested = Regex("""(?i)\bon\s+youtube\b""").containsMatchIn(query)
        val cleaned = query
            .replace(Regex("""(?i)\bon\s+(youtube|spotify)\b"""), "")
            .trim()
        if (cleaned.isEmpty()) return false

        if (spotifyRequested) {
            val spotify = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("spotify:search:${Uri.encode(cleaned)}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(spotify)
                return true
            } catch (_: Exception) {
                // Continue through the generic media and YouTube search fallbacks.
            }
        }

        val mediaSearch = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(SearchManager.QUERY, cleaned)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val youtube = Intent(Intent.ACTION_SEARCH).apply {
            setPackage("com.google.android.youtube")
            putExtra(SearchManager.QUERY, cleaned)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val browser = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(cleaned)}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (youtubeRequested) {
            return try {
                context.startActivity(youtube)
                true
            } catch (_: Exception) {
                try {
                    context.startActivity(browser)
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }
        return try {
            context.startActivity(mediaSearch)
            true
        } catch (_: Exception) {
            try {
                context.startActivity(youtube)
                true
            } catch (_: Exception) {
                try {
                    context.startActivity(browser)
                    true
                } catch (_: Exception) {
                    false
                }
            }
        }
    }
}

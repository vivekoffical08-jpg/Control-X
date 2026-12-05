package com.controlx.agent

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val metaLabel: String? = null,
    val isError: Boolean = false,
)

object ChatSessionManager {
    private const val PREFS_NAME = "controlx_chat_history"
    private const val KEY_MESSAGES = "messages_json"
    private const val MAX_STORED_MESSAGES = 40

    private val gson = Gson()
    private val lock = Any()
    private var prefs: SharedPreferences? = null
    private var initialized = false

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (initialized) return
            val storage = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = storage
            val raw = storage.getString(KEY_MESSAGES, null)
            if (!raw.isNullOrBlank()) {
                val listType = object : TypeToken<List<ChatMessage>>() {}.type
                val parsed = runCatching { gson.fromJson<List<ChatMessage>>(raw, listType) }.getOrNull()
                if (parsed != null) {
                    _messages.value = parsed.takeLast(MAX_STORED_MESSAGES)
                }
            }
            initialized = true
        }
    }

    fun appendUser(context: Context, text: String) {
        append(
            context,
            ChatMessage(role = "user", text = text.trim()),
        )
    }

    fun appendAssistant(
        context: Context,
        text: String,
        metaLabel: String? = null,
        isError: Boolean = false,
    ) {
        append(
            context,
            ChatMessage(
                role = "assistant",
                text = text.trim(),
                metaLabel = metaLabel,
                isError = isError,
            ),
        )
    }

    fun clear(context: Context) {
        ensureLoaded(context)
        synchronized(lock) {
            _messages.value = emptyList()
            prefs?.edit()?.remove(KEY_MESSAGES)?.apply()
        }
    }

    fun recentApiHistory(limit: Int = 14): List<ChatTurn> =
        _messages.value
            .filter { !it.isError && it.text.isNotBlank() }
            .takeLast(limit)
            .map { ChatTurn(role = it.role, content = it.text) }

    private fun append(context: Context, message: ChatMessage) {
        if (message.text.isBlank()) return
        ensureLoaded(context)
        synchronized(lock) {
            val updated = (_messages.value + message).takeLast(MAX_STORED_MESSAGES)
            _messages.value = updated
            prefs?.edit()?.putString(KEY_MESSAGES, gson.toJson(updated))?.apply()
        }
    }
}

package com.controlx.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Button
import android.widget.EditText
import android.graphics.drawable.GradientDrawable
import android.view.inputmethod.InputMethodManager
import com.controlx.security.ExecutionGuard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class OverlayState {
    IDLE,
    LISTENING,
    PARSING,
    EXECUTING,
    DISMISS,
}

class AssistantOverlayManager(
    context: Context,
    private val executionGuard: ExecutionGuard = ExecutionGuard.shared,
) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(WindowManager::class.java)
    private var panel: LinearLayout? = null
    private val host = context as? android.app.Activity
    private var wave: VoiceWave? = null
    val needsOverlayPermission get() = host == null
    private var transcriptView: TextView? = null
    private var stateView: TextView? = null
    private var transcriptInput: EditText? = null
    private var confirmationBar: LinearLayout? = null
    private var confirmationText: TextView? = null
    private var keyboardVisible = false
    private val _state = MutableStateFlow(OverlayState.IDLE)
    val state: StateFlow<OverlayState> = _state.asStateFlow()

    var onDismissRequested: (() -> Unit)? = null
    var onTranscriptSubmit: ((String) -> Unit)? = null
    var onListenRequested: (() -> Unit)? = null
    var onEmergencyAbort: (() -> Unit)? = null
    var onAgentActionApproval: ((Boolean) -> Unit)? = null

    fun show(): Boolean {
        if ((host == null && !Settings.canDrawOverlays(appContext)) || panel != null) return false
        val metrics = appContext.resources.displayMetrics

        val accent = VoiceAccent.selected(appContext).color
        val signal = VoiceWave(appContext, accent)
        wave = signal

        val transcript = TextView(appContext).apply {
            setTextColor(Color.WHITE)
            textSize = 21f
            movementMethod = android.text.method.ScrollingMovementMethod.getInstance()
            setLineSpacing(0f, 1.25f)
            text = "Listening..."
        }
        val stateBadge = TextView(appContext).apply {
            setTextColor(Color.rgb(255, 196, 92))
            textSize = 11f
            text = "● LISTENING"
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = badgeBackground(Color.rgb(255, 196, 92))
        }
        val closeButton = Button(appContext).apply {
            text = "Close"
            textSize = 18f
            setTextColor(Color.WHITE)
            setOnClickListener { onDismissRequested?.invoke() }
        }
        val keyboardButton = Button(appContext).apply {
            text = "Type"
            textSize = 15f
            setTextColor(Color.WHITE)
            setOnClickListener { toggleKeyboard() }
        }
        val microphoneButton = Button(appContext).apply {
            text = "Speak"
            contentDescription = "Listen again"
            setOnClickListener { onListenRequested?.invoke() }
        }
        val abortButton = Button(appContext).apply {
            text = "Stop"
            textSize = 11f
            setTextColor(Color.WHITE)
            setOnClickListener { onEmergencyAbort?.invoke() }
        }
        val input = EditText(appContext).apply {
            hint = "Type a command"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(180, 255, 255, 255))
            visibility = View.GONE
            setOnEditorActionListener { view, _, _ ->
                val text = text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) onTranscriptSubmit?.invoke(text)
                true
            }
        }
        val confirmationTextView = TextView(appContext).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val confirmButton = Button(appContext).apply {
            text = "ALLOW"
            setOnClickListener { onAgentActionApproval?.invoke(true) }
        }
        val cancelButton = Button(appContext).apply {
            text = "CANCEL"
            setOnClickListener { onAgentActionApproval?.invoke(false) }
        }
        val confirmation = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            visibility = View.GONE
            addView(confirmationTextView)
            addView(confirmButton)
            addView(cancelButton)
        }

        val header = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(stateBadge)
            addView(View(appContext), LinearLayout.LayoutParams(0, 1, 1f))
            addView(closeButton)
        }
        fun styleButton(button: Button, primary: Boolean = false) {
            button.isAllCaps = false
            button.setTextColor(if (primary) Color.rgb(11, 17, 33) else Color.WHITE)
            button.backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (primary) accent else Color.rgb(47, 58, 82))
        }
        listOf(closeButton, keyboardButton, abortButton, cancelButton).forEach { styleButton(it) }
        styleButton(microphoneButton, true)
        styleButton(confirmButton, true)
        val content = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(11, 17, 33), Color.rgb(29, 35, 56), Color.rgb(14, 28, 43))).apply {
                cornerRadius = if (host == null) dp(24).toFloat() else 0f
            }
            setPadding(dp(18), dp(12), dp(18), dp(18))
            addView(header)
            addView(signal, LinearLayout.LayoutParams(-1, dp(if (host == null) 44 else 100)))
            addView(
                transcript,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ).apply { setMargins(0, dp(12), 0, dp(10)) },
            )
            addView(input)
            addView(LinearLayout(appContext).apply {
                gravity = Gravity.CENTER
                for (button in listOf(keyboardButton, microphoneButton, abortButton)) {
                    addView(button, LinearLayout.LayoutParams(0, dp(48), 1f))
                }
            })
            addView(confirmation)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            (metrics.heightPixels * 0.45f).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM
        }

        if (host == null) {
            windowManager.addView(content, params)
        } else {
            content.fitsSystemWindows = true
            host.setContentView(content)
        }
        panel = content
        transcriptView = transcript
        stateView = stateBadge
        transcriptInput = input
        confirmationBar = confirmation
        confirmationText = confirmationTextView
        setState(OverlayState.LISTENING)
        return true
    }

    fun requestAgentActionApproval(thought: String) {
        confirmationText?.text = "Allow action: $thought"
        confirmationBar?.visibility = View.VISIBLE
        setState(OverlayState.PARSING)
    }

    fun clearAgentActionApproval() {
        confirmationBar?.visibility = View.GONE
        confirmationText?.text = ""
    }

    fun updateTranscript(text: String, latencyMs: Long) {
        transcriptView?.text = text
        transcriptView?.scrollTo(0, 0)
    }

    fun setState(state: OverlayState) {
        wave?.listening = state == OverlayState.LISTENING
        _state.value = state
        val badge = stateView ?: return
        val (text, color) = when (state) {
            OverlayState.IDLE -> "● IDLE" to Color.LTGRAY
            OverlayState.LISTENING -> "● LISTENING" to Color.rgb(255, 196, 92)
            OverlayState.PARSING -> "◌ PARSING" to Color.rgb(100, 220, 255)
            OverlayState.EXECUTING -> "● EXECUTING" to Color.rgb(90, 240, 170)
            OverlayState.DISMISS -> "● DISMISS" to Color.WHITE
        }
        badge.text = text
        badge.setTextColor(color)
        badge.background = badgeBackground(color)
    }

    fun hide() {
        panel?.let {
            if (host == null) windowManager.removeView(it) else it.visibility = View.GONE
            panel = null
            transcriptView = null
            stateView = null
            transcriptInput = null
            confirmationBar = null
            confirmationText = null
        }
        wave = null
        keyboardVisible = false
        _state.value = OverlayState.DISMISS
    }

    private fun toggleKeyboard() {
        val input = transcriptInput ?: return
        val params = panel?.layoutParams as? WindowManager.LayoutParams
        keyboardVisible = !keyboardVisible
        input.visibility = if (keyboardVisible) View.VISIBLE else View.GONE
        if (host == null && params != null) {
            params.flags = if (keyboardVisible) params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            windowManager.updateViewLayout(panel, params)
        }
        if (keyboardVisible) {
            input.requestFocus()
            val inputMethodManager =
                appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            inputMethodManager.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        } else {
            val inputMethodManager =
                appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            inputMethodManager.hideSoftInputFromWindow(input.windowToken, 0)
        }
    }

    private fun badgeBackground(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(Color.argb(35, Color.red(color), Color.green(color), Color.blue(color)))
            setStroke(dp(1), color)
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            appContext.resources.displayMetrics,
        ).toInt()
}

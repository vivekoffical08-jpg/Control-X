package com.controlx.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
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
    var onSystemVoiceRequested: (() -> Unit)? = null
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
            textSize = 20f
            movementMethod = android.text.method.ScrollingMovementMethod.getInstance()
            setLineSpacing(0f, 1.28f)
            text = "Listening..."
        }
        val stateBadge = TextView(appContext).apply {
            setTextColor(Color.rgb(255, 196, 92))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            text = "● LISTENING"
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = badgeBackground(Color.rgb(255, 196, 92))
        }
        val closeButton = Button(appContext).apply {
            text = "Close"
            textSize = 13f
            setTextColor(Color.WHITE)
            setOnClickListener { onDismissRequested?.invoke() }
        }
        val keyboardButton = Button(appContext).apply {
            text = "Type"
            textSize = 13f
            setTextColor(Color.WHITE)
            setOnClickListener { toggleKeyboard() }
        }
        val microphoneButton = Button(appContext).apply {
            text = "Speak"
            textSize = 13f
            contentDescription = "Listen again"
            setOnClickListener { onListenRequested?.invoke() }
        }
        val systemVoiceButton = Button(appContext).apply {
            text = "Sys Mic"
            textSize = 13f
            contentDescription = "System voice prompt"
            setOnClickListener { onSystemVoiceRequested?.invoke() }
        }
        val abortButton = Button(appContext).apply {
            text = "Stop"
            textSize = 13f
            setTextColor(Color.WHITE)
            setOnClickListener { onEmergencyAbort?.invoke() }
        }
        val input = EditText(appContext).apply {
            hint = "Type e.g. 'call Mom' or 'open WhatsApp and say hi'"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(170, 203, 213, 225))
            imeOptions = EditorInfo.IME_ACTION_SEND
            setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.argb(140, 15, 23, 42))
                setStroke(dp(1), Color.argb(120, 148, 163, 184))
            }
            visibility = View.GONE
            setOnEditorActionListener { view, _, _ ->
                val text = text?.toString()?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    view.text = ""
                    onTranscriptSubmit?.invoke(text)
                }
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
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.argb(180, 30, 41, 59))
            }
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

        fun styleButton(button: Button, primary: Boolean = false, danger: Boolean = false) {
            button.isAllCaps = false
            button.typeface = Typeface.DEFAULT_BOLD
            button.setTextColor(
                when {
                    primary -> Color.rgb(11, 17, 33)
                    danger -> Color.rgb(254, 202, 202)
                    else -> Color.WHITE
                },
            )
            button.backgroundTintList = null
            button.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(
                    when {
                        primary -> accent
                        danger -> Color.rgb(127, 29, 29)
                        else -> Color.rgb(41, 52, 74)
                    },
                )
            }
            button.minHeight = dp(44)
            button.setPadding(dp(10), dp(6), dp(10), dp(6))
        }

        listOf(closeButton, keyboardButton, systemVoiceButton, cancelButton).forEach { styleButton(it) }
        styleButton(microphoneButton, primary = true)
        styleButton(confirmButton, primary = true)
        styleButton(abortButton, danger = true)

        val buttonBar = LinearLayout(appContext).apply {
            gravity = Gravity.CENTER
            val gap = dp(6)
            listOf(keyboardButton, microphoneButton, systemVoiceButton, abortButton).forEachIndexed { idx, btn ->
                val lp = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                    if (idx > 0) marginStart = gap
                }
                addView(btn, lp)
            }
        }

        val content = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(9, 14, 28), Color.rgb(22, 30, 52), Color.rgb(12, 25, 42)),
            ).apply {
                cornerRadius = if (host == null) dp(24).toFloat() else 0f
                if (host == null) setStroke(dp(1), Color.argb(90, 125, 211, 252))
            }
            setPadding(dp(18), dp(14), dp(18), dp(18))
            addView(header)
            addView(signal, LinearLayout.LayoutParams(-1, dp(if (host == null) 46 else 96)))
            addView(
                transcript,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ).apply { setMargins(0, dp(12), 0, dp(12)) },
            )
            addView(
                input,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, 0, 0, dp(10)) },
            )
            addView(buttonBar)
            addView(confirmation)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            (metrics.heightPixels * 0.46f).toInt(),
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

    fun setCompact(compact: Boolean) {
        val root = panel ?: return
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            child.visibility = when {
                child == transcriptView -> View.VISIBLE
                compact -> View.GONE
                child == transcriptInput -> if (keyboardVisible) View.VISIBLE else View.GONE
                child == confirmationBar -> if (!confirmationText?.text.isNullOrEmpty()) View.VISIBLE else View.GONE
                else -> View.VISIBLE
            }
        }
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
            OverlayState.IDLE -> "● READY" to Color.LTGRAY
            OverlayState.LISTENING -> "● LISTENING" to Color.rgb(255, 196, 92)
            OverlayState.PARSING -> "◌ WORKING" to Color.rgb(100, 220, 255)
            OverlayState.EXECUTING -> "● EXECUTING" to Color.rgb(90, 240, 170)
            OverlayState.DISMISS -> "● CLOSED" to Color.WHITE
        }
        badge.text = text
        badge.setTextColor(color)
        badge.background = badgeBackground(color)
    }

    fun hide() {
        panel?.let { view ->
            if (host == null) {
                runCatching { windowManager.removeViewImmediate(view) }
                    .onFailure { runCatching { windowManager.removeView(view) } }
            } else {
                view.visibility = View.GONE
            }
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
            params.flags = if (keyboardVisible) {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            } else {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
            runCatching { windowManager.updateViewLayout(panel, params) }
        }
        val inputMethodManager =
            appContext.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (keyboardVisible) {
            input.requestFocus()
            inputMethodManager.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        } else {
            inputMethodManager.hideSoftInputFromWindow(input.windowToken, 0)
        }
    }

    private fun badgeBackground(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)))
            setStroke(dp(1), color)
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            appContext.resources.displayMetrics,
        ).toInt()
}

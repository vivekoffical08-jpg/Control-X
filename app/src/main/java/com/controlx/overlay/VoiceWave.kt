package com.controlx.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

enum class VoiceAccent(val label: String, val color: Int) {
    TIDE("Tide", 0xff77e8da.toInt()),
    IRIS("Iris", 0xffbfacff.toInt()),
    EMBER("Ember", 0xffffae85.toInt());

    companion object {
        fun selected(context: Context): VoiceAccent {
            val name = context.getSharedPreferences("voice_style", Context.MODE_PRIVATE).getString("accent", null)
            return entries.firstOrNull { it.name == name } ?: TIDE
        }
    }
}

internal class VoiceWave(context: Context, private val accent: Int) : View(context) {
    var listening = false
        set(value) { field = value; invalidate() }

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun onDraw(canvas: Canvas) {
        val phase = if (listening) android.os.SystemClock.uptimeMillis() / 300.0 else 0.0
        val step = width / 46f
        ink.strokeWidth = step * .47f
        for (i in 0 until 46) {
            val envelope = sin(PI * (i + .5) / 46)
            val amplitude = height * (.035 + envelope * (.20 + .14 * sin(i * .42 + phase)))
            ink.color = android.graphics.Color.argb((115 + 140 * envelope).toInt(),
                android.graphics.Color.red(accent), android.graphics.Color.green(accent), android.graphics.Color.blue(accent))
            val x = (i + .5f) * step
            canvas.drawLine(x, height / 2f - amplitude.toFloat(), x, height / 2f + amplitude.toFloat(), ink)
        }
        if (listening && isShown) postInvalidateDelayed(50)
    }
}

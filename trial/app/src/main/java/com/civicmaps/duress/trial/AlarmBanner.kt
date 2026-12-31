package com.civicmaps.duress.trial

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Red panel that flashes at 2 Hz, used both over other apps and on the lock screen. */
class AlarmPanel(context: Context, onStop: () -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var bright = true

    val view = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        val pad = (24 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad * 2, pad, pad)
        setBackgroundColor(BRIGHT)
        addView(
            TextView(context).apply {
                text = "TRIAL ALARM\nDoes not alert anyone"
                textSize = 24f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
            },
        )
        addView(
            Button(context).apply {
                text = "Stop"
                setOnClickListener { onStop() }
            },
        )
    }

    private val flash = object : Runnable {
        override fun run() {
            bright = !bright
            view.setBackgroundColor(if (bright) BRIGHT else DARK)
            handler.postDelayed(this, 250)
        }
    }

    fun startFlashing() {
        handler.postDelayed(flash, 250)
    }

    fun stopFlashing() = handler.removeCallbacks(flash)

    private companion object {
        val BRIGHT = Color.rgb(0xD5, 0x00, 0x00)
        val DARK = Color.rgb(0x4A, 0x00, 0x00)
    }
}

/** [AlarmPanel] shown over whatever app is open. */
class AlarmBanner(context: Context, onStop: () -> Unit) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val panel = AlarmPanel(context, onStop)

    fun show() {
        windows.addView(
            panel.view as View,
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP },
        )
        panel.startFlashing()
    }

    fun hide() {
        panel.stopFlashing()
        windows.removeView(panel.view)
    }
}

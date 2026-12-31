package com.civicmaps.duress.trial

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

/** The floating button: hold to trigger, drag to move. */
@SuppressLint("ClickableViewAccessibility")
class SosButton(context: Context, private val onHold: () -> Unit) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val hold = HoldDetector(slopPx = ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private val size = (72 * context.resources.displayMetrics.density).toInt()

    private val place = WindowManager.LayoutParams(
        size, size,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        y = size * 3
    }

    private val view = TextView(context).apply {
        text = "SOS"
        contentDescription = "SOS trial button. Hold for one second."
        textSize = 20f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.rgb(0xB0, 0x00, 0x20))
        }
    }

    private var fired = false
    private var grabX = 0f
    private var grabY = 0f

    private val poll = object : Runnable {
        override fun run() {
            if (hold.poll(SystemClock.uptimeMillis())) {
                fired = true
                onHold()
            } else {
                handler.postDelayed(this, 50)
            }
        }
    }

    fun show() {
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    fired = false
                    grabX = event.rawX - place.x
                    grabY = event.rawY - place.y
                    hold.onDown(event.rawX, event.rawY, SystemClock.uptimeMillis())
                    handler.postDelayed(poll, 50)
                }
                MotionEvent.ACTION_MOVE -> {
                    hold.onMove(event.rawX, event.rawY)
                    if (hold.dragging) {
                        place.x = (event.rawX - grabX).toInt()
                        place.y = (event.rawY - grabY).toInt()
                        windows.updateViewLayout(view, place)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    hold.onUp()
                    handler.removeCallbacks(poll)
                    if (hold.dragging && !fired) view.context.trialLog("SOS button moved, so no alarm")
                    if (event.actionMasked == MotionEvent.ACTION_UP && !fired && !hold.dragging) {
                        Toast.makeText(view.context, "Hold for SOS", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            true
        }
        windows.addView(view, place)
    }

    fun hide() {
        handler.removeCallbacks(poll)
        windows.removeView(view)
    }
}

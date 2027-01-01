package com.civicmaps.duress.alarm

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.edit
import com.civicmaps.duress.R
import com.civicmaps.duress.ui.Tokens

/** The place the officer gave the button. */
class ButtonPlace(context: Context) {
    private val kept = context.getSharedPreferences("button", Context.MODE_PRIVATE)
    var place: Place
        get() = Place(kept.getFloat("x", 1f), kept.getFloat("y", 0.5f))
        set(value) = kept.edit {
            putFloat("x", value.x)
            putFloat("y", value.y)
        }

    fun reset() = kept.edit { clear() }
}

/** How the button looks. [said] is for a screen reader. */
enum class Face(@param:DrawableRes val icon: Int, val word: String, val back: Color, val front: Color, val edge: Color, val said: String) {
    Ready(R.drawable.ic_siren, "SOS", Tokens.StatusEmergency, Tokens.Surface, Tokens.Surface, "SOS button. Hold for one second."),
    Sending(R.drawable.ic_refresh_cw, "SENDING", Tokens.StatusAlertBg, Tokens.StatusAlertText, Tokens.StatusAlertText, "SENDING. Your alarm is not sent yet. Opens your alarm."),
    Sent(R.drawable.ic_check, "SENT", Tokens.Primary, Tokens.Surface, Tokens.Surface, "SENT. Opens your alarm."),
    Coming(R.drawable.ic_users, "", Tokens.Primary, Tokens.Surface, Tokens.Surface, " responding. Opens your alarm."),
}

/** Floats over every app: hold to raise an alarm, drag to move. */
class SosButton(private val context: Context, private val overlays: Overlays, private val onHold: () -> Unit, private val onTap: () -> Unit) {
    private val kept = ButtonPlace(context)
    private val size = context.px(SIZE_DP)
    private val ringSize = context.px(RING_DP)
    private val at = Overlays.place(size, size)
    private val view = SosView(context, size, ::dragged, ::dropped, ::holding, onHold, onTap)
    private var ring: RingView? = null
    private var covered = 0

    /** Shows it, or moves it to its place after the screen or the setting changed. */
    fun show() {
        val (x, y) = kept.place
        val room = room()
        at.x = (x * room.first).toInt()
        at.y = (y * room.second).toInt().coerceAtLeast(covered).coerceAtMost(room.second)
        if (view.parent == null) overlays.add(view, at) else overlays.move(view, at)
    }

    /** Keeps clear of the top [px] of the screen. */
    fun below(px: Int) {
        covered = px
        if (view.parent != null) show()
    }

    fun hide() {
        holding(null)
        view.forget()
        overlays.remove(view)
    }

    fun face(face: Face, responding: Int = 0) = view.face(face, responding)

    private fun room(): Pair<Int, Int> = context.resources.displayMetrics.let { it.widthPixels - size to it.heightPixels - size }

    private fun dragged(dx: Float, dy: Float) {
        at.x += dx.toInt()
        at.y += dy.toInt()
        overlays.move(view, at)
    }

    private fun dropped() {
        val (x, y) = room()
        kept.place = nearestEdge(at.x, at.y, x, y)
        show()
    }

    /** A ring that fills around the finger. It takes no touches, so the button keeps them. */
    private fun holding(since: Long?) {
        ring?.let(overlays::remove)
        ring = null
        if (since == null) return
        val place = Overlays.place(ringSize, ringSize, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS).apply {
            x = at.x - (ringSize - size) / 2
            y = at.y - (ringSize - size) / 2
        }
        ring = RingView(context, since).takeIf { overlays.add(it, place) }
    }

    private companion object {
        const val SIZE_DP = 76
        const val RING_DP = 104
    }
}

@SuppressLint("ViewConstructor") // Only ever made here.
class RingView(context: Context, private val since: Long) : View(context) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.px(7).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        val inset = line.strokeWidth
        val part = ((SystemClock.uptimeMillis() - since) / HoldDetector.HOLD_MS.toFloat()).coerceAtMost(1f)
        line.color = Tokens.Neutral300.toArgb()
        canvas.drawArc(inset, inset, width - inset, height - inset, 0f, 360f, false, line)
        line.color = Tokens.Primary.toArgb()
        canvas.drawArc(inset, inset, width - inset, height - inset, -90f, 360 * part, false, line)
        postInvalidateOnAnimation()
    }
}

@SuppressLint("ViewConstructor") // Only ever made here.
class SosView(
    context: Context, size: Int, private val onDrag: (Float, Float) -> Unit, private val onDrop: () -> Unit,
    private val onHolding: (Long?) -> Unit, private val onHold: () -> Unit, private val onTap: () -> Unit,
) : View(context) {
    private val hold = HoldDetector(reachPx = size / 2f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = context.sans
        fontVariationSettings = weight(800)
    }
    private var face = Face.Ready
    private var count = 0
    private var fired = false
    private var moved = false
    private var lastX = 0f
    private var lastY = 0f

    init {
        face(Face.Ready, 0)
    }

    private val poll = object : Runnable {
        override fun run() {
            if (!hold.poll(SystemClock.uptimeMillis())) {
                postDelayed(this, 25)
                return
            }
            fired = true
            onHolding(null)
            onHold()
        }
    }

    fun face(next: Face, responding: Int) {
        face = next
        count = responding
        contentDescription = if (next == Face.Coming) "$responding${next.said}" else next.said
        invalidate()
    }

    /** The button is being taken away: a finger still on it must not raise an alarm. */
    fun forget() {
        removeCallbacks(poll)
        hold.onUp()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fired = false
                moved = false
                lastX = event.rawX
                lastY = event.rawY
                val now = SystemClock.uptimeMillis()
                hold.onDown(event.rawX, event.rawY, now)
                if (face == Face.Ready) onHolding(now)
                postDelayed(poll, 25)
            }
            MotionEvent.ACTION_MOVE -> {
                hold.onMove(event.rawX, event.rawY)
                if (hold.dragging && !fired) {
                    if (!moved) onHolding(null)
                    moved = true
                    removeCallbacks(poll)
                    onDrag(event.rawX - lastX, event.rawY - lastY)
                    lastX = event.rawX
                    lastY = event.rawY
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                forget()
                onHolding(null)
                if (moved) onDrop() else if (!fired && event.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTap()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
        info.isClickable = true
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
        if (face == Face.Ready) info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, "Send SOS alarm"))
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (action != AccessibilityNodeInfo.ACTION_LONG_CLICK) return super.performAccessibilityAction(action, arguments)
        onHold()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val middle = width / 2f
        val edge = context.px(4).toFloat()
        paint.color = face.edge.toArgb()
        canvas.drawCircle(middle, middle, middle, paint)
        paint.color = face.back.toArgb()
        canvas.drawCircle(middle, middle, middle - edge, paint)
        val word = if (face == Face.Coming) "$count" else face.word
        val half = context.px(14)
        val top = context.px(14)
        context.icon(face.icon, face.front.toArgb()).apply {
            setBounds(middle.toInt() - half, top, middle.toInt() + half, top + 2 * half)
            draw(canvas)
        }
        paint.color = face.front.toArgb()
        paint.textSize = context.px(if (face == Face.Sending) 11 else 14).toFloat()
        canvas.drawText(word, middle, context.px(57).toFloat(), paint)
    }
}

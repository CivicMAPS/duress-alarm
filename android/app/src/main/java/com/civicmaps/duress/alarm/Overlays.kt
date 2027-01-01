package com.civicmaps.duress.alarm

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.toArgb
import com.civicmaps.duress.R
import com.civicmaps.duress.ui.Tokens

/** Views over other apps. None of them may ever bring the app down, so a refusal is only noted. */
class Overlays(private val context: Context) {
    private val windows = context.getSystemService(WindowManager::class.java)

    fun add(view: View, place: WindowManager.LayoutParams) = attempt { if (Settings.canDrawOverlays(context)) windows.addView(view, place) } && view.parent != null
    fun move(view: View, place: WindowManager.LayoutParams) = attempt { windows.updateViewLayout(view, place) }
    fun remove(view: View) = attempt { if (view.parent != null) windows.removeViewImmediate(view) }

    @SuppressLint("LogNotTimber")
    private fun attempt(change: () -> Unit) = try {
        change()
        true
    } catch (e: RuntimeException) {
        Log.w("Duress", "overlay refused: ${e.javaClass.simpleName}")
        false
    }

    companion object {
        fun place(width: Int, height: Int, flags: Int = 0) = WindowManager.LayoutParams(
            width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or flags, PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
    }
}

fun Context.px(dp: Int) = (dp * resources.displayMetrics.density).toInt()

val Context.sans: Typeface get() = resources.getFont(R.font.dm_sans)

/** DM Sans is one file that holds every weight. */
fun weight(of: Int) = "'wght' $of"

fun Context.icon(@DrawableRes id: Int, colour: Int): Drawable = getDrawable(id)!!.mutate().apply { setTint(colour) }

fun rounded(colour: Int, radius: Float) = GradientDrawable().apply {
    setColor(colour)
    cornerRadius = radius
}

/** One silent message near the top of the screen. A new one replaces it, and a tap opens the alarm. */
class Popup(private val context: Context, private val overlays: Overlays, private val onTap: () -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var body: TextView? = null

    /** Stays until [hide] unless [forMs] is given. */
    fun show(@DrawableRes icon: Int, title: String, words: String, forMs: Long? = null) {
        hide()
        val ink = Tokens.Neutral900.toArgb()
        val second = text(words, 400, ink)
        val card = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Tokens.Surface.toArgb(), context.px(8).toFloat())
            elevation = context.px(8).toFloat()
            setPadding(context.px(14), context.px(14), context.px(14), context.px(14))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(ImageView(context).apply { setImageDrawable(context.icon(icon, ink)) }, context.px(28), context.px(28))
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(context.px(12), 0, 0, 0)
                    addView(text(title, 700, ink))
                    addView(second)
                },
            )
            setOnClickListener {
                hide()
                onTap()
            }
        }
        val width = context.resources.displayMetrics.widthPixels - context.px(24)
        val place = Overlays.place(width, WindowManager.LayoutParams.WRAP_CONTENT).apply {
            x = context.px(12)
            y = context.px(12)
        }
        if (!overlays.add(card, place)) return
        view = card
        body = second
        if (forMs != null) handler.postDelayed(::hide, forMs)
    }

    /** Changes the second line, if it is showing. It still goes away when it would have. */
    fun say(words: String) {
        body?.text = words
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        view?.let(overlays::remove)
        view = null
        body = null
    }

    private fun text(words: String, weight: Int, colour: Int) = TextView(context).apply {
        text = words
        setTextColor(colour)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = context.sans
        fontVariationSettings = weight(weight)
    }
}

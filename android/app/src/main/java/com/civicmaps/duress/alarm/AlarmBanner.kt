package com.civicmaps.duress.alarm

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import com.civicmaps.duress.R
import com.civicmaps.duress.ui.Tokens

/** The CivicMAPS Code 1 banner changes between two reds, each for half of its 900 ms. */
const val FLASH_MS = 450L

/** Who needs help, as one line. */
fun needsHelp(alarm: Alarm, more: Int) =
    "${alarm.lastName} ${alarm.number} needs help" + when (more) {
        0 -> ""
        1 -> ". 1 more alarm"
        else -> ". $more more alarms"
    }

/** Shown over whatever app is open. */
class AlarmBanner(private val context: Context, private val overlays: Overlays, private val onHeight: (Int) -> Unit, private val onAcknowledge: (Alarm) -> Unit) {
    private var view: BannerView? = null

    /** False when it cannot be shown. */
    fun show(alarm: Alarm, more: Int): Boolean {
        val banner = view ?: BannerView(context).also {
            if (!overlays.add(it, Overlays.place(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT))) return false
            view = it
            it.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ -> onHeight(bottom - top) }
        }
        banner.show(needsHelp(alarm, more)) { onAcknowledge(alarm) }
        return true
    }

    fun hide() {
        view?.let(overlays::remove) ?: return
        view = null
        onHeight(0)
    }
}

@SuppressLint("ViewConstructor") // Only ever made here.
class BannerView(context: Context) : LinearLayout(context) {
    val strip = FlashingStrip(context)
    private val message = text(context, 18f, 700)
    private val acknowledge = Button(context).apply {
        text = ACKNOWLEDGE
        isAllCaps = false
        typeface = context.sans
        fontVariationSettings = weight(700)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setTextColor(Tokens.Primary.toArgb())
        background = rounded(Tokens.Surface.toArgb(), context.px(8).toFloat())
        stateListAnimator = null
        minHeight = context.px(60)
    }

    init {
        orientation = VERTICAL
        strip.addView(ImageView(context).apply { setImageDrawable(context.icon(R.drawable.ic_siren, Tokens.Surface.toArgb())) }, context.px(28), context.px(28))
        val tag = text(context, 14f, 800).apply {
            text = CODE_1
            background = rounded(Tokens.PrimaryDark.toArgb(), context.px(4).toFloat())
            setPadding(context.px(8), context.px(5), context.px(8), context.px(5))
        }
        strip.addView(tag, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { setMargins(context.px(12), 0, context.px(12), 0) })
        strip.addView(message, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(strip, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        val below = LinearLayout(context).apply {
            setBackgroundColor(Tokens.PrimaryDark.toArgb())
            setPadding(context.px(12), context.px(12), context.px(12), context.px(12))
            addView(acknowledge, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(below, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_ASSERTIVE
    }

    fun show(words: String, onAcknowledge: () -> Unit) {
        if (message.text.toString() != words) message.text = words
        acknowledge.setOnClickListener { onAcknowledge() }
    }

    private fun text(context: Context, size: Float, heavy: Int) = TextView(context).apply {
        setTextColor(Tokens.Surface.toArgb())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = context.sans
        fontVariationSettings = weight(heavy)
    }
}

@SuppressLint("ViewConstructor") // Only ever made here.
class FlashingStrip(context: Context) : LinearLayout(context) {
    var colour = Tokens.StatusEmergency.toArgb()
        private set
    private val flash = object : Runnable {
        override fun run() {
            colour = if (colour == Tokens.StatusEmergency.toArgb()) Tokens.StatusEmergencyDeep.toArgb() else Tokens.StatusEmergency.toArgb()
            setBackgroundColor(colour)
            postDelayed(this, FLASH_MS)
        }
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.px(76)
        setPadding(context.px(14), context.px(8), context.px(14), context.px(8))
        setBackgroundColor(colour)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (ValueAnimator.areAnimatorsEnabled()) postDelayed(flash, FLASH_MS)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(flash)
        super.onDetachedFromWindow()
    }
}

private const val CODE_1 = "CODE 1"
const val ACKNOWLEDGE = "Acknowledge and respond"

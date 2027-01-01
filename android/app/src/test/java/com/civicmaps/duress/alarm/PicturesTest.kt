package com.civicmaps.duress.alarm

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Pictures of what floats over other apps, to compare with docs/design. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-480dpi")
class PicturesTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun picture(name: String, view: View, width: Int, height: Int = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)) {
        val frame = FrameLayout(app).apply {
            setBackgroundColor(0xFFD5D9E0.toInt())
            addView(view)
        }
        frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), height)
        frame.layout(0, 0, frame.measuredWidth, frame.measuredHeight)
        Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888).also { frame.draw(Canvas(it)) }.captureRoboImage("build/screens/$name.png")
    }

    @Test
    fun `the button in each state, and the banner`() {
        val size = app.px(76)
        for (face in Face.entries) {
            val exactly = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
            picture("button-$face", SosView(app, size, { _, _ -> }, {}, {}, {}, {}).apply { face(face, 2) }, size, exactly)
        }
        picture("D1", BannerView(app).apply { show(needsHelp(alarm("b", "JONES"), 0)) {} }, app.px(390))
        picture("D1-two", BannerView(app).apply { show(needsHelp(alarm("b", "JONES"), 1)) {} }, app.px(390))
    }
}

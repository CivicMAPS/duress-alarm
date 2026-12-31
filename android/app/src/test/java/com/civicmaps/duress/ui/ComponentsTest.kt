package com.civicmaps.duress.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.civicmaps.duress.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The text as drawn, not the value behind it. */
fun SemanticsNodeInteraction.layout(): TextLayoutResult {
    val found = mutableListOf<TextLayoutResult>()
    check(fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(found))
    return found.single()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-480dpi")
class ComponentsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `buttons are large enough to press`() {
        compose.setContent { DuressTheme { Column { PrimaryButton("Go", {}); SecondaryButton("Later", {}); AppHeader("Title", onBack = {}) } } }
        for (name in listOf("Go", "Later")) compose.onNodeWithText(name).assertHeightIsAtLeast(44.dp)
        compose.onNodeWithContentDescription("Back").assertHeightIsAtLeast(44.dp).assertWidthIsAtLeast(44.dp)
    }

    @Test
    fun `every kind of badge says its state in words`() {
        compose.setContent { DuressTheme { Column { StatusKind.entries.forEach { StatusBadge(it, R.drawable.ic_check, "STATE ${it.name}") } } } }
        StatusKind.entries.forEach { compose.onNodeWithText("STATE ${it.name}").assertIsDisplayed() }
    }

    @Test
    fun `no button text is cut off at twice the font size`() {
        val long = listOf("Save and continue to the next step", "Do this later")
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(3f, fontScale = 2f)) {
                DuressTheme { Column(Modifier.width(320.dp)) { PrimaryButton(long[0], {}, icon = R.drawable.ic_check); SecondaryButton(long[1], {}) } }
            }
        }
        for (text in long) {
            // Not hasVisualOverflow: it is also true when short text is offered more width than it needs.
            val shown = compose.onNodeWithText(text, useUnmergedTree = true).layout()
            assertFalse(text, shown.didOverflowHeight)
            for (line in 0 until shown.lineCount) assertTrue(text, shown.getLineRight(line) - shown.getLineLeft(line) <= shown.size.width + 1)
        }
    }

    @Test
    fun `a password is hidden until asked for`() {
        compose.setContent { DuressTheme { PasswordField("Password", TextFieldState("secret words")) } }
        fun drawn() = compose.onNodeWithContentDescription("Password").layout().layoutInput.text.text
        assertEquals("•".repeat(12), drawn())
        compose.onNodeWithContentDescription("Show password").assertHeightIsAtLeast(44.dp).performClick()
        assertEquals("secret words", drawn())
        compose.onNodeWithContentDescription("Hide password").assertIsDisplayed()
    }

    @Test
    fun `a busy button cannot be pressed twice`() {
        var pressed = 0
        compose.setContent { DuressTheme { PrimaryButton("Sign on", { pressed++ }, busy = true) } }
        compose.onNodeWithText("Sign on").assertIsNotEnabled().performClick()
        assertEquals(0, pressed)
    }

    @Test
    fun `the test copy says so on every screen`() {
        compose.setContent { DuressTheme { Screen { } } }
        compose.onNodeWithText("TEST COPY", substring = true).assertIsDisplayed()
    }
}

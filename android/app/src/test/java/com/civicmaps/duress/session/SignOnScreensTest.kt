package com.civicmaps.duress.session

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.civicmaps.duress.capture
import com.civicmaps.duress.setup.SetupItem
import com.civicmaps.duress.setup.SetupListScreen
import com.civicmaps.duress.setup.SetupStepScreen
import com.civicmaps.duress.setup.WrongProfileScreen
import com.civicmaps.duress.show
import java.io.File
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w390dp-h844dp-480dpi")
class SignOnScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()
    private var answer: SignOnResult = SignOnResult.NoConnection
    private val asked = mutableListOf<String>()
    private val model by lazy {
        val key = KeyGenerator.getInstance("AES").generateKey()
        SignOnModel(SessionStore(File(folder.root, "s")) { key }) { code, login, _, _ -> asked += "$code $login"; answer }
    }
    private val someDone = SetupItem.entries.associateWith { it.ordinal < 3 }

    @Test
    fun `A1 and A2 sign on, failing without a connection`() {
        compose.show("A1") { SignOnScreen(model) }
        compose.onNodeWithContentDescription("Organisation code").performTextInput("EXAMPLE")
        compose.onNodeWithContentDescription("Email or officer number").performTextInput("4821")
        compose.onNodeWithContentDescription("Password").performTextInput("not a real one")
        compose.onNodeWithText("Sign on").performClick()
        compose.onNodeWithText("Try again").assertIsDisplayed()
        compose.onNodeWithText("Not signed on").assertIsDisplayed()
        assertEquals(listOf("EXAMPLE 4821"), asked)
        compose.capture("A2")
    }

    @Test
    fun `A3 choose a password`() {
        answer = SignOnResult.NewPasswordNeeded
        listOf(model.code to "EXAMPLE", model.login to "4821", model.password to "x").forEach { (f, t) -> f.setTextAndPlaceCursorAtEnd(t) }
        compose.show("A3-before") { SignOnScreen(model) }
        compose.onNodeWithText("Sign on").performClick()
        compose.onNodeWithText("Save and continue").assertIsDisplayed()
        compose.capture("A3")
    }

    @Test
    fun `A4 the setup list says what is done`() {
        compose.show("A4") { SetupListScreen(someDone, onContinue = {}, onBack = null) }
        compose.onNodeWithText("3 of 8 done").assertIsDisplayed()
        compose.onNodeWithText("Continue").assertIsDisplayed()
    }

    @Test
    fun `A5 one step says why and what to tap`() {
        var tapped = ""
        compose.show("A5") { SetupStepScreen(SetupItem.Location, onOpen = { tapped += "open " }, onLater = { tapped += "later" }, onBack = {}) }
        compose.onNodeWithText("Step 4 of 8").assertIsDisplayed()
        compose.onNodeWithText("Open settings").performClick()
        compose.onNodeWithText("Do this later").performClick()
        assertEquals("open later", tapped)
    }

    @Test
    fun `the battery step names Samsung's own list, which Android cannot check`() {
        compose.show("A5-battery") { SetupStepScreen(SetupItem.Battery, {}, {}, {}) }
        compose.onNodeWithText("Never auto sleeping apps", substring = true).assertExists()
    }

    @Test
    fun `a grey switch is explained`() {
        compose.show("A5-overlay") { SetupStepScreen(SetupItem.Overlay, {}, {}, {}) }
        compose.onNodeWithText("Allow restricted settings", substring = true).assertExists()
    }

    @Test
    fun `outside the personal profile there is no sign on`() {
        compose.show("wrong-profile") { WrongProfileScreen() }
        compose.onNodeWithText("Install it in your personal profile").assertIsDisplayed()
    }
}

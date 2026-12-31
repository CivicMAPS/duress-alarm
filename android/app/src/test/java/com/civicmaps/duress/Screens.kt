package com.civicmaps.duress

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onRoot
import com.civicmaps.duress.ui.DuressTheme
import com.github.takahirom.roborazzi.captureRoboImage

/** Shows one screen, keeps a picture of it in build/screens to compare with docs/design. */
fun AndroidComposeTestRule<*, ComponentActivity>.show(name: String, screen: @Composable () -> Unit) {
    setContent { DuressTheme { screen() } }
    capture(name)
}

fun AndroidComposeTestRule<*, ComponentActivity>.capture(name: String) {
    waitForIdle()
    onRoot().captureRoboImage("build/screens/$name.png")
}

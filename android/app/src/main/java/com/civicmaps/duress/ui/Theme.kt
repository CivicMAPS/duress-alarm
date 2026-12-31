@file:OptIn(ExperimentalTextApi::class)

package com.civicmaps.duress.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.civicmaps.duress.R

private fun family(resource: Int, vararg weights: Int) = FontFamily(
    weights.map { Font(resource, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) },
)

private val Sans = family(R.font.dm_sans, 400, 500, 600, 700)
private val Mono = family(R.font.jetbrains_mono, 400, 500, 700)

private fun text(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, family: FontFamily = Sans) =
    TextStyle(fontFamily = family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

object Civic {
    val display = text(32, 40, FontWeight.Bold)
    val title = text(24, 30, FontWeight.Bold)
    val heading = text(18, 23, FontWeight.Bold)
    val body = text(16, 23)
    val bodyBold = text(16, 21, FontWeight.Bold)
    val button = text(17, 22, FontWeight.SemiBold)
    val label = text(15, 20, FontWeight.SemiBold)
    val small = text(14, 19)
    val badge = text(13, 17, FontWeight.Bold)
    val mono = text(16, 22, FontWeight.Medium, Mono)
}

/** The drawings are light only, so the app does not follow the phone's dark setting. */
@Composable
fun DuressTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(
        primary = Tokens.Primary, onPrimary = Tokens.Surface, background = Tokens.SurfaceRaised, onBackground = Tokens.Neutral900,
        surface = Tokens.Surface, onSurface = Tokens.Neutral900, onSurfaceVariant = Tokens.Neutral700, surfaceContainerLow = Tokens.Surface,
        outline = Tokens.Neutral500, error = Tokens.StatusEmergency,
    ),
    typography = Typography(bodyLarge = Civic.body, bodyMedium = Civic.body, bodySmall = Civic.small, labelLarge = Civic.button),
    content = content,
)

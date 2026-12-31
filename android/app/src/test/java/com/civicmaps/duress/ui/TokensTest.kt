package com.civicmaps.duress.ui

import androidx.compose.ui.graphics.toArgb
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokensTest {
    @Test
    fun `every colour equals the design token it names`() {
        val light = File("../../docs/design/civicmaps-tokens.css").readText().substringBefore("[data-theme=\"dark\"]")
        val css = Regex("""(--[\w-]+):\s*#([0-9A-Fa-f]{6});""").findAll(light).associate { it.groupValues[1] to it.groupValues[2].uppercase() }
        assertTrue(Tokens.all.size > 25)
        for ((name, colour) in Tokens.all) {
            assertEquals(name, css[name], "%06X".format(colour.toArgb() and 0xFFFFFF))
        }
    }
}

package com.civicmaps.duress.ui

import androidx.compose.ui.graphics.Color

/** The CivicMAPS design tokens this app uses (docs/design/civicmaps-tokens.css). A test keeps them equal. */
object Tokens {
    private val named = mutableMapOf<String, Color>()
    val all: Map<String, Color> get() = named

    private fun token(name: String, rgb: Long) = Color(0xFF000000 or rgb).also { named[name] = it }

    val Primary = token("--civic-primary", 0x1B2A4A)
    val PrimaryLight = token("--civic-primary-light", 0x2C3E6B)
    val PrimaryDark = token("--civic-primary-dark", 0x0F1A32)
    val Accent = token("--civic-accent", 0xD4A843)
    val AccentDark = token("--civic-accent-dark", 0xB08A2E)
    val AccentLight = token("--civic-accent-light", 0xE8C46A)
    val MapCanvas = token("--map-canvas", 0x0F1A32)
    val Neutral200 = token("--civic-neutral-200", 0xD5D9E0)
    val Neutral300 = token("--civic-neutral-300", 0xB0B7C3)
    val Neutral500 = token("--civic-neutral-500", 0x636E80)
    val Neutral600 = token("--civic-neutral-600", 0x4A5568)
    val Neutral700 = token("--civic-neutral-700", 0x374151)
    val Neutral900 = token("--civic-neutral-900", 0x111827)
    val Surface = token("--civic-surface", 0xFFFFFF)
    val SurfaceRaised = token("--civic-surface-raised", 0xF7F8FA)
    val SurfaceSunken = token("--civic-surface-sunken", 0xECEEF2)
    val StatusEmergency = token("--status-emergency", 0xDC2626)
    val StatusEmergencyDeep = token("--status-emergency-deep", 0x991B1B)
    val StatusEmergencyText = token("--status-emergency-text", 0x991B1B)
    val StatusEmergencyBg = token("--status-emergency-bg", 0xFEF2F2)
    val StatusEmergencyBorder = token("--status-emergency-border", 0xFECACA)
    val StatusAlertText = token("--status-alert-text", 0x78350F)
    val StatusAlertBg = token("--status-alert-bg", 0xFFFBEB)
    val StatusAlertBorder = token("--status-alert-border", 0xFDE68A)
    val StatusActive = token("--status-active", 0x16A34A)
    val StatusActiveStrong = token("--status-active-strong", 0x166534)
    val StatusActiveBg = token("--status-active-bg", 0xF0FDF4)
    val StatusActiveBorder = token("--status-active-border", 0xBBF7D0)
    val StatusPendingStrong = token("--status-pending-strong", 0x1E40AF)
    val StatusPendingBg = token("--status-pending-bg", 0xEFF6FF)
    val StatusPendingBorder = token("--status-pending-border", 0xBFDBFE)
    val PresenceInactive = token("--presence-inactive", 0x374151)
    val PresenceInactiveBg = token("--presence-inactive-bg", 0xF3F4F6)
}

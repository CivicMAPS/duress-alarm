package com.civicmaps.duress.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.civicmaps.duress.BuildConfig
import com.civicmaps.duress.R

private val Corner = RoundedCornerShape(8.dp)
private val SmallCorner = RoundedCornerShape(4.dp)

enum class StatusKind(val text: Color, val back: Color, val edge: Color) {
    Ok(Tokens.StatusActiveStrong, Tokens.StatusActiveBg, Tokens.StatusActiveBorder),
    Warning(Tokens.StatusAlertText, Tokens.StatusAlertBg, Tokens.StatusAlertBorder),
    Neutral(Tokens.PresenceInactive, Tokens.PresenceInactiveBg, Tokens.Neutral300),
    Info(Tokens.StatusPendingStrong, Tokens.StatusPendingBg, Tokens.StatusPendingBorder),
    Alarm(Tokens.StatusEmergencyText, Tokens.StatusEmergencyBg, Tokens.StatusEmergencyBorder),
}

/** Decoration only: the words beside it carry the meaning. */
@Composable
fun Icon(@DrawableRes icon: Int, size: Dp = 24.dp, tint: Color = Tokens.Neutral900) =
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(size), tint = tint)

/** Every screen starts here, so the test copy can never be mistaken for the real one. */
@Composable
fun Screen(back: Color = Tokens.SurfaceRaised, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Tokens.PrimaryDark).statusBarsPadding().background(back).navigationBarsPadding().imePadding()) {
        if (BuildConfig.TEST_COPY) {
            Text(
                "TEST COPY. NOT FOR EMERGENCIES.", style = Civic.badge, color = Tokens.StatusAlertText,
                modifier = Modifier.fillMaxWidth().background(Tokens.StatusAlertBg).padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        content()
    }
}

/** The scrolling part of a screen. [end] stays at the bottom, always in reach. */
@Composable
fun ColumnScope.Body(end: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
    )
    if (end != null) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = end)
}

/** A map above [content]. The map gets what the rest leaves, and never less than two fifths. [over] lies on the map. */
@Composable
fun ColumnScope.MapBody(map: @Composable () -> Unit, over: @Composable () -> Unit, end: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) =
    BoxWithConstraints(Modifier.weight(1f)) {
        val most = maxHeight * 0.6f
        Column {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                map()
                Box(Modifier.padding(12.dp)) { over() }
            }
            Column(Modifier.heightIn(max = most).background(Tokens.Surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
                end()
            }
        }
    }

@Composable
fun AppHeader(title: String, sub: String? = null, onBack: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().background(Tokens.Primary).heightIn(min = 60.dp).padding(start = if (onBack == null) 16.dp else 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) RoundIcon(R.drawable.ic_chevron_left, "Back", Tokens.Surface, onBack)
        Column(Modifier.weight(1f)) {
            Text(title, style = Civic.heading, color = Tokens.Surface, modifier = Modifier.semantics { heading() })
            if (sub != null) Text(sub, style = Civic.mono, color = Tokens.Surface)
        }
        trailing()
    }
}

@Composable
fun RoundIcon(@DrawableRes icon: Int, name: String, tint: Color, onClick: () -> Unit) =
    IconButton(onClick, Modifier.size(48.dp).semantics { contentDescription = name }) { Icon(icon, tint = tint) }

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, busy: Boolean = false) =
    WideButton(text, onClick, modifier, icon, !busy, Tokens.Primary, Tokens.Surface)

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null) =
    WideButton(text, onClick, modifier, icon, true, Tokens.Surface, Tokens.Primary)

@Composable
private fun WideButton(text: String, onClick: () -> Unit, modifier: Modifier, icon: Int?, enabled: Boolean, back: Color, front: Color) {
    Button(
        onClick, modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled, shape = Corner,
        colors = ButtonDefaults.buttonColors(back, front, back.copy(alpha = 0.5f), front), border = BorderStroke(1.dp, if (enabled) Tokens.Primary else Tokens.Neutral500),
    ) {
        if (icon != null) {
            Icon(icon, 22.dp, front)
            Spacer(Modifier.size(10.dp))
        }
        Text(text, style = Civic.button)
    }
}

@Composable
fun InfoCard(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().background(Tokens.Surface, Corner).border(1.dp, Tokens.Neutral200, Corner).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
)

/** Rows with a line between them. */
@Composable
fun RowCard(vararg rows: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().background(Tokens.Surface, Corner).border(1.dp, Tokens.Neutral200, Corner).padding(horizontal = 16.dp, vertical = 4.dp),
) {
    rows.forEachIndexed { i, row ->
        if (i > 0) HorizontalDivider(color = Tokens.Neutral200)
        row()
    }
}

@Composable
fun SettingRow(@DrawableRes icon: Int, title: String, sub: String, onClick: (() -> Unit)? = null, subColor: Color = Tokens.Neutral600, trailing: (@Composable () -> Unit)? = null) {
    Row(
        (if (onClick == null) Modifier.semantics(mergeDescendants = true) {} else Modifier.clickable(onClick = onClick)).fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon)
        Column(Modifier.weight(1f)) {
            Text(title, style = Civic.bodyBold, color = Tokens.Neutral900)
            Text(sub, style = Civic.small, color = subColor)
        }
        if (trailing != null) trailing() else if (onClick != null) Icon(R.drawable.ic_chevron_right)
    }
}

@Composable
fun StatusBadge(kind: StatusKind, @DrawableRes icon: Int, text: String) = Row(
    Modifier.background(kind.back, CircleShape).border(1.dp, kind.edge, CircleShape).padding(horizontal = 11.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, 15.dp, kind.text)
    Text(text, style = Civic.badge, color = kind.text)
}

/** Read out by a screen reader when it appears. */
@Composable
fun Notice(kind: StatusKind, title: String, body: String? = null) = Row(
    Modifier.fillMaxWidth().background(kind.back, Corner).border(1.dp, kind.text, Corner).padding(horizontal = 14.dp, vertical = 12.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Icon(if (kind == StatusKind.Warning || kind == StatusKind.Alarm) R.drawable.ic_triangle_alert else R.drawable.ic_info, 22.dp, kind.text)
    Column(Modifier.weight(1f)) {
        Text(title, style = Civic.bodyBold, color = kind.text)
        if (body != null) Text(body, style = Civic.small, color = kind.text)
    }
}

@Composable
fun CodeField(label: String, state: TextFieldState, keyboard: KeyboardOptions = KeyboardOptions.Default, onDone: () -> Unit = {}) = Labelled(label) {
    BasicTextField(
        state, Modifier.field(label), textStyle = fieldText, keyboardOptions = keyboard.copy(autoCorrectEnabled = false),
        onKeyboardAction = { default -> default(); onDone() }, lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(Tokens.Primary),
        decorator = { input -> FieldFrame({}, input) },
    )
}

@Composable
fun PasswordField(label: String, state: TextFieldState, action: ImeAction = ImeAction.Done, onDone: () -> Unit = {}) = Labelled(label) {
    var shown by remember { mutableStateOf(false) }
    BasicSecureTextField(
        state, Modifier.field(label), textStyle = fieldText, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = action),
        onKeyboardAction = { default -> default(); onDone() }, cursorBrush = SolidColor(Tokens.Primary),
        decorator = { input ->
            FieldFrame({
                RoundIcon(if (shown) R.drawable.ic_eye_off else R.drawable.ic_eye, if (shown) "Hide password" else "Show password", Tokens.Neutral900) { shown = !shown }
            }, input)
        },
        textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
    )
}

private val fieldText = Civic.mono.copy(color = Tokens.Neutral900)

private fun Modifier.field(label: String) = this.fillMaxWidth().semantics { contentDescription = label }

@Composable
private fun Labelled(label: String, field: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(label, style = Civic.label, color = Tokens.Neutral900, modifier = Modifier.clearAndSetSemantics {})
    field()
}

@Composable
private fun FieldFrame(trailing: @Composable () -> Unit, input: @Composable () -> Unit) = Row(
    Modifier.heightIn(min = 52.dp).background(Tokens.Surface, SmallCorner).border(1.dp, Tokens.Neutral500, SmallCorner).padding(start = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) { input() }
    trailing()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)), containerColor = Tokens.Surface) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }

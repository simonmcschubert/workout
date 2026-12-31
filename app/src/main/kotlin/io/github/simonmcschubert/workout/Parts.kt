package io.github.simonmcschubert.workout

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.simonmcschubert.workout.core.Plan
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val Night = Color(0xFF0F1415)
val Surface = Color(0xFF1B2224)
val Raised = Color(0xFF2B3538)
val Line = Color(0xFF313C3F)
val Light = Color(0xFFF4F7F6)
val Dim = Color(0xFFAEBABD)

/** Text on light or colored areas. */
val Ink = Color(0xFF0B1112)

/** Zones 1 to 5. */
val ZoneColors = listOf(0xFFA9B7BC, 0xFF4FB4F2, 0xFF4CCB74, 0xFFFFAE2B, 0xFFFF6B57).map(::Color)

private val CardShape = RoundedCornerShape(18.dp)

/** Always dark, so the app looks the same before, while and after rowing. */
@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(
        primary = Light, onPrimary = Ink, background = Night, onBackground = Light, surface = Night, onSurface = Light,
        surfaceContainerLow = Color(0xFF20282A), onSurfaceVariant = Dim, outline = Dim,
    ),
) { CompositionLocalProvider(LocalContentColor provides Light, content = content) }

@Composable
fun Label(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    color: Color = LocalContentColor.current,
    align: TextAlign = TextAlign.Start,
    lines: Int = Int.MAX_VALUE,
) = BasicText(
    text, modifier,
    TextStyle(color = color, fontSize = size.sp, lineHeight = (size * 1.3).sp, fontWeight = weight, textAlign = align, fontFeatureSettings = "tnum"),
    maxLines = lines, overflow = TextOverflow.Ellipsis,
)

/** Decoration next to a text; [IconButton] is the one to tap. */
@Composable
fun Icon(image: ImageVector, modifier: Modifier = Modifier, size: Dp = 24.dp, color: Color = LocalContentColor.current) =
    Image(rememberVectorPainter(image), null, modifier.size(size), colorFilter = ColorFilter.tint(color))

@Composable
fun IconButton(image: ImageVector, description: String, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
    Alignment.Center,
) { Icon(image, size = 26.dp) }

/** The phone's own condensed font: the narrower the digits, the larger they can be. */
private val Digits: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

/** Height of a digit in relation to the font size. */
private const val DIGIT_HEIGHT = 0.711f

/**
 * A number whose digits are exactly [height] tall, or as tall as the width
 * allows. The size does not change while only the digits do.
 */
@Composable
fun Num(text: String, height: Dp, modifier: Modifier = Modifier, color: Color = Light) {
    val paint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Digits
            fontFeatureSettings = "tnum"
            letterSpacing = -0.03f
        }
    }
    val widest = text.map { if (it.isDigit()) '0' else it }.joinToString("")
    Layout(
        modifier
            .semantics { this.text = AnnotatedString(text) }
            .drawBehind {
                paint.color = color.toArgb()
                paint.textSize = size.height / DIGIT_HEIGHT
                drawIntoCanvas { it.nativeCanvas.drawText(text, 0f, size.height, paint) }
            },
    ) { _, constraints ->
        paint.textSize = 100f
        val widthPerSize = paint.measureText(widest) / 100
        val size = minOf(height.toPx() / DIGIT_HEIGHT, constraints.maxWidth / widthPerSize)
        layout((size * widthPerSize).roundToInt(), (size * DIGIT_HEIGHT).roundToInt()) {}
    }
}

/**
 * A screen with its title, and the way back if it is not one of the three main
 * ones. [content] scrolls, [foot] stays in reach below it.
 */
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)? = null,
    cancels: Boolean = false,
    action: (@Composable () -> Unit)? = null,
    foot: (@Composable RowScope.() -> Unit)? = null,
    scrolls: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.fillMaxSize().background(Night).statusBarsPadding()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(if (cancels) Icons.Close else Icons.Back, if (cancels) "Cancel" else "Back", onBack)
        Label(
            title, if (onBack == null) 30 else 24, Modifier.weight(1f).padding(horizontal = if (onBack == null) 12.dp else 8.dp).semantics { heading() },
            FontWeight.Bold, lines = 1,
        )
        action?.invoke()
    }
    Column(
        Modifier.weight(1f).fillMaxWidth().then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(start = 20.dp, top = 4.dp, end = 20.dp, bottom = if (scrolls) 20.dp else 0.dp),
        content = content,
    )
    if (foot != null) Row(Modifier.fillMaxWidth().padding(20.dp, 10.dp, 20.dp, 12.dp), Arrangement.spacedBy(10.dp), content = foot)
}

/** [main] marks the one action a screen is there for. */
@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, main: Boolean = true, onClick: () -> Unit) = Row(
    modifier.heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(if (main) Light else Raised)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    val color = if (main) Ink else Light
    if (icon != null) Icon(icon, size = 22.dp, color = color)
    Label(text, 20, Modifier.weight(1f, fill = false), FontWeight.Bold, color, TextAlign.Center)
}

@Composable
fun SmallButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, main: Boolean = false, onClick: () -> Unit) = Row(
    modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp)).background(if (main) Light else Raised)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 6.dp),
    Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
) {
    val color = if (main) Ink else Light
    if (icon != null) Icon(icon, size = 20.dp, color = color)
    Label(text, 17, weight = FontWeight.Bold, color = color, align = TextAlign.Center)
}

/** The name of the group below it. */
@Composable
fun Section(text: String, first: Boolean = false) =
    Label(text, 17, Modifier.padding(top = if (first) 4.dp else 24.dp, bottom = 10.dp).semantics { heading() }, FontWeight.Bold)

/** Rows that belong together, with lines between them. */
@Composable
fun Group(vararg rows: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().clip(CardShape).background(Surface)) {
    rows.forEachIndexed { i, row ->
        if (i > 0) Divider()
        row()
    }
}

@Composable
fun Divider() = Spacer(Modifier.fillMaxWidth().height(1.dp).background(Line))

/** One line in a [Group] or [Sheet]. */
@Composable
fun Item(
    title: String,
    modifier: Modifier = Modifier,
    details: String? = null,
    icon: ImageVector? = null,
    side: Dp = 18.dp,
    end: @Composable () -> Unit = {},
) = Row(
    modifier.fillMaxWidth().heightIn(min = 64.dp).padding(side, 10.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    if (icon != null) Icon(icon)
    Column(Modifier.weight(1f)) {
        Label(title, 18, weight = FontWeight.Medium)
        if (details != null) Label(details, 15, color = Dim)
    }
    end()
}

/** One of the things to do in a [Sheet]. Without [onClick] it can't be done now, and [details] say why. */
@Composable
fun Action(title: String, details: String?, icon: ImageVector, onClick: (() -> Unit)?) = Item(
    title, Modifier.clickable(enabled = onClick != null, role = Role.Button) { onClick?.invoke() }.alpha(if (onClick == null) 0.6f else 1f),
    details, icon, side = 0.dp,
)

/** A field for a short text. [hint] shows while it is empty. */
@Composable
fun TextLine(state: TextFieldState, description: String, length: Int, modifier: Modifier = Modifier, hint: String = "", onDone: (() -> Unit)? = null) =
    BasicTextField(
        state, modifier.fillMaxWidth().semantics { contentDescription = description },
        inputTransformation = InputTransformation.maxLengthTrim(length),
        textStyle = TextStyle(Light, 20.sp), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(Light),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        onKeyboardAction = { usual -> if (onDone != null) onDone() else usual() },
        decorator = { inner ->
            Box(
                Modifier.border(2.dp, Color(0xFF6B787C), RoundedCornerShape(14.dp)).heightIn(min = 56.dp).padding(horizontal = 16.dp),
                Alignment.CenterStart,
            ) {
                if (state.text.isEmpty()) Label(hint, 20, color = Dim)
                inner()
            }
        },
    )

/** Columns have no room to wrap, so very large text settings count only in part. */
@Composable
fun Table(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.2f)), content = content)
}

/** Something to know about the screen it is on. */
@Composable
fun Hint(text: String) =
    Label(text, 16, Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Raised).padding(16.dp, 13.dp))

/**
 * A question or a choice over the screen. Back, a tap beside it and pulling it
 * down all cancel. `close` slides it away first and then does what it is given.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.(close: (then: () -> Unit) -> Unit) -> Unit) {
    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onClose, sheetState = state, contentColor = Light) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(22.dp, 0.dp, 22.dp, 20.dp)) {
            Label(title, 23, Modifier.padding(bottom = 8.dp).semantics { heading() }, FontWeight.Bold)
            content { then ->
                scope.launch { state.hide() }.invokeOnCompletion {
                    if (!state.isVisible) {
                        onClose()
                        then()
                    }
                }
            }
        }
    }
}

/** A sheet with an explanation, a way out and one thing to do. */
@Composable
fun Ask(title: String, text: String, action: String, onClose: () -> Unit, cancel: String = "Cancel", onAction: () -> Unit) =
    Sheet(title, onClose) { close ->
        Label(text, 17, color = Color(0xFFC3CDCF))
        SheetButtons(cancel, { close {} }, action) { close(onAction) }
    }

@Composable
fun SheetButtons(cancel: String, onCancel: () -> Unit, action: String? = null, onAction: () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(top = 22.dp), Arrangement.spacedBy(10.dp)) {
        BigButton(cancel, Modifier.weight(1f), main = false, onClick = onCancel)
        if (action != null) BigButton(action, Modifier.weight(1f), onClick = onAction)
    }

/** The shape of a workout: high while rowing, low in the rests. */
@Composable
fun PlanShape(plan: Plan, height: Dp, modifier: Modifier = Modifier) {
    val phases = remember(plan) { plan.phases }
    val gap = if (phases.size > 30) 1.dp else 3.dp
    Row(modifier.fillMaxWidth().height(height), Arrangement.spacedBy(gap), Alignment.Bottom) {
        for (phase in phases) {
            val shape = RoundedCornerShape(if (phases.size > 30) 1.dp else 3.dp)
            val open = Brush.horizontalGradient(0.35f to Light, 1f to Color.Transparent)
            Spacer(
                Modifier.weight(phase.ms?.toFloat() ?: 1f).fillMaxHeight(if (phase.work) 1f else 0.2f).clip(shape)
                    .then(if (phase.ms == null) Modifier.background(open) else Modifier.background(if (phase.work) Light else Color(0xFF7E8587))),
            )
        }
    }
}

/** A value with buttons for less and more, which repeat while held. */
@Composable
fun Stepper(
    name: String,
    value: String,
    less: (() -> Unit)?,
    more: (() -> Unit)?,
) = Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
    StepButton(Icons.Minus, "$name: less", less)
    Label(value, 20, Modifier.widthIn(min = 78.dp), FontWeight.Bold, align = TextAlign.Center)
    StepButton(Icons.Plus, "$name: more", more)
}

@Composable
private fun StepButton(icon: ImageVector, description: String, step: (() -> Unit)?) {
    val current by rememberUpdatedState(step)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(48.dp).alpha(if (step == null) 0.35f else 1f).clip(RoundedCornerShape(14.dp)).background(Raised)
            .semantics {
                role = Role.Button
                contentDescription = description
                if (step == null) disabled() else onClick { step(); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    val repeating = scope.launch {
                        delay(450)
                        while (true) {
                            current?.invoke()
                            delay(90)
                        }
                    }
                    val held = currentEvent.changes[0].uptimeMillis
                    val up = waitForUpOrCancellation()
                    repeating.cancel()
                    if (up != null && up.uptimeMillis - held < 450) current?.invoke()
                }
            },
        Alignment.Center,
    ) { Icon(icon, size = 20.dp) }
}

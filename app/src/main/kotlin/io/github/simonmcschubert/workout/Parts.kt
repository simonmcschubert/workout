package io.github.simonmcschubert.workout

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val Paper = Color(0xFFEEF2F1)
val Ink = Color(0xFF121A1C)
val Muted = Color(0xFF5A6568)
val Line = Color(0xFFCDD6D4)
val Slate = Color(0xFF36454A)

/** Zones 1 to 5. */
val ZoneColors = listOf(0xFFA9B7BC, 0xFF4FB4F2, 0xFF4CCB74, 0xFFFFAE2B, 0xFFFF6B57).map(::Color)

@Composable
fun Label(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Ink,
    align: TextAlign = TextAlign.Start,
    underline: Boolean = false,
) = BasicText(
    text, modifier,
    TextStyle(
        color = color, fontSize = size.sp, lineHeight = (size * 1.25).sp, fontWeight = weight, textAlign = align,
        fontFeatureSettings = "tnum", textDecoration = if (underline) TextDecoration.Underline else null,
    ),
)

/** The phone's own condensed font: the narrower the digits, the larger they can be. */
private val Digits: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

/** Height of a digit in relation to the font size. */
private const val DIGIT_HEIGHT = 0.711f

/**
 * A number whose digits are exactly [height] tall, or as tall as the width
 * allows. The size does not change while only the digits do.
 */
@Composable
fun Num(text: String, height: Dp, modifier: Modifier = Modifier, color: Color = Ink) {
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

/** A light screen: scrolling content above, the main action below. */
@Composable
fun Page(foot: @Composable ColumnScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Paper).safeDrawingPadding().imePadding()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp, 16.dp),
            content = content,
        )
        Column(Modifier.fillMaxWidth().padding(20.dp, 0.dp, 20.dp, 16.dp), content = foot)
    }
}

/** The title of a page that is not the start, with the way back. */
@Composable
fun Title(text: String, onBack: () -> Unit) {
    TextButton("Back", Modifier.padding(bottom = 4.dp), onClick = onBack)
    Label(text, 30, Modifier.padding(bottom = 16.dp), FontWeight.Bold)
}

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Ink)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 76.dp),
    Alignment.Center,
) { Label(text, 25, Modifier.padding(horizontal = 12.dp), FontWeight.Bold, Color.White, TextAlign.Center) }

@Composable
fun TextButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp),
    Alignment.CenterStart,
) { Label(text, 18, weight = FontWeight.SemiBold, underline = true) }

@Composable
fun SmallButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.clip(RoundedCornerShape(12.dp)).background(Ink)
        .clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp),
    Alignment.Center,
) { Label(text, 18, weight = FontWeight.SemiBold, color = Color.White, align = TextAlign.Center) }

@Composable
fun Card(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White).padding(18.dp, 14.dp),
    Arrangement.spacedBy(8.dp),
    content = content,
)

/** A value with buttons for less and more, which repeat while held. */
@Composable
fun Stepper(
    name: String,
    value: String,
    less: (() -> Unit)?,
    more: (() -> Unit)?,
    modifier: Modifier = Modifier,
    color: Color = Ink,
) = Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
    StepButton("−", "$name: less", less)
    Label(value, 23, Modifier.widthIn(min = 82.dp), FontWeight.Bold, color, TextAlign.Center)
    StepButton("+", "$name: more", more)
}

@Composable
private fun StepButton(sign: String, description: String, step: (() -> Unit)?) {
    val current by rememberUpdatedState(step)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(52.dp).alpha(if (step == null) 0.35f else 1f).clip(RoundedCornerShape(12.dp)).background(Slate)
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
    ) { Label(sign, 28, weight = FontWeight.Medium, color = Color.White) }
}

@Composable
fun Dot(filled: Boolean) = Spacer(
    Modifier.size(12.dp).drawBehind {
        if (filled) drawCircle(Ink) else drawCircle(Muted, size.minDimension / 2 - 1.25.dp.toPx(), style = Stroke(2.5.dp.toPx()))
    },
)

package io.github.simonmcschubert.workout

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons on a grid of 24, drawn once and tinted where they are used. */
object Icons {
    val Workouts = lines("M3 19V8M9 19v-5M15 19V8M21 19v-5")
    val History = lines("M4 12a8 8 0 1 0 2.6 -5.9M4 4v4h4M12 8v4.5l3 1.8")
    val Settings = lines("M4 7h9M17 7h3M4 17h3M11 17h9M13 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0M7 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0")
    val Back = lines("M20 12H5M11 6l-6 6l6 6")
    val Close = lines("M6 6l12 12M18 6L6 18")
    val More = lines("M12 5v0.01M12 12v0.01M12 19v0.01", width = 3.8f)
    val Play = lines("M8 5.5v13l10.5 -6.5z", fill = SolidColor(Color.Black))
    val Plus = lines("M12 5v14M5 12h14")
    val Minus = lines("M5 12h14")
    val Edit = lines("M5 19l1 -4L16.5 4.5l3 3L9 18z")
    val Copy = lines("M11 9h7a2 2 0 0 1 2 2v7a2 2 0 0 1 -2 2h-7a2 2 0 0 1 -2 -2v-7a2 2 0 0 1 2 -2zM5 15H4V4h11v1")
    val Check = lines("M5 12.5l4.5 4.5L19 7.5")
    val Delete = lines("M5 7h14M10 7V4h4v3M7 7l1 13h8l1 -13")
    val Save = lines("M12 4v11M7.5 11l4.5 4.5l4.5 -4.5M5 20h14")
    val Open = lines("M12 16V4.5M7.5 9L12 4.5L16.5 9M5 20h14")
    val Sync = lines("M4 12a8 8 0 0 1 13.7 -5.6L20 8.5M20 4v4.5h-4.5M20 12a8 8 0 0 1 -13.7 5.6L4 15.5M4 20v-4.5h4.5")
    val Next = lines("M9 5l7 7l-7 7")
    val Bluetooth = lines("M7 7.5l10 9L12 21V3l5 4.5l-10 9")
    val Monitor = lines("M6 4h12a2 2 0 0 1 2 2v9a2 2 0 0 1 -2 2h-12a2 2 0 0 1 -2 -2v-9a2 2 0 0 1 2 -2zM8 8.500h8M8 12.500h4M12 17v3M8 20h8")
    val Heart = lines("M12 20S4 15 4 9.300A4.300 4.300 0 0 1 12 7a4.300 4.300 0 0 1 8 2.300C20 15 12 20 12 20z")
    val Star = lines("M12 3.500l2.600 5.400l5.900 0.800l-4.300 4.100l1 5.900L12 16.900l-5.200 2.800l1 -5.900l-4.300 -4.100l5.900 -0.800z")
    val Power = lines("M13 3L5 14h6l-1 7l8 -11h-6z")
    val Sound = lines("M4 10v4h3l5 4V6L7 10zM16 9.500a4 4 0 0 1 0 5M18.500 7a8 8 0 0 1 0 10")
    val Info = lines("M3.500 12a8.500 8.500 0 1 0 17 0a8.500 8.500 0 1 0 -17 0M12 11v5M12 8v0.100")

    private fun lines(path: String, width: Float = 2f, fill: SolidColor? = null): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                addPathNodes(path), fill = fill, stroke = SolidColor(Color.Black), strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            ).build()
}

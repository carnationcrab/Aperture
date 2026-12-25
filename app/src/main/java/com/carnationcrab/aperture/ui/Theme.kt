package com.carnationcrab.aperture.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carnationcrab.aperture.R

/**
 * The colours of a camera body. One rule carries the whole viewfinder: a figure is white-grey while the camera
 * decides it and [Hand] once you have set it. [Record] is for film alone.
 */
object Body {
    val Black = Color(0xFF000000)
    val Panel = Color(0xFF141413)
    val Line = Color(0xFF2E2D2B)
    /** Marks; never words that matter. */
    val Dim = Color(0xFF6B6966)
    val Grey = Color(0xFFA5A29D)
    val White = Color(0xFFF1F0EC)
    val Hand = Color(0xFFFFB31A)
    val Record = Color(0xFFFF3B30)
}

/** The DIN-like figures engraved on lenses, narrow enough for five read-outs in a row. */
val Barlow = FontFamily(
    Font(R.font.barlow_semi_condensed_regular, FontWeight.Normal),
    Font(R.font.barlow_semi_condensed_medium, FontWeight.Medium),
    Font(R.font.barlow_semi_condensed_semibold, FontWeight.SemiBold),
)

object Type {
    private const val FIGURES = "tnum"
    val Count = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.SemiBold, fontSize = 112.sp, fontFeatureSettings = FIGURES)
    val Title = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.Medium, fontSize = 20.sp)
    val Figure = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.Medium, fontSize = 20.sp, fontFeatureSettings = FIGURES)
    val Small = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.Medium, fontSize = 15.sp, fontFeatureSettings = FIGURES)
    val Body = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp)
    val Label = TextStyle(fontFamily = Barlow, fontWeight = FontWeight.Medium, fontSize = 12.sp, fontFeatureSettings = FIGURES)
}

private val Colours = darkColorScheme(
    primary = Body.Hand, onPrimary = Body.Black, primaryContainer = Body.Line, onPrimaryContainer = Body.White,
    secondary = Body.White, onSecondary = Body.Black, secondaryContainer = Body.Line, onSecondaryContainer = Body.White,
    tertiary = Body.White, background = Body.Black, onBackground = Body.White, surface = Body.Black, onSurface = Body.White,
    surfaceVariant = Body.Panel, onSurfaceVariant = Body.Grey, surfaceContainerLowest = Body.Black, surfaceContainerLow = Body.Panel,
    surfaceContainer = Body.Panel, surfaceContainerHigh = Body.Panel, surfaceContainerHighest = Body.Line,
    outline = Body.Dim, outlineVariant = Body.Line, error = Body.Record, onError = Body.Black,
)

private val Words = Typography().let { t ->
    fun TextStyle.ours() = copy(fontFamily = Barlow)
    Typography(
        t.displayLarge.ours(), t.displayMedium.ours(), t.displaySmall.ours(), t.headlineLarge.ours(), t.headlineMedium.ours(), t.headlineSmall.ours(),
        t.titleLarge.ours(), t.titleMedium.ours(), t.titleSmall.ours(), Type.Body, t.bodyMedium.ours(), t.bodySmall.ours(), t.labelLarge.ours(), t.labelMedium.ours(), t.labelSmall.ours(),
    )
}

private val Corners = Shapes(RoundedCornerShape(3.dp), RoundedCornerShape(3.dp), RoundedCornerShape(4.dp), RoundedCornerShape(6.dp), RoundedCornerShape(6.dp))

@Composable
fun ApertureTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colours, typography = Words, shapes = Corners) {
        CompositionLocalProvider(LocalContentColor provides Body.White, content = content)
    }
}

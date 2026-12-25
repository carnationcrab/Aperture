package com.carnationcrab.aperture.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.unit.dp

/** Drawn for this app, all with one 1.5 line. */
object Icons {
    private fun line(name: String, path: PathBuilder.() -> Unit) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            PathBuilder().apply(path).nodes, PathFillType.NonZero, stroke = SolidColor(Color.White), strokeLineWidth = 1.5f,
            strokeLineCap = StrokeCap.Butt, strokeLineJoin = StrokeJoin.Miter,
        )
    }.build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
        arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
        close()
    }

    private fun PathBuilder.box(x: Float, y: Float, w: Float, h: Float) {
        moveTo(x, y); horizontalLineToRelative(w); verticalLineToRelative(h); horizontalLineToRelative(-w); close()
    }

    val Back = line("back") { moveTo(14.5f, 5f); lineTo(7.5f, 12f); lineTo(14.5f, 19f) }
    val Close = line("close") { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }
    val Settings = line("settings") {
        moveTo(4f, 8f); horizontalLineTo(13f); moveTo(18f, 8f); horizontalLineTo(20f); circle(15.5f, 8f, 2.4f)
        moveTo(4f, 16f); horizontalLineTo(6f); moveTo(11f, 16f); horizontalLineTo(20f); circle(8.5f, 16f, 2.4f)
    }
    val Tools = line("tools") { box(4f, 5f, 16f, 14f); moveTo(9.33f, 5f); verticalLineTo(19f); moveTo(14.66f, 5f); verticalLineTo(19f); moveTo(4f, 12f); horizontalLineTo(20f) }
    val Frames = line("frames") { box(4.5f, 4.5f, 6f, 6f); box(13.5f, 4.5f, 6f, 6f); box(4.5f, 13.5f, 6f, 6f); box(13.5f, 13.5f, 6f, 6f) }
    val Share = line("share") { moveTo(12f, 15f); verticalLineTo(4f); moveTo(8f, 8f); lineTo(12f, 4f); lineTo(16f, 8f); moveTo(6f, 11f); verticalLineTo(20f); horizontalLineTo(18f); verticalLineTo(11f) }
    val Delete = line("delete") { moveTo(4.5f, 7f); horizontalLineTo(19.5f); moveTo(9f, 7f); verticalLineTo(4.5f); horizontalLineTo(15f); verticalLineTo(7f); moveTo(6.5f, 7f); lineTo(7.5f, 20f); horizontalLineTo(16.5f); lineTo(17.5f, 7f) }
    val Info = line("info") { circle(12f, 12f, 8.5f); moveTo(12f, 11f); verticalLineTo(16.5f); moveTo(12f, 7.2f); verticalLineTo(8.8f) }
    val Open = line("open") { moveTo(13f, 5f); horizontalLineTo(19f); verticalLineTo(11f); moveTo(19f, 5f); lineTo(11f, 13f); moveTo(16f, 14f); verticalLineTo(19f); horizontalLineTo(5f); verticalLineTo(8f); horizontalLineTo(10f) }
    val Pause = line("pause") { moveTo(9f, 6f); verticalLineTo(18f); moveTo(15f, 6f); verticalLineTo(18f) }
    val Play = line("play") { moveTo(8f, 5.5f); lineTo(18.5f, 12f); lineTo(8f, 18.5f); close() }
    val Still = line("still") { moveTo(3.5f, 8f); horizontalLineTo(8f); lineTo(9.5f, 5.5f); horizontalLineTo(14.5f); lineTo(16f, 8f); horizontalLineTo(20.5f); verticalLineTo(18.5f); horizontalLineTo(3.5f); close(); circle(12f, 13f, 3.4f) }
    val Reset = line("reset") { moveTo(5f, 9f); curveTo(6.5f, 6.2f, 9f, 4.8f, 12f, 4.8f); curveTo(16f, 4.8f, 19.2f, 8f, 19.2f, 12f); curveTo(19.2f, 16f, 16f, 19.2f, 12f, 19.2f); curveTo(9f, 19.2f, 6.5f, 17.6f, 5.2f, 15f); moveTo(4.6f, 4.5f); verticalLineTo(9.4f); horizontalLineTo(9.5f) }
    val Flip = line("flip") {
        moveTo(4.5f, 10.5f); curveTo(5.5f, 7f, 8.5f, 5f, 12f, 5f); curveTo(15f, 5f, 17.5f, 6.5f, 19f, 9f); moveTo(19.5f, 4.5f); verticalLineTo(9.5f); horizontalLineTo(14.5f)
        moveTo(19.5f, 13.5f); curveTo(18.5f, 17f, 15.5f, 19f, 12f, 19f); curveTo(9f, 19f, 6.5f, 17.5f, 5f, 15f); moveTo(4.5f, 19.5f); verticalLineTo(14.5f); horizontalLineTo(9.5f)
    }
}

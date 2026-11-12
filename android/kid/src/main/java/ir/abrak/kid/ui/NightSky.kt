package ir.abrak.kid.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import ir.abrak.ui.Palette

/** Night sky from the mockup: crescent moon, stars, two sparkles and a hill. Kid look only. */
@Composable
fun NightSky() {
    Canvas(Modifier.fillMaxSize()) {
        // Mockup canvas is 390 x 844; place everything proportionally.
        val sx = size.width / 390f
        val sy = size.height / 844f
        fun p(x: Float, y: Float) = Offset(x * sx, y * sy)
        drawCircle(Palette.Moon, 34f * sx, p(300f, 96f))
        drawCircle(Palette.Sky, 30f * sx, p(316f, 86f))
        val stars = listOf(
            Triple(60f, 70f, 2f to 0.8f), Triple(120f, 140f, 1.5f to 0.6f), Triple(210f, 60f, 2.5f to 0.9f),
            Triple(350f, 190f, 1.5f to 0.6f), Triple(40f, 230f, 2f to 0.7f), Triple(250f, 170f, 1.5f to 0.5f),
            Triple(170f, 110f, 1.2f to 0.5f),
        )
        for ((x, y, ra) in stars) drawCircle(Color.White.copy(alpha = ra.second), ra.first * sx, p(x, y))
        fun sparkle(cx: Float, cy: Float, r: Float, alpha: Float) {
            val path = Path().apply {
                moveTo(cx * sx, (cy - r) * sy)
                lineTo((cx + r * 0.3f) * sx, (cy - r * 0.3f) * sy)
                lineTo((cx + r) * sx, cy * sy)
                lineTo((cx + r * 0.3f) * sx, (cy + r * 0.3f) * sy)
                lineTo(cx * sx, (cy + r) * sy)
                lineTo((cx - r * 0.3f) * sx, (cy + r * 0.3f) * sy)
                lineTo((cx - r) * sx, cy * sy)
                lineTo((cx - r * 0.3f) * sx, (cy - r * 0.3f) * sy)
                close()
            }
            drawPath(path, Palette.Moon.copy(alpha = alpha))
        }
        sparkle(90f, 47f, 7f, 1f)
        sparkle(330f, 275.5f, 5.5f, 0.8f)
        drawOval(Palette.SkyHill, topLeft = p(195f - 330f, 880f - 170f), size = Size(660f * sx, 340f * sy))
    }
}

package ir.abrak.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The "time ring" from the mockup: remaining share of today's minutes.
 * Turns orange under 25 %, grey when locked.
 */
@Composable
fun TimeRing(
    remainingMin: Int,
    limitMin: Int,
    modifier: Modifier = Modifier,
    size: Dp = 230.dp,
    stroke: Dp = 18.dp,
    locked: Boolean = false,
    dark: Boolean = false,
    /** Thin dotted inner circle from the teen home mockup. */
    dotted: Boolean = false,
    /** A child's own colours (parent app); null keeps the green/orange states. */
    ringColor: Color? = null,
    trackColor: Color? = null,
    /** Fill inside the ring, e.g. white on a tinted card. */
    innerColor: Color? = null,
    center: @Composable () -> Unit = {},
) {
    val ratio = if (limitMin <= 0) 0f else (remainingMin.toFloat() / limitMin).coerceIn(0f, 1f)
    val anim by animateFloatAsState(ratio, tween(500), label = "ring")
    val low = ratio < 0.25f
    val color by animateColorAsState(
        when {
            locked -> Color(0xFF9AA3B5)
            ringColor != null -> ringColor
            low -> if (dark) Palette.Peach else Palette.Orange
            else -> if (dark) Palette.Mint else Palette.Green
        },
        tween(500), label = "ringColor",
    )
    val track = when {
        dark -> Palette.NightTrack
        locked -> Color(0xFFEEF0F4)
        trackColor != null -> trackColor
        low -> Palette.OrangeSoft
        else -> Palette.GreenSoft
    }
    Box(
        modifier.size(size).semantics { contentDescription = "${(ratio * 100).toInt()} درصد وقت امروز مانده" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size)) {
            val sw = stroke.toPx()
            val inset = sw / 2
            val arcSize = Size(this.size.width - sw, this.size.height - sw)
            if (innerColor != null) drawCircle(innerColor, this.size.minDimension / 2 - sw / 2)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(sw))
            if (dotted) {
                val r = this.size.minDimension / 2 - sw - 12.dp.toPx()
                drawCircle(
                    track, r, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 8.dp.toPx()))),
                )
            }
            if (anim > 0f) {
                // RTL-friendly: the ring empties counter-clockwise from the top.
                drawArc(color, -90f, -360f * anim, false, Offset(inset, inset), arcSize, style = Stroke(sw, cap = StrokeCap.Round))
            }
        }
        center()
    }
}

/** Small labelled progress bar used for per-app usage. */
@Composable
fun UsageBar(label: String, value: String, fraction: Float, color: Color, track: Color, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(99.dp)).background(track)) {
            Box(
                Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(10.dp)
                    .clip(RoundedCornerShape(99.dp)).background(color),
            )
        }
    }
}

@Composable
fun Chip(text: String, fg: Color, bg: Color) {
    Text(
        text, color = fg, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
        textAlign = TextAlign.Center,
    )
}

/** ابرک, the sleepy cloud (original drawing from the mockup). */
@Composable
fun Mascot(modifier: Modifier = Modifier, sleeping: Boolean = true) {
    val zColor = Palette.Moon
    val measurer = rememberTextMeasurer()
    val zStyle = MaterialTheme.typography.titleLarge
    Canvas(modifier.size(220.dp, 160.dp)) {
        val sx = size.width / 220f
        val sy = size.height / 160f
        fun p(x: Float, y: Float) = Offset(x * sx, y * sy)
        drawOval(Color(0xFF141C47), topLeft = p(40f, 140f), size = Size(140f * sx, 16f * sy))
        val body = Path().apply {
            moveTo(48f * sx, 128f * sy)
            cubicTo(24f * sx, 128f * sy, 10f * sx, 112f * sy, 10f * sx, 94f * sy)
            cubicTo(10f * sx, 75f * sy, 25f * sx, 61f * sy, 44f * sx, 61f * sy)
            cubicTo(48f * sx, 35f * sy, 70f * sx, 17f * sy, 96f * sx, 17f * sy)
            cubicTo(117f * sx, 17f * sy, 135f * sx, 29f * sy, 143f * sx, 47f * sy)
            cubicTo(147f * sx, 46f * sy, 150f * sx, 46f * sy, 154f * sx, 46f * sy)
            cubicTo(179f * sx, 46f * sy, 200f * sx, 66f * sy, 200f * sx, 90f * sy)
            cubicTo(200f * sx, 112f * sy, 183f * sx, 128f * sy, 160f * sx, 128f * sy)
            close()
        }
        drawPath(body, Palette.Cloud)
        val eye = Stroke(4f * sx, cap = StrokeCap.Round)
        if (sleeping) {
            drawArc(Palette.Sky, 0f, 180f, false, p(58f, 86f), Size(16f * sx, 12f * sy), style = eye)
            drawArc(Palette.Sky, 0f, 180f, false, p(118f, 86f), Size(16f * sx, 12f * sy), style = eye)
        } else {
            drawCircle(Palette.Sky, 5f * sx, p(66f, 92f))
            drawCircle(Palette.Sky, 5f * sx, p(126f, 92f))
        }
        drawOval(Palette.Blush, topLeft = p(45f, 101f), size = Size(18f * sx, 10f * sy))
        drawOval(Palette.Blush, topLeft = p(131f, 101f), size = Size(18f * sx, 10f * sy))
        drawArc(Palette.Sky, 0f, 180f, false, p(90f, 103f), Size(12f * sx, 9f * sy), style = Stroke(3.5f * sx, cap = StrokeCap.Round))
        if (sleeping) {
            drawText(measurer, "z", p(172f, 18f), zStyle.copy(color = zColor, fontSize = (18f * sx / density).sp, fontWeight = FontWeight.ExtraBold))
            drawText(measurer, "z", p(190f, 4f), zStyle.copy(color = zColor.copy(alpha = 0.7f), fontSize = (13f * sx / density).sp, fontWeight = FontWeight.ExtraBold))
        }
    }
}

/** Rounded card surface used across both apps. */
@Composable
fun CardBox(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surface, radius: Dp = 26.dp, content: @Composable () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(radius)).background(color).padding(18.dp)) { content() }
}

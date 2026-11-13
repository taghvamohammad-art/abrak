package ir.abrak.kid.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.abrak.core.AppMode
import ir.abrak.core.Fa
import ir.abrak.kid.KidState
import ir.abrak.kid.R
import ir.abrak.kid.enforce.Decision
import ir.abrak.ui.Mascot
import ir.abrak.ui.Palette
import kotlin.math.cos
import kotlin.math.sin

/**
 * The kid's daytime home: a candy-coloured sky with a smiling sun and
 * drifting clouds, a rainbow time ring, one colour per app, and big friendly
 * buttons. Bedtime and locks keep the calm night look.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SunnyHome(
    state: KidState,
    d: Decision?,
    status: String?,
    unread: Int,
    onParentMode: () -> Unit,
    onChat: () -> Unit,
    onAskTime: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 16.dp)) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // Long press: parent mode (PIN).
                Column(Modifier.weight(1f).combinedClickable(onClick = {}, onLongClick = onParentMode)) {
                    Text("سلام ${state.policy?.childName.orEmpty()}!", style = MaterialTheme.typography.bodyLarge, color = Palette.Navy)
                    Text("امروزت این‌شکلیه", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 25.sp), color = Palette.Navy)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.clip(RoundedCornerShape(99.dp)).background(Color.White.copy(alpha = 0.75f)).padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(if (state.online) Palette.Aqua else Palette.NavySub))
                        Text(if (state.online) "وصلی به بابا و مامان" else "اینترنت نیست", style = MaterialTheme.typography.labelSmall, color = Palette.Navy)
                    }
                }
                Bobbing { Mascot(Modifier.size(112.dp, 82.dp), sleeping = false) }
            }

            if (d != null) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RainbowRing(d.remainingMin, d.limitMin, locked = d.lockReason != null)
                    if (status != null) {
                        Text(
                            status, style = MaterialTheme.typography.labelLarge, color = Palette.Navy, textAlign = TextAlign.Center,
                            modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(Color.White.copy(alpha = 0.8f))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                CandyApps(state, d)
            }
        }

        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().height(52.dp).shadow(4.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
                    .background(Color.White).clickable(onClick = onChat),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                Icon(painterResource(R.drawable.ic_chat), null, Modifier.size(22.dp), tint = Palette.Grape)
                Text("پیام به بابا و مامان", style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), color = Palette.Navy)
                if (unread > 0) {
                    Text(
                        Fa.num(unread), color = Color.White, style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.clip(CircleShape).background(Palette.Candy).padding(horizontal = 8.dp, vertical = 1.dp),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().height(60.dp).shadow(8.dp, RoundedCornerShape(22.dp), spotColor = Palette.Honey)
                    .clip(RoundedCornerShape(22.dp)).background(Brush.horizontalGradient(listOf(Color(0xFFFFD866), Palette.Lemon)))
                    .clickable(onClick = onAskTime),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            ) {
                Icon(painterResource(R.drawable.ic_timer), null, Modifier.size(24.dp), tint = Palette.Navy)
                Text("وقت بیشتر می‌خوام", color = Palette.Navy, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.ExtraBold))
            }
            Text(
                "درخواستت برای بابا و مامان فرستاده می‌شه", style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                color = Palette.Navy.copy(alpha = 0.7f), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Daytime sky behind the kid's screens: gradient, smiling sun, drifting clouds, sparkles. */
@Composable
fun SunnySky(content: @Composable BoxScope.() -> Unit) {
    val t = rememberInfiniteTransition(label = "sky")
    val drift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(40_000, easing = LinearEasing)), label = "drift")
    val spin by t.animateFloat(0f, 360f, infiniteRepeatable(tween(60_000, easing = LinearEasing)), label = "spin")
    val twinkle by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(1_600), RepeatMode.Reverse), label = "twinkle")
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Palette.SunnyTop, Palette.SunnyMid, Palette.SunnyBottom)))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            // Sun with slowly turning rays (canvas x runs left to right).
            val sun = Offset(w * 0.12f, h * 0.30f)
            val r = 26.dp.toPx()
            rotate(spin, sun) {
                for (i in 0 until 10) {
                    val a = Math.toRadians(i * 36.0)
                    val from = Offset(sun.x + cos(a).toFloat() * r * 1.35f, sun.y + sin(a).toFloat() * r * 1.35f)
                    val to = Offset(sun.x + cos(a).toFloat() * r * 1.75f, sun.y + sin(a).toFloat() * r * 1.75f)
                    drawLine(Palette.Lemon, from, to, 4.dp.toPx(), StrokeCap.Round)
                }
            }
            drawCircle(Palette.Lemon, r, sun)
            drawCircle(Color.White.copy(alpha = 0.35f), r * 0.55f, Offset(sun.x - r * 0.3f, sun.y - r * 0.3f))

            fun cloud(cx: Float, cy: Float, s: Float, alpha: Float) {
                val c = Color.White.copy(alpha = alpha)
                drawCircle(c, 22f * s, Offset(cx, cy))
                drawCircle(c, 30f * s, Offset(cx + 30f * s, cy - 12f * s))
                drawCircle(c, 20f * s, Offset(cx + 62f * s, cy + 2f * s))
                drawRoundRect(c, Offset(cx - 4f * s, cy), Size(70f * s, 22f * s), androidx.compose.ui.geometry.CornerRadius(11f * s))
            }
            val k = density
            val span = w + 200f * k
            cloud((drift * span) % span - 100f * k, h * 0.06f, k * 0.9f, 0.55f)
            cloud(((drift + 0.55f) * span) % span - 100f * k, h * 0.44f, k * 0.7f, 0.35f)
            cloud(((drift * 0.6f + 0.25f) * span) % span - 100f * k, h * 0.72f, k * 0.8f, 0.4f)

            fun sparkle(x: Float, y: Float, s: Float, a: Float) {
                val p = Path().apply {
                    moveTo(x, y - s); lineTo(x + s * 0.28f, y - s * 0.28f); lineTo(x + s, y); lineTo(x + s * 0.28f, y + s * 0.28f)
                    lineTo(x, y + s); lineTo(x - s * 0.28f, y + s * 0.28f); lineTo(x - s, y); lineTo(x - s * 0.28f, y - s * 0.28f); close()
                }
                drawPath(p, Color.White.copy(alpha = a))
            }
            sparkle(w * 0.86f, h * 0.36f, 7.dp.toPx(), twinkle)
            sparkle(w * 0.08f, h * 0.58f, 5.dp.toPx(), 1.35f - twinkle)
            sparkle(w * 0.92f, h * 0.62f, 4.dp.toPx(), twinkle * 0.8f)
        }
        content()
    }
}

/** Gentle up-and-down float for the mascot. */
@Composable
private fun Bobbing(content: @Composable () -> Unit) {
    val t = rememberInfiniteTransition(label = "bob")
    val y by t.animateFloat(-4f, 4f, infiniteRepeatable(tween(1_800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "y")
    Box(Modifier.offset(y = y.dp)) { content() }
}

/** Time left as a rainbow ring on a white disc; warm colours when little is left. */
@Composable
private fun RainbowRing(remainingMin: Int, limitMin: Int, locked: Boolean) {
    val target = if (limitMin <= 0) 0f else (remainingMin.toFloat() / limitMin).coerceIn(0f, 1f)
    val ratio by animateFloatAsState(target, tween(800), label = "ratio")
    val low = limitMin > 0 && remainingMin * 4 < limitMin
    val colors = when {
        locked -> listOf(Color(0xFFB8BCD6), Color(0xFF9AA0C4), Color(0xFFB8BCD6))
        low -> listOf(Palette.Candy, Palette.Honey, Palette.Lemon, Palette.Candy)
        else -> listOf(Palette.Aqua, Palette.Ocean, Palette.Grape, Palette.Candy, Palette.Lemon, Palette.Aqua)
    }
    Box(Modifier.size(250.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 20.dp.toPx()
            val inset = stroke / 2 + 6.dp.toPx()
            val arc = Size(size.width - inset * 2, size.height - inset * 2)
            drawCircle(Color.White.copy(alpha = 0.92f), size.minDimension / 2)
            drawArc(Palette.GrapeSoft, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
            if (ratio > 0f) {
                rotate(-90f) {
                    drawArc(
                        Brush.sweepGradient(colors), 0f, 360f * ratio, false, Offset(inset, inset), arc,
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
                // A little knob at the end of the arc.
                val a = Math.toRadians(-90.0 + 360.0 * ratio)
                val rr = arc.width / 2
                val c = Offset(center.x + cos(a).toFloat() * rr, center.y + sin(a).toFloat() * rr)
                drawCircle(Color.White, stroke * 0.42f, c)
                drawCircle(colors.last(), stroke * 0.24f, c)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(Fa.clock(remainingMin), color = Palette.Navy, style = MaterialTheme.typography.displayLarge.copy(fontSize = 54.sp, lineHeight = 60.sp))
            Text(
                if (locked) "فعلاً استراحت" else "ساعت مونده",
                color = Palette.NavySub, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
            )
        }
    }
}

/** "اپ‌هات": each app in its own candy colour; always-allowed ones say "آزاد". */
@Composable
private fun CandyApps(state: KidState, d: Decision) {
    val rules = state.policy?.rules?.apps.orEmpty()
    val installed = state.appLabels.keys
    val cards = (rules.filter { it.mode == AppMode.LIMIT && it.pkg in installed } +
        rules.filter { it.mode == AppMode.ALWAYS && it.pkg in installed }).take(6)
    if (cards.isEmpty()) return
    val sets = listOf(
        Palette.CandySoft to Palette.Candy, Palette.HoneySoft to Palette.Honey, Palette.GrapeSoft to Palette.Grape,
        Palette.OceanSoft to Palette.Ocean,
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("اپ‌هات", style = MaterialTheme.typography.titleMedium, color = Palette.Navy)
        for (row in cards.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (r in row) {
                    val i = cards.indexOf(r)
                    val always = r.mode == AppMode.ALWAYS
                    val (bg, accent) = if (always) Palette.AquaSoft to Palette.Aqua else sets[i % sets.size]
                    val left = d.perAppRemaining[r.pkg] ?: r.limitMin
                    val name = state.appLabels[r.pkg] ?: r.label.ifBlank { r.pkg }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(bg).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(34.dp).clip(RoundedCornerShape(12.dp)).background(accent), contentAlignment = Alignment.Center) {
                                Text(name.trim().take(1), color = Color.White, style = MaterialTheme.typography.titleMedium)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.labelLarge, color = Palette.Navy, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (always) "آزاد" else "${Fa.num(left)} دقیقه",
                                    style = MaterialTheme.typography.labelMedium, color = accent,
                                )
                            }
                        }
                        val f = if (always) 1f else if (r.limitMin > 0) left / r.limitMin.toFloat() else 0f
                        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(99.dp)).background(Color.White)) {
                            Box(Modifier.fillMaxWidth(f.coerceIn(0f, 1f)).height(8.dp).clip(RoundedCornerShape(99.dp)).background(accent))
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

package ir.abrak.kid.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.abrak.core.Fa
import ir.abrak.kid.KidApp
import ir.abrak.kid.KidState
import ir.abrak.kid.R
import ir.abrak.kid.enforce.LockReason
import ir.abrak.ui.AbrakLook
import ir.abrak.ui.AbrakTheme
import ir.abrak.ui.Mascot
import ir.abrak.ui.Palette
import kotlinx.coroutines.delay
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/*
 * ابرک on a TV: big type for the sofa, a calm "cinema at dusk" look, and
 * everything reachable with the remote's arrows and OK button. Whatever has
 * focus grows a little and glows, so it's clear where OK will land.
 */

private val TvText = Color(0xFFF7F5FF)
private val TvSub = Color(0xFFC9C3F2)
private val Glass = Color.White.copy(alpha = 0.08f)
private val GlassLine = Color.White.copy(alpha = 0.14f)

private val TvTitle = TextStyle(fontSize = 44.sp, lineHeight = 60.sp, fontWeight = FontWeight.ExtraBold, color = TvText)
private val TvBody = TextStyle(fontSize = 20.sp, lineHeight = 34.sp, color = TvSub)

/** Dusk sky with slow coloured lights; [night] is the deep-blue bedtime sky with a moon. */
@Composable
fun TvBackdrop(night: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val t = rememberInfiniteTransition(label = "tvsky")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(22_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "a")
    val b by t.animateFloat(0f, 1f, infiniteRepeatable(tween(29_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b")
    val twinkle by t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(2_400), RepeatMode.Reverse), label = "tw")
    val colors = if (night) listOf(Color(0xFF060A22), Color(0xFF101848), Color(0xFF1C2466))
    else listOf(Color(0xFF0B0E2E), Color(0xFF22135A), Color(0xFF55196C))
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(colors))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            fun glow(c: Color, alpha: Float, x: Float, y: Float, r: Float) =
                drawCircle(Brush.radialGradient(listOf(c.copy(alpha = alpha), Color.Transparent), Offset(x, y), r), r, Offset(x, y))
            if (night) {
                glow(Color(0xFF6C7BFF), 0.22f, w * (0.2f + 0.1f * a), h * 0.3f, w * 0.45f)
                // Moon with a soft halo, top corner.
                val m = Offset(w * 0.84f, h * 0.2f)
                glow(Palette.Moon, 0.25f, m.x, m.y, h * 0.22f)
                drawCircle(Palette.Moon, h * 0.075f, m)
                drawCircle(colors[0], h * 0.07f, Offset(m.x - h * 0.035f, m.y - h * 0.02f))
            } else {
                glow(Palette.NeonCyan, 0.22f, w * (0.1f + 0.25f * a), h * 0.15f, w * 0.42f)
                glow(Palette.NeonPink, 0.24f, w * (0.92f - 0.25f * b), h * 0.62f, w * 0.48f)
                glow(Palette.NeonOrange, 0.16f, w * (0.35f + 0.3f * b), h * (1.02f - 0.06f * a), w * 0.4f)
            }
            val stars = listOf(
                0.06f to 0.1f, 0.18f to 0.32f, 0.3f to 0.07f, 0.47f to 0.16f, 0.62f to 0.06f,
                0.71f to 0.34f, 0.93f to 0.44f, 0.04f to 0.62f, 0.55f to 0.42f, 0.38f to 0.78f,
            )
            stars.forEachIndexed { i, (x, y) ->
                val alpha = if (i % 2 == 0) twinkle else 1.25f - twinkle
                drawCircle(Color.White.copy(alpha = (alpha * if (night) 1f else 0.7f).coerceIn(0.15f, 1f)), (1.2f + (i % 3) * 0.7f).dp.toPx(), Offset(w * x, h * y))
            }
            // Darker floor so text near the bottom stays readable.
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f)), startY = h * 0.6f, endY = h))
        }
        content()
    }
}

/**
 * A remote-friendly button. Focus: grows 6%, bright edge and a coloured glow.
 * [primary] is the warm pink-orange call to action; otherwise glass.
 */
@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    icon: Int? = null,
    focusRequester: FocusRequester? = null,
) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, tween(160), label = "scale")
    val shape = RoundedCornerShape(22.dp)
    val bg = when {
        primary -> Brush.horizontalGradient(listOf(Palette.NeonPink, Palette.NeonOrange))
        focused -> Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.18f)))
        else -> Brush.horizontalGradient(listOf(Glass, Glass))
    }
    Row(
        modifier
            // Scale without an offscreen layer and no elevation shadow: on some TV
            // GPUs those left part of the label as a dark box («حالت ▮▮▮»).
            .scale(scale)
            .clip(shape)
            .background(bg)
            .border(if (focused) 3.dp else 1.dp, if (focused) Color.White else GlassLine, shape)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(interactionSource = src, indication = null, onClick = onClick)
            .padding(horizontal = 30.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(24.dp), tint = Color.White)
        Text(text, style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White), maxLines = 1, softWrap = false)
    }
}

/** Gives the first button focus when a page opens, so OK works straight away. */
@Composable
private fun rememberFirstFocus(key: Any? = Unit): FocusRequester {
    val fr = remember { FocusRequester() }
    LaunchedEffect(key) {
        delay(120)
        runCatching { fr.requestFocus() }
    }
    return fr
}

/** Big glass ring: neon arc for the time left today. */
@Composable
private fun TvRing(remainingMin: Int, limitMin: Int, locked: Boolean, modifier: Modifier = Modifier) {
    val frac = if (limitMin <= 0) 0f else (remainingMin.toFloat() / limitMin).coerceIn(0f, 1f)
    val shown by animateFloatAsState(frac, tween(900), label = "ring")
    val low = !locked && limitMin > 0 && remainingMin * 5 < limitMin
    val arc = when {
        locked -> listOf(Color(0xFF8A86B8), Color(0xFFB9B6DA), Color(0xFF8A86B8))
        low -> listOf(Palette.NeonPink, Palette.NeonOrange, Palette.NeonPink)
        else -> listOf(Palette.NeonCyan, Palette.NeonViolet, Palette.NeonPink, Palette.NeonOrange, Palette.NeonCyan)
    }
    Box(modifier.size(340.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 26.dp.toPx()
            val r = size.minDimension / 2
            val inset = stroke / 2 + 6.dp.toPx()
            val box = Size(size.width - inset * 2, size.height - inset * 2)
            // Glow behind the disc.
            drawCircle(Brush.radialGradient(listOf(arc[1].copy(alpha = 0.28f), Color.Transparent), center, r * 1.15f), r * 1.15f)
            drawCircle(Color.White.copy(alpha = 0.07f), r - 2.dp.toPx())
            drawArc(Color.White.copy(alpha = 0.10f), 0f, 360f, false, Offset(inset, inset), box, style = Stroke(stroke))
            if (shown > 0f) {
                rotate(-90f) {
                    drawArc(
                        Brush.sweepGradient(arc, center), 0f, 360f * shown, false, Offset(inset, inset), box,
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
                // Bright knob at the end of the arc.
                val ang = Math.toRadians((360.0 * shown) - 90.0)
                val rr = box.width / 2
                val knob = Offset(center.x + (rr * cos(ang)).toFloat(), center.y + (rr * sin(ang)).toFloat())
                drawCircle(Color.White, stroke * 0.36f, knob)
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (locked) "قفل" else Fa.clock(remainingMin),
                style = TextStyle(fontSize = if (locked) 54.sp else 70.sp, fontWeight = FontWeight.ExtraBold, color = TvText),
            )
            Text(
                if (limitMin > 0) "مانده از ${Fa.duration(limitMin)}" else "امروز وقتی تعریف نشده",
                style = TextStyle(fontSize = 18.sp, color = TvSub),
            )
        }
    }
}

/** Clock in the corner, updated every 20 seconds. */
@Composable
private fun TvClock() {
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = LocalTime.now()
            delay(20_000)
        }
    }
    Text(
        Fa.digits("%d:%02d".format(now.hour, now.minute)),
        style = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = TvText),
    )
}

@Composable
private fun Pill(text: String, dot: Color) {
    Row(
        Modifier.clip(RoundedCornerShape(99.dp)).background(Glass).border(1.dp, GlassLine, RoundedCornerShape(99.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        Text(text, style = TextStyle(fontSize = 16.sp, color = TvText))
    }
}

/**
 * TV home: time left today, what was watched, and two buttons (ask for
 * more time / parent mode). There is no chat on a TV.
 */
@Composable
fun TvHome(state: KidState, status: String?, onAskTime: () -> Unit, onParent: () -> Unit, onShad: () -> Unit, onApps: (() -> Unit)? = null) {
    val d = state.decision
    val reason = d?.lockReason
    val first = rememberFirstFocus()
    Row(
        Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Pill(
                    if (state.online) "وصل به بابا و مامان" else "اینترنت نیست",
                    if (state.online) Palette.NeonLime else Palette.NeonOrange,
                )
                Spacer(Modifier.weight(1f))
                TvClock()
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(state.policy?.childName?.ifBlank { null } ?: "تلویزیون", style = TextStyle(fontSize = 22.sp, color = TvSub))
                Text("امروزِ تلویزیون", style = TvTitle)
                status?.let { Text(it, style = TvBody, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            TopApps(state)
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                if (reason == null || reason == LockReason.TIME_UP) {
                    TvButton("وقت بیشتر می‌خوام", onAskTime, primary = true, icon = R.drawable.ic_timer, focusRequester = first)
                    TvButton("حالت والدین", onParent)
                } else {
                    TvButton("حالت والدین", onParent, focusRequester = first)
                }
            }
        }
        Spacer(Modifier.width(56.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.dp)) {
            TvRing(d?.remainingMin ?: 0, d?.limitMin ?: 0, locked = reason != null && reason != LockReason.TIME_UP)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvButton("شاد", onShad)
                // Phone apps the TV's own home screen doesn't list.
                if (onApps != null) TvButton("برنامه‌های موبایلی", onApps)
            }
        }
    }
}

/** Up to four apps used most today, as slim glowing bars. */
@Composable
private fun TopApps(state: KidState) {
    val top = state.todayApps.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(4)
    if (top.isEmpty()) {
        Text("امروز هنوز چیزی دیده نشده.", style = TextStyle(fontSize = 18.sp, color = TvSub))
        return
    }
    val max = top.first().value.toFloat()
    val colors = listOf(Palette.NeonCyan, Palette.NeonPink, Palette.NeonOrange, Palette.NeonViolet)
    Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        top.forEachIndexed { i, (pkg, mins) ->
            val name = state.appLabels[pkg] ?: pkg.substringAfterLast('.')
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(name, style = TextStyle(fontSize = 17.sp, color = TvText), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(150.dp))
                Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(99.dp)).background(Color.White.copy(alpha = 0.10f))) {
                    Box(
                        Modifier.fillMaxWidth(min(1f, mins / max).coerceAtLeast(0.04f)).fillMaxHeight()
                            .clip(RoundedCornerShape(99.dp)).background(colors[i % colors.size]),
                    )
                }
                Text(Fa.duration(mins), style = TextStyle(fontSize = 16.sp, color = TvSub), modifier = Modifier.width(96.dp), textAlign = TextAlign.End)
            }
        }
    }
}

/**
 * Whole-screen lock on the TV: time up, the parent's lock, bedtime, or a
 * blocked app. Asking for time stays possible unless the parents already said
 * no today ([RequestTimeDialog] handles that) or it's the parent's own lock.
 */
@Composable
fun TvLock(reason: LockReason?, state: KidState, onAskTime: () -> Unit, onParent: () -> Unit, onFixAccess: () -> Unit = {}) {
    val night = reason == LockReason.SLEEP
    val name = state.policy?.childName?.ifBlank { null } ?: "تلویزیون"
    val end = state.decision?.scheduleEnd?.takeIf { it.length == 5 }?.let { e ->
        val h = e.substring(0, 2).toIntOrNull()
        val m = e.substring(3, 5)
        if (h == null) null else "ساعت ${Fa.num(h)}" + if (m == "00") "" else ":${Fa.digits(m)}"
    }
    // Locked only because ابرک can't count (usage access was turned off).
    val noAccess = state.paired && !state.usageAccess && reason == LockReason.TIME_UP
    val (title, body) = if (noAccess) {
        "ابرک باید دوباره روشن بشه" to "دسترسی «استفاده از برنامه‌ها» برای ابرک خاموش شده و ابرک نمی‌تونه زمان رو حساب کنه. دکمه‌ی زیر رو بزن و ابرک رو روشن کن تا تلویزیون باز بشه."
    } else when (reason) {
        LockReason.SLEEP -> "وقت خوابه!" to "تلویزیون هم رفت بخوابه. ${end?.let { "فردا $it" } ?: "فردا صبح"} دوباره روشن می‌شه. شب بخیر!"
        LockReason.TIME_UP -> "وقت تلویزیون تموم شد" to "سهم امروزِ $name تموم شد. فردا دوباره کلی وقت هست! اگه چیز مهمی مونده، از بابا و مامان وقت بخواه."
        LockReason.LOCKED, LockReason.FULL -> "تلویزیون فعلاً قفله" to "بابا یا مامان تلویزیون رو موقتاً قفل کرده‌اند."
        LockReason.SCHEDULE -> "الان وقت استراحته" to "این ساعت‌ها تلویزیون استراحت می‌کنه${end?.let { " تا $it" } ?: ""}."
        null -> "این برنامه الان باز نمی‌شه" to "این برنامه روی $name محدود شده. اگه لازمش داری، وقت بخواه."
    }
    val canAsk = !noAccess && (reason == LockReason.TIME_UP || reason == LockReason.SCHEDULE || reason == null)
    val first = rememberFirstFocus(reason)
    TvBackdrop(night) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 80.dp, vertical = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text(title, style = TvTitle.copy(fontSize = 52.sp, lineHeight = 70.sp))
                Text(body, style = TvBody.copy(fontSize = 22.sp, lineHeight = 38.sp), modifier = Modifier.widthIn(max = 620.dp))
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    if (noAccess) {
                        TvButton("روشن کردن دسترسی", onFixAccess, primary = true, focusRequester = first)
                        TvButton("حالت والدین", onParent)
                    } else if (canAsk) {
                        TvButton("از بابا و مامان وقت بخواه", onAskTime, primary = true, icon = R.drawable.ic_timer, focusRequester = first)
                        TvButton("حالت والدین", onParent)
                    } else {
                        TvButton("حالت والدین", onParent, focusRequester = first)
                    }
                }
            }
            Spacer(Modifier.width(48.dp))
            Box(Modifier.size(320.dp), contentAlignment = Alignment.Center) {
                val bob = rememberInfiniteTransition(label = "bob")
                val y by bob.animateFloat(-8f, 8f, infiniteRepeatable(tween(2_600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "y")
                Mascot(Modifier.size(260.dp, 190.dp).graphicsLayer { translationY = y }, sleeping = night || reason == LockReason.TIME_UP)
            }
        }
    }
}

/** The lock page with its dialogs, for LockActivity and KioskActivity on a TV. */
@Composable
fun TvLockPage(app: KidApp, reason: LockReason?, state: KidState) {
    var ask by remember { mutableStateOf(false) }
    var parent by remember { mutableStateOf(false) }
    AbrakTheme(AbrakLook.AURORA) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        TvLock(
            reason, state, onAskTime = { ask = true }, onParent = { parent = true },
            onFixAccess = { runCatching { ctx.startActivity(app.tracker.settingsIntent()) } },
        )
        if (ask) RequestTimeDialog { ask = false }
        TvParentFlow(app, parent) { parent = false }
    }
}

/** Setup, permissions and the parent's PIN keep their phone pages, centred on the TV. */
@Composable
fun TvCentered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(max = 720.dp).fillMaxHeight().padding(vertical = 24.dp)) { content() }
    }
}

/** Opens the PIN, then the parent-mode dialog; shared by the TV home and lock pages. */
@Composable
fun TvParentFlow(app: KidApp, open: Boolean, onClose: () -> Unit) {
    var unlocked by remember(open) { mutableStateOf(false) }
    if (!open) return
    if (!unlocked) PinDialog(onDismiss = onClose) { ok -> if (ok) unlocked = true }
    else ParentModeDialog(app) { onClose() }
}

package ir.abrak.parent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.ChildDetail
import ir.abrak.core.ChildSummary
import ir.abrak.core.Fa
import ir.abrak.core.TimeRequest
import ir.abrak.parent.Format
import ir.abrak.parent.ParentApp
import ir.abrak.parent.ParentState
import ir.abrak.parent.R
import ir.abrak.ui.CardBox
import ir.abrak.ui.Chip
import ir.abrak.ui.Mascot
import ir.abrak.ui.Palette
import ir.abrak.ui.TimeRing
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.LocalTime

@Composable
fun HomeScreen(app: ParentApp, state: ParentState, go: (Screen) -> Unit) {
    val actions = rememberActions()
    val details by app.details.collectAsStateWithLifecycle()
    var addChild by remember { mutableStateOf(false) }
    val o = state.overview

    // Rules and app names live in the per-child detail; fetch what the dashboard is missing.
    val ids = o?.children?.map { it.id }.orEmpty()
    LaunchedEffect(ids) {
        for (id in ids) {
            if (app.details.value.containsKey(id)) continue
            try {
                app.loadChild(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                break
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Fa.dateTitle(LocalDate.now()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(Format.greeting(LocalTime.now().hour), style = MaterialTheme.typography.headlineMedium)
                }
                SquareButton(R.drawable.ic_bell, "هشدارها", { go(Screen.Alerts) }, dot = (o?.unackedAlerts ?: 0) > 0)
            }
        }

        if (state.offline) item {
            Banner("به سرور وصل نیستیم؛ اطلاعات ممکنه قدیمی باشه.", Palette.OrangeSoft, Palette.OrangeText, "تلاش دوباره") {
                actions.run { app.refresh() }
            }
        }
        if (state.update != null) item {
            Banner("نسخه‌ی ${Fa.digits(state.update.versionName)} کودک‌بان آماده است.", Palette.VioletSoft, Palette.Violet, "به‌روزرسانی") { go(Screen.Settings) }
        }

        if (o == null) {
            if (!state.offline) item { Loading() }
            return@LazyColumn
        }

        val names = o.children.associate { it.id to it.name }
        items(o.pendingRequests, key = { "r" + it.id }) { q ->
            RequestCard(
                q, names[q.childId] ?: "فرزند", actions.busy,
                onApprove = { m -> actions.run("${Fa.duration(m)} به وقت امروز اضافه شد") { app.call { it.approve(q.id, m) }; app.refresh() } },
                onDeny = { actions.run("درخواست رد شد") { app.call { it.deny(q.id) }; app.refresh() } },
            )
        }

        item {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("بچه‌ها", style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.ExtraBold), modifier = Modifier.weight(1f))
                Text(
                    "افزودن", color = Palette.Indigo, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { addChild = true }.padding(8.dp),
                )
            }
        }

        if (o.children.isEmpty()) item {
            CardBox(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Mascot(sleeping = true)
                    Text("هنوز بچه‌ای اضافه نشده", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "اول فرزندتان را اضافه کنید، بعد با کد اتصال، اپ «ابرک» روی گوشی او را به این خانواده وصل کنید.",
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    )
                    PrimaryButton("افزودن فرزند", { addChild = true }, Modifier.fillMaxWidth())
                }
            }
        }
        items(o.children, key = { "c" + it.id }) { c -> ChildCard(c, details[c.id]) { go(Screen.Child(c.id)) } }

        if (o.children.isNotEmpty()) item {
            val first = o.children.first()
            val sleep = details[first.id]?.rules?.schedules?.firstOrNull { it.kind == "sleep" }
            val devices = o.children.flatMap { it.devices }
            val healthy = o.unackedAlerts == 0 && devices.all { it.permissionsOk }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                InfoTile(
                    R.drawable.ic_moon, "حالت خواب",
                    if (sleep != null) "${Fa.digits(sleep.start)} تا ${Fa.digits(sleep.end)}" else "تنظیم نشده",
                    dark = true, modifier = Modifier.weight(1f),
                ) { go(Screen.Rules(first.id)) }
                InfoTile(
                    R.drawable.ic_shield, "محافظ گوشی‌ها",
                    when {
                        devices.isEmpty() -> "وصل نشده"
                        healthy -> "همه سالم"
                        else -> "نیاز به بررسی"
                    },
                    dark = false, modifier = Modifier.weight(1f), warn = devices.isNotEmpty() && !healthy,
                ) { go(Screen.Alerts) }
            }
        }
    }

    if (addChild) AddChildDialog(
        onDismiss = { addChild = false },
        onAdd = { name, birthYear, limit ->
            addChild = false
            actions.run {
                val c = app.call { it.createChild(name, birthYear, limit) }
                app.refresh()
                go(Screen.Child(c.id))
            }
        },
    )
}

@Composable
private fun RequestCard(q: TimeRequest, child: String, busy: Boolean, onApprove: (Int) -> Unit, onDeny: () -> Unit) {
    CardBox(Modifier.fillMaxWidth(), color = Palette.Cream) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(child, Palette.Orange, Color.White, size = 40)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("$child ${Fa.duration(q.minutes)} وقت بیشتر خواسته", style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp))
                    val reason = if (q.reason.isBlank()) "" else "«${q.reason}» · "
                    Text(reason + Format.ago(q.created), style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = Palette.OrangeText)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton("تأیید ${Fa.duration(q.minutes)}", { onApprove(q.minutes) }, Modifier.weight(1f), enabled = !busy, height = 44, radius = 14)
                // Offer a smaller grant when it makes sense.
                val less = if (q.minutes > 30) 30 else if (q.minutes > 15) 15 else 0
                if (less > 0) {
                    Text(
                        Fa.duration(less), style = MaterialTheme.typography.labelLarge, color = Palette.Ink,
                        modifier = Modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(Color.White)
                            .clickable(enabled = !busy) { onApprove(less) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                TextButton(onDeny, enabled = !busy) { Text("رد", color = Palette.OrangeText, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

@Composable
private fun ChildCard(c: ChildSummary, detail: ChildDetail?, onClick: () -> Unit) {
    CardBox(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TimeRing(c.remainingMin, c.limitMin, size = 88.dp, stroke = 10.dp, locked = c.locked || c.fullLock) {
                Text(Fa.clock(c.remainingMin), style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.ExtraBold))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(c.name, style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    StatusChip(c)
                }
                Text(
                    "${Fa.duration(c.remainingMin)} از ${Fa.duration(c.limitMin)} مانده",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val dev = c.devices.firstOrNull { it.online } ?: c.devices.firstOrNull()
                val now = when {
                    dev == null -> "گوشی وصل نشده"
                    !dev.online -> "آخرین ارتباط: ${Format.ago(dev.lastSeen)}"
                    dev.foreground.isBlank() -> "الان: صفحه خاموش"
                    else -> "الان: ${detail?.let { appLabels(it)[dev.foreground] } ?: dev.foreground.substringAfterLast('.')}"
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(painterResource(R.drawable.ic_phone), null, Modifier.size(14.dp), tint = Palette.Sub)
                    Text(now, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The one thing a parent most needs to know about this child right now. */
@Composable
fun StatusChip(c: ChildSummary) {
    val online = c.devices.any { it.online }
    when {
        c.devices.isEmpty() -> Chip("بدون گوشی", Palette.OrangeText, Palette.OrangeSoft)
        c.unreadMessages > 0 -> Chip("${Fa.num(c.unreadMessages)} پیام تازه", Color.White, Palette.Orange)
        c.fullLock -> Chip("قفل کامل", Color.White, Palette.Ink)
        c.locked -> Chip("قفل", Palette.Violet, Palette.VioletSoft)
        c.remainingMin <= 0 -> Chip("وقت تمام", Palette.OrangeText, Palette.OrangeSoft)
        !online -> Chip("آفلاین", Palette.Sub, Palette.Ground)
        c.limitMin > 0 && c.remainingMin * 4 < c.limitMin -> Chip("رو به اتمام", Palette.OrangeText, Palette.OrangeSoft)
        else -> Chip("آنلاین", Palette.GreenText, Palette.GreenSoft)
    }
}

@Composable
private fun InfoTile(icon: Int, label: String, value: String, dark: Boolean, modifier: Modifier = Modifier, warn: Boolean = false, onClick: () -> Unit) {
    val fg = if (dark) Color.White else Palette.Ink
    CardBox(modifier.clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick), color = if (dark) Palette.Ink else MaterialTheme.colorScheme.surface, radius = 22.dp) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (dark) Color(0xFF9FB0FF) else if (warn) Palette.Orange else Palette.Indigo)
            Text(label, style = MaterialTheme.typography.bodyMedium, color = if (dark) Color(0xFFC8CFE6) else Palette.Sub)
            Text(value, style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp), color = if (warn) Palette.OrangeText else fg, maxLines = 1)
        }
    }
}

@Composable
private fun AddChildDialog(onDismiss: () -> Unit, onAdd: (String, Int, Int) -> Unit) {
    var name by remember { mutableStateOf("") }
    var year by remember { mutableStateOf("") }
    var limit by remember { mutableStateOf(120) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("افزودن فرزند") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(30) }, label = { Text("نام") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                DigitsField(year, { year = it }, "سال تولد شمسی (اختیاری)", 4, Modifier.fillMaxWidth())
                Text("وقت مجاز روزانه", style = MaterialTheme.typography.labelLarge)
                MinuteStepper(limit, { limit = it }, step = 30, min = 30, max = 720)
                Text("بعداً در «قوانین» دقیق‌تر تنظیمش می‌کنید.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            TextButton({
                val by = Format.birthYearFromInput(year)
                error = when {
                    name.isBlank() -> "نام را وارد کنید"
                    by == null -> "سال تولد را شمسی وارد کنید، مثل ۱۳۹۴"
                    else -> null
                }
                if (error == null && by != null) onAdd(name.trim(), by, limit)
            }) { Text("افزودن") }
        },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
}

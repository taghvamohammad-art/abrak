package ir.abrak.parent.ui

import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Canvas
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
import ir.abrak.core.KIND_TV
import ir.abrak.core.isTv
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
    var addTv by remember { mutableStateOf(false) }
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
    val side = Modifier.padding(horizontal = 18.dp)
    val sleep = (o?.children?.firstOrNull { !it.isTv } ?: o?.children?.firstOrNull())?.let { details[it.id] }?.rules?.schedules?.firstOrNull { it.kind == "sleep" }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Hero(
                name = app.store.parentName,
                online = o?.children?.count { c -> c.devices.any { it.online } },
                requests = o?.pendingRequests?.size ?: 0,
                sleep = sleep?.let { "خواب از ${Fa.digits(it.start)}" },
                alertDot = (o?.unackedAlerts ?: 0) > 0,
                onBell = { go(Screen.Alerts) },
            )
        }

        if (state.offline) item {
            Box(side) {
                Banner("به سرور وصل نیستیم؛ اطلاعات ممکنه قدیمی باشه.", Palette.OrangeSoft, Palette.OrangeText, "تلاش دوباره") {
                    actions.run { app.refresh() }
                }
            }
        }
        if (state.update != null) item {
            Box(side) {
                Banner("نسخه‌ی ${Fa.digits(state.update.versionName)} کودک‌بان آماده است.", Palette.VioletSoft, Palette.Violet, "به‌روزرسانی") { go(Screen.Settings) }
            }
        }

        if (o == null) {
            if (!state.offline) item { Loading() }
            return@LazyColumn
        }

        val names = o.children.associate { it.id to it.name }
        items(o.pendingRequests, key = { "r" + it.id }) { q ->
            Box(side) {
                RequestCard(
                    q, names[q.childId] ?: "فرزند", actions.busy,
                    onApprove = { m -> actions.run("${Fa.duration(m)} به وقت امروز اضافه شد") { app.call { it.approve(q.id, m) }; app.refresh() } },
                    onDeny = { actions.run("درخواست رد شد؛ تا فردا نمی‌تواند دوباره وقت بخواهد") { app.call { it.deny(q.id) }; app.refresh() } },
                )
            }
        }

        item {
            Row(side.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("بچه‌ها", style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.ExtraBold), modifier = Modifier.weight(1f))
                Text(
                    "+ تلویزیون", color = Palette.Indigo, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { addTv = true }.padding(8.dp),
                )
                Text(
                    "+ فرزند", color = Palette.Indigo, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { addChild = true }.padding(8.dp),
                )
            }
        }

        if (o.children.isEmpty()) item {
            CardBox(side.fillMaxWidth()) {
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
        // Children first, then the family TVs.
        items(o.children.sortedBy { it.isTv }, key = { "c" + it.id }) { c ->
            val caller = rememberCaller(app)
            val call = if (!c.isTv && c.devices.isNotEmpty()) ({ caller { app.startCall(c.id, c.name) } }) else null
            Box(side) { ChildCard(c, details[c.id], tintOf(o, c.id), call) { go(Screen.Child(c.id)) } }
        }

        // In-app calls to the other parent(s).
        val others = o.parents.filter { it.id != o.me }
        if (others.isNotEmpty()) item {
            val caller = rememberCaller(app)
            Row(side, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (p in others) {
                    CardBox(Modifier.weight(1f), radius = 22.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Avatar(p.name, Palette.VioletSoft, Palette.Violet, size = 36)
                            Text(
                                p.name.ifBlank { "والد دیگر" }, style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            // Message (with the unread count) and call, side by side.
                            Box {
                                SquareButton(
                                    R.drawable.ic_chat, "پیام به ${p.name}", { go(Screen.Chat(PARENTS_CHAT)) },
                                    size = 40, radius = 14, iconSize = 18,
                                )
                                val unread = o?.parentsUnread ?: 0
                                if (unread > 0) Text(
                                    Fa.num(unread), color = Color.White, style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.align(Alignment.TopEnd).clip(CircleShape).background(Palette.Candy)
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                            SquareButton(
                                R.drawable.ic_call, "تماس با ${p.name}",
                                { caller { app.callParent(p.id, p.name.ifBlank { "والد دیگر" }) } },
                                size = 40, radius = 14, iconSize = 18,
                            )
                        }
                    }
                }
            }
        }

        if (o.children.isNotEmpty()) item {
            val devices = o.children.flatMap { it.devices }
            val healthy = o.unackedAlerts == 0 && devices.all { it.permissionsOk }
            Row(side, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SleepTile(
                    if (sleep != null) "${Fa.digits(sleep.start)} تا ${Fa.digits(sleep.end)}" else "تنظیم نشده",
                    Modifier.weight(1f),
                ) { go(Screen.Rules((o.children.firstOrNull { !it.isTv } ?: o.children.first()).id)) }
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

    if (addTv) AddTvDialog(
        onDismiss = { addTv = false },
        onAdd = { name, limit ->
            addTv = false
            actions.run {
                val c = app.call { it.createChild(name, 0, limit, KIND_TV) }
                app.refresh()
                go(Screen.Child(c.id))
            }
        },
    )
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

/** Indigo header with greeting, family summary and ابرک peeking out under the cards. */
@Composable
private fun Hero(name: String, online: Int?, requests: Int, sleep: String?, alertDot: Boolean, onBell: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp)).background(Palette.Indigo)) {
        // The cloud sits at the far (left) side, lower edge.
        Mascot(Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 6.dp).size(104.dp, 76.dp), sleeping = false)
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 26.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Fa.dateTitle(LocalDate.now()), style = MaterialTheme.typography.bodyMedium, color = Color(0xFFC8CFFF))
                    val greet = Format.greeting(LocalTime.now().hour)
                    Text(
                        if (name.isBlank()) greet else "$greet، $name", color = Color.White,
                        style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(Palette.HeroDeep).clickable(onClick = onBell),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_bell), "هشدارها", Modifier.size(21.dp), tint = Color.White)
                    if (alertDot) Box(Modifier.align(Alignment.TopStart).padding(start = 11.dp, top = 10.dp).size(8.dp).clip(CircleShape).background(Palette.Peach))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(end = 110.dp)) {
                if (online != null) HeroPill("${Fa.num(online)} آنلاین")
                if (requests > 0) HeroPill("${Fa.num(requests)} درخواست")
                if (sleep != null) HeroPill(sleep)
            }
        }
    }
}

@Composable
private fun HeroPill(text: String) {
    Text(
        text, color = Color.White, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(Palette.HeroDeep).padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

/** Night-sky tile: bedtime at a glance. */
@Composable
private fun SleepTile(value: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(22.dp)).background(Palette.Sky).clickable(onClick = onClick)) {
        Canvas(Modifier.matchParentSize()) {
            val dots = listOf(0.18f to 0.2f, 0.32f to 0.42f, 0.1f to 0.55f, 0.26f to 0.75f)
            for ((x, y) in dots) drawCircle(Color.White.copy(alpha = 0.7f), 1.6.dp.toPx(), Offset(size.width * x, size.height * y))
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_moon), null, Modifier.size(22.dp), tint = Palette.Moon)
            Text("حالت خواب", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFC8CFE6))
            Text(value, style = MaterialTheme.typography.titleLarge.copy(fontSize = 17.sp), color = Color.White, maxLines = 1)
        }
    }
}

@Composable
private fun RequestCard(q: TimeRequest, child: String, busy: Boolean, onApprove: (Int) -> Unit, onDeny: () -> Unit) {
    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(child, Color(0xFFFFE6D3), Color(0xFFB4561E), size = 40)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("$child ${Fa.duration(q.minutes)} وقت بیشتر خواسته", style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp))
                    val reason = if (q.reason.isBlank()) "" else "«${q.reason}» · "
                    Text(reason + Format.ago(q.created), style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = Palette.OrangeText)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton("تأیید ${Fa.duration(q.minutes)}", { onApprove(q.minutes) }, Modifier.weight(1f), enabled = !busy, color = Palette.Green, height = 44, radius = 14)
                // Offer a smaller grant when it makes sense.
                val less = if (q.minutes > 30) 30 else if (q.minutes > 15) 15 else 0
                if (less > 0) {
                    Text(
                        Fa.duration(less), style = MaterialTheme.typography.labelLarge, color = Palette.Ink,
                        modifier = Modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(Palette.Ground)
                            .clickable(enabled = !busy) { onApprove(less) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                TextButton(onDeny, enabled = !busy) { Text("رد", color = Palette.OrangeText, style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

@Composable
private fun ChildCard(c: ChildSummary, detail: ChildDetail?, tint: Tint, onCall: (() -> Unit)?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(tint.bg).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TimeRing(
            c.remainingMin, c.limitMin, size = 84.dp, stroke = 10.dp, locked = c.locked || c.fullLock,
            ringColor = tint.ring, trackColor = tint.track, innerColor = Color.White,
        ) {
            Text(Fa.clock(c.remainingMin), color = tint.title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.ExtraBold))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    c.name, color = tint.title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                StatusChip(c)
            }
            Text(
                "${Fa.duration(c.remainingMin)} از ${Fa.duration(c.limitMin)} مانده",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = tint.sub,
            )
            val dev = c.devices.firstOrNull { it.online } ?: c.devices.firstOrNull()
            val now = when {
                dev == null -> if (c.isTv) "تلویزیون وصل نشده" else "گوشی وصل نشده"
                c.isTv && dev.online && dev.foreground.isBlank() -> "الان: خاموش"
                !dev.online -> "آخرین ارتباط: ${Format.ago(dev.lastSeen)}"
                dev.foreground.isBlank() -> "الان: صفحه خاموش"
                else -> "الان: ${detail?.let { appLabels(it)[dev.foreground] } ?: dev.labels[dev.foreground] ?: dev.foreground.substringAfterLast('.')}"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(painterResource(if (c.isTv) R.drawable.ic_tv else R.drawable.ic_phone), null, Modifier.size(14.dp), tint = tint.sub)
                Text(now, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = tint.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // In-app call to the child's phone, right from the card.
        if (onCall != null) SquareButton(R.drawable.ic_call, "تماس با ${c.name}", onCall, size = 42, radius = 14, iconSize = 19)
    }
}

/** The one thing a parent most needs to know about this child right now. */
@Composable
fun StatusChip(c: ChildSummary) {
    val online = c.devices.any { it.online }
    when {
        c.devices.isEmpty() -> Chip(if (c.isTv) "وصل نشده" else "بدون گوشی", Palette.OrangeText, Palette.OrangeSoft)
        c.unreadMessages > 0 -> Chip("${Fa.num(c.unreadMessages)} پیام تازه", Color.White, Palette.Orange)
        c.fullLock -> Chip("قفل کامل", Color.White, Palette.Ink)
        c.locked -> Chip("قفل", Palette.Violet, Palette.VioletSoft)
        c.remainingMin <= 0 -> Chip("وقت تمام", Palette.OrangeText, Palette.OrangeSoft)
        !online -> Chip("آفلاین", Palette.Sub, Color.White)
        c.limitMin > 0 && c.remainingMin * 4 < c.limitMin -> Chip("رو به اتمام", Palette.OrangeText, Color.White)
        else -> Chip("آنلاین", Palette.GreenText, Color.White)
    }
}

@Composable
private fun InfoTile(icon: Int, label: String, value: String, dark: Boolean, modifier: Modifier = Modifier, warn: Boolean = false, onClick: () -> Unit) {
    val fg = if (dark) Color.White else Palette.Ink
    CardBox(modifier.clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick), color = if (dark) Palette.Ink else if (warn) Palette.OrangeSoft else Palette.VioletSoft, radius = 22.dp) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = if (dark) Color(0xFF9FB0FF) else if (warn) Palette.Orange else Palette.Violet)
            Text(label, style = MaterialTheme.typography.bodyMedium, color = if (dark) Color(0xFFC8CFE6) else if (warn) Palette.OrangeText else Color(0xFF5B4FB0))
            Text(value, style = MaterialTheme.typography.titleLarge.copy(fontSize = 17.sp), color = if (warn) Palette.OrangeText else if (dark) fg else Color(0xFF3B2F99), maxLines = 1)
        }
    }
}

@Composable
private fun AddTvDialog(onDismiss: () -> Unit, onAdd: (String, Int) -> Unit) {
    var name by remember { mutableStateOf("تلویزیون") }
    var limit by remember { mutableStateOf(120) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("افزودن تلویزیون") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(30) }, label = { Text("نام (مثلاً تلویزیون پذیرایی)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("وقت مجاز روزانه", style = MaterialTheme.typography.labelLarge)
                MinuteStepper(limit, { limit = it }, step = 30, min = 30, max = 720)
                Text(
                    "همه‌ی بچه‌ها از یک سهم مشترک استفاده می‌کنند. ساعت خواب ۲۲ تا ۷ پیش‌فرض است و در «قوانین» عوض می‌شود.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton({ if (name.isNotBlank()) onAdd(name.trim(), limit) }) { Text("افزودن") } },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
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

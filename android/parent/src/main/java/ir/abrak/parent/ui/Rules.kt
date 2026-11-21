package ir.abrak.parent.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.Contact
import ir.abrak.core.Fa
import ir.abrak.core.Rules
import ir.abrak.core.Schedule
import ir.abrak.parent.Format
import ir.abrak.parent.ParentApp
import ir.abrak.parent.R
import ir.abrak.ui.CardBox
import ir.abrak.ui.Palette
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

private val SleepColor = Color(0xFF4B5AA0)
private val SchoolColor = Color(0xFFA3B1FF)

private fun kindColor(kind: String): Color = when (kind) {
    "sleep" -> SleepColor
    "school" -> SchoolColor
    else -> Palette.Lilac
}

/** Daily limit, schedules and the two safety switches for one child. Edits are saved together. */
@Composable
fun RulesScreen(app: ParentApp, id: String, go: (Screen) -> Unit) {
    val actions = rememberActions()
    val details by app.details.collectAsStateWithLifecycle()
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        try {
            app.loadChild(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    val d = details[id]
    if (d == null) {
        if (failed) Banner("اطلاعات دریافت نشد. اتصال را بررسی کنید.", Palette.OrangeSoft, Palette.OrangeText) else Loading()
        return
    }

    // A change made elsewhere (new policy version) replaces the draft.
    var draft by remember(d.policyVersion) { mutableStateOf(d.rules) }
    var editing by remember { mutableStateOf<Int?>(null) } // index in draft.schedules, -1 = new
    var editingContact by remember { mutableStateOf<Int?>(null) } // index in draft.contacts, -1 = new
    val dirty = draft != d.rules

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DayPlan(draft.schedules)

            CardBox(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("وقت روزانه", style = MaterialTheme.typography.titleLarge)
                    MinuteStepper(draft.dailyLimitMin, { draft = draft.copy(dailyLimitMin = it) })
                    Text(
                        "اپ‌های «همیشه مجاز» از این وقت کم نمی‌کنن. تغییر فقط برای امروز را از صفحه‌ی ${d.name} بدید.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            CardBox(Modifier.fillMaxWidth()) {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("زمان‌بندی‌ها", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (draft.schedules.size < 20) {
                            Text(
                                "افزودن", color = Palette.Indigo, style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { editing = -1 }.padding(8.dp),
                            )
                        }
                    }
                    if (draft.schedules.isEmpty()) {
                        Text("زمان‌بندی‌ای نیست. در ساعت‌های خواب یا مدرسه گوشی قفل می‌شه.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                    }
                    draft.schedules.forEachIndexed { i, s ->
                        if (i > 0) HorizontalDivider(color = Palette.Ground)
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { editing = i }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(kindColor(s.kind).copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                                Icon(painterResource(if (s.kind == "sleep") R.drawable.ic_moon else R.drawable.ic_lock), null, tint = Palette.Indigo)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(s.name.ifBlank { Format.scheduleKind(s.kind) }, style = MaterialTheme.typography.titleMedium)
                                Text(Format.scheduleLine(s), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            // A TV calls no one: the allowed numbers only matter on a phone.
            if (d.kind != "tv") CardBox(Modifier.fillMaxWidth()) {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("شماره‌های مجاز برای تماس", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (draft.contacts.size < 5) {
                            Text(
                                "افزودن", color = Palette.Indigo, style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { editingContact = -1 }.padding(8.dp),
                            )
                        }
                    }
                    Text(
                        "در «قفل کامل» ${d.name} فقط به این شماره‌ها زنگ می‌زند.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    draft.contacts.forEachIndexed { i, c ->
                        if (i > 0) HorizontalDivider(color = Palette.Ground)
                        LinkRow(c.name.ifBlank { "بی‌نام" }, Fa.digits(c.phone)) { editingContact = i }
                    }
                }
            }

            CardBox(Modifier.fillMaxWidth()) {
                Column {
                    SwitchRow("اپ جدید نیاز به تأیید داره", "هر نصب جدید تا وقتی شما تصمیم نگرفتید بسته می‌مونه.", draft.approveNewApps) { draft = draft.copy(approveNewApps = it) }
                    HorizontalDivider(color = Palette.Ground)
                    SwitchRow("VPN مسدود", "هم اپ‌های VPN بسته می‌شوند و هم هیچ VPNی روشن نمی‌شود. خاموش: VPN آزاد است (مثلاً برای تلویزیون).", draft.blockVpnApps) { draft = draft.copy(blockVpnApps = it) }
                    HorizontalDivider(color = Palette.Ground)
                    LinkRow("قوانین اپ‌ها", "${Fa.num(d.installed.size)} اپ نصب‌شده · ${Fa.num(d.rules.apps.size)} قانون") { go(Screen.Apps(id)) }
                }
            }
        }

        if (dirty) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                PrimaryButton(if (actions.busy) "در حال ذخیره…" else if (d.kind == "tv") "ذخیره و فرستادن به تلویزیون" else "ذخیره و فرستادن به گوشی", {
                    val rules = draft
                    actions.run("قوانین ذخیره شد") {
                        app.call { it.putRules(id, rules) }
                        app.loadChild(id)
                        app.refresh()
                    }
                }, Modifier.weight(1f), enabled = !actions.busy)
                TextButton({ draft = d.rules }, enabled = !actions.busy) { Text("انصراف", color = Palette.Sub) }
            }
        }
    }

    editingContact?.let { index ->
        ContactDialog(
            initial = draft.contacts.getOrNull(index),
            onDismiss = { editingContact = null },
            onDelete = {
                draft = draft.copy(contacts = draft.contacts.filterIndexed { i, _ -> i != index })
                editingContact = null
            },
            onSave = { c ->
                draft = draft.copy(
                    contacts = if (index in draft.contacts.indices) draft.contacts.mapIndexed { i, old -> if (i == index) c else old }
                    else draft.contacts + c,
                )
                editingContact = null
            },
        )
    }

    editing?.let { index ->
        ScheduleDialog(
            tv = d.kind == "tv",
            initial = draft.schedules.getOrNull(index),
            onDismiss = { editing = null },
            onDelete = {
                draft = draft.copy(schedules = draft.schedules.filterIndexed { i, _ -> i != index })
                editing = null
            },
            onSave = { s ->
                draft = draft.copy(
                    schedules = if (index in draft.schedules.indices) draft.schedules.mapIndexed { i, old -> if (i == index) s else old }
                    else draft.schedules + s,
                )
                editing = null
            },
        )
    }
}

@Composable
fun SwitchRow(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked, onChange, enabled = enabled,
            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Green, checkedThumbColor = Color.White),
        )
    }
}

/** "برنامه روزانه" from the mockup: today's 24 hours, midnight on the right. */
@Composable
private fun DayPlan(schedules: List<Schedule>) {
    val weekday = LocalDate.now().dayOfWeek.value % 7 // ISO Monday = 1 ... Sunday = 7 -> 0
    val parts = Format.dayParts(schedules, weekday)
    CardBox(Modifier.fillMaxWidth(), color = Palette.Ink) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("برنامه امروز", style = MaterialTheme.typography.titleMedium, color = Color.White)
            Box(Modifier.fillMaxWidth().height(16.dp).clip(RoundedCornerShape(99.dp)).background(Palette.Green)) {
                Canvas(Modifier.fillMaxSize()) {
                    for ((from, to, kind) in parts) {
                        // Right-to-left time axis: 00:00 at the right edge.
                        val left = size.width * (1f - to / 1440f)
                        drawRect(kindColor(kind), Offset(left, 0f), Size(size.width * (to - from) / 1440f, size.height))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (h in listOf("۰۰:۰۰", "۰۶:۰۰", "۱۲:۰۰", "۱۸:۰۰", "۲۴")) {
                    Text(h, style = MaterialTheme.typography.labelSmall, color = Color(0xFFD5DBF5))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Legend("خواب", SleepColor)
                Legend("مدرسه", SchoolColor)
                Legend("آزاد با سقف", Palette.Green)
            }
        }
    }
}

@Composable
private fun Legend(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))
        Text(text, style = MaterialTheme.typography.labelSmall, color = Color.White)
    }
}

@Composable
private fun ScheduleDialog(tv: Boolean, initial: Schedule?, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Schedule) -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var kind by remember { mutableStateOf(initial?.kind ?: "custom") }
    var sh by remember { mutableStateOf(initial?.start?.take(2) ?: "") }
    var sm by remember { mutableStateOf(initial?.start?.takeLast(2) ?: "") }
    var eh by remember { mutableStateOf(initial?.end?.take(2) ?: "") }
    var em by remember { mutableStateOf(initial?.end?.takeLast(2) ?: "") }
    var days by remember { mutableStateOf(initial?.days?.toSet() ?: emptySet()) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "زمان‌بندی تازه" else "ویرایش زمان‌بندی") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (k in listOf("sleep", "school", "custom")) Pill(Format.scheduleKind(k), kind == k) { kind = k }
                }
                OutlinedTextField(name, { name = it.take(30) }, label = { Text("نام (اختیاری)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("از ساعت", style = MaterialTheme.typography.labelLarge)
                TimeFields(sh, sm, { sh = it }, { sm = it })
                Text("تا ساعت", style = MaterialTheme.typography.labelLarge)
                TimeFields(eh, em, { eh = it }, { em = it })
                Text("اگر پایان زودتر از شروع باشد، تا فردا ادامه دارد (مثل خواب).", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    when {
                        tv && kind == "sleep" -> "در ساعت خواب تلویزیون کامل قفل می‌شود و فقط صفحه‌ی «وقت خوابه» می‌ماند."
                        tv -> "در این ساعت‌ها فقط اپ‌های همیشه‌مجاز تلویزیون باز می‌شوند."
                        kind == "sleep" -> "در ساعت خواب گوشی کامل قفل می‌شود: همه‌ی اپ‌ها، حتی پیام‌رسان‌ها و اپ‌های همیشه‌مجاز. فقط صفحه‌ی «وقت خوابه» و تماس با شماره‌های مجاز می‌ماند."
                        else -> "در این ساعت‌ها فقط تلفن و اپ‌های همیشه‌مجاز باز می‌شوند."
                    },
                    style = MaterialTheme.typography.bodyMedium, color = if (kind == "sleep") Palette.Violet else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("روزها (هیچ‌کدام = هر روز)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((n, letter) in Format.weekDays) {
                        val on = n in days
                        Text(
                            letter, color = if (on) Color.White else Palette.Ink, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (on) Palette.Ink else Palette.Ground)
                                .clickable { days = if (on) days - n else days + n }.padding(vertical = 9.dp),
                        )
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (initial != null) TextButton(onDelete) { Text("حذف این زمان‌بندی", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton({
                val start = Format.time(sh, sm)
                val end = Format.time(eh, em)
                error = when {
                    start == null || end == null -> "ساعت را درست وارد کنید (۰ تا ۲۳ و ۰ تا ۵۹)"
                    start == end -> "شروع و پایان یکی است"
                    else -> null
                }
                if (start != null && end != null && start != end) {
                    onSave(Schedule(name = name.trim(), kind = kind, days = if (days.size == 7) emptyList() else days.sorted(), start = start, end = end))
                }
            }) { Text("تأیید") }
        },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
}

@Composable
private fun ContactDialog(initial: Contact?, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Contact) -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var phone by remember { mutableStateOf(initial?.phone ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "شماره‌ی تازه" else "ویرایش شماره") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(30) }, label = { Text("نام، مثل مامان") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                // Phone numbers read left to right even in a Persian layout.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        phone, { phone = it.take(20) }, label = { Text("شماره") }, singleLine = true, isError = error != null,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone),
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                if (initial != null) TextButton(onDelete) { Text("حذف این شماره", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton({
                val p = Format.phone(phone)
                if (p == null) error = "شماره را درست وارد کنید، مثل ۰۹۱۲۱۲۳۴۵۶۷" else onSave(Contact(name = name.trim(), phone = p))
            }) { Text("تأیید") }
        },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
}

/** Hour and minute boxes. Kept left-to-right so they read like a clock (HH : MM). */
@Composable
private fun TimeFields(hour: String, minute: String, onHour: (String) -> Unit, onMinute: (String) -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DigitsField(hour, onHour, "ساعت", 2, Modifier.weight(1f))
            Text(":", style = MaterialTheme.typography.titleLarge)
            DigitsField(minute, onMinute, "دقیقه", 2, Modifier.weight(1f))
        }
    }
}

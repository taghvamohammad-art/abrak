package ir.abrak.parent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.AppMode
import ir.abrak.core.ChildDetail
import ir.abrak.core.DeviceSummary
import ir.abrak.core.Fa
import ir.abrak.core.PairingCode
import ir.abrak.core.isTv
import ir.abrak.parent.Format
import ir.abrak.parent.ParentApp
import ir.abrak.parent.R
import ir.abrak.ui.CardBox
import ir.abrak.ui.Chip
import ir.abrak.ui.Palette
import ir.abrak.ui.TimeRing
import ir.abrak.ui.UsageBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Display names for packages: labels saved in rules, then what the phone reported. */
fun appLabels(d: ChildDetail): Map<String, String> =
    d.devices.fold(emptyMap<String, String>()) { m, dev -> m + dev.labels } +
    d.rules.apps.filter { it.label.isNotBlank() }.associate { it.pkg to it.label } +
        d.installed.filter { it.label.isNotBlank() }.associate { it.pkg to it.label }

/** The remote-control screen for one child (mockup 2). */
@Composable
fun ChildScreen(app: ParentApp, id: String, go: (Screen) -> Unit, back: () -> Unit) {
    val actions = rememberActions()
    val details by app.details.collectAsStateWithLifecycle()
    var failed by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    var pairing by remember { mutableStateOf<PairingCode?>(null) }
    var unpair by remember { mutableStateOf<DeviceSummary?>(null) }
    var pinFor by remember { mutableStateOf<DeviceSummary?>(null) }
    var unpairSure by remember { mutableStateOf(false) } // second step of the confirmation
    var confirmFull by remember { mutableStateOf(false) }
    var askWatch by remember { mutableStateOf(false) }

    suspend fun load() {
        try {
            app.loadChild(id)
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    // Later changes (usage, "applied on the phone") arrive through the app's live connection.
    LaunchedEffect(id) { load() }

    val d = details[id]
    val tv = d?.isTv == true
    // What the profile runs on, for the wording: "گوشی" or "تلویزیون".
    val thing = if (tv) "تلویزیون" else "گوشی"
    Column(Modifier.fillMaxSize()) {
        val dev = d?.devices?.firstOrNull()
        val subtitle = listOfNotNull(
            d?.takeIf { !tv }?.let { Format.age(it.birthYear) }?.let { "${Fa.num(it)} ساله" },
            dev?.model?.ifBlank { null },
            dev?.let { Format.deviceMode(it.mode) },
        ).joinToString(" · ").ifEmpty { null }
        TopBar(d?.name ?: "", back, subtitle) {
            if (d != null) {
                when {
                    d.devices.isEmpty() -> Chip(if (tv) "وصل نشده" else "بدون گوشی", Palette.OrangeText, Palette.OrangeSoft)
                    d.devices.any { it.online } -> Chip("آنلاین", Palette.GreenText, Palette.GreenSoft)
                    else -> Chip("آفلاین", Palette.Sub, Color.White)
                }
            }
        }
        if (d == null) {
            if (failed) {
                Column(Modifier.padding(16.dp)) {
                    Banner("اطلاعات دریافت نشد.", Palette.OrangeSoft, Palette.OrangeText, "تلاش دوباره") { actions.run { load() } }
                }
            } else Loading()
            return@Column
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (failed) Banner("به سرور وصل نیستیم؛ اطلاعات ممکنه قدیمی باشه.", Palette.OrangeSoft, Palette.OrangeText)

            val tint = tintOf(app.state.value.overview, id)
            CardBox(Modifier.fillMaxWidth(), radius = 30.dp, color = tint.bg) {
                Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    TimeRing(
                        d.remainingMin, d.limitMin, size = 230.dp, stroke = 18.dp, locked = d.locked || d.fullLock,
                        ringColor = tint.ring, trackColor = tint.track, innerColor = Color.White,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(if (d.fullLock) "قفل کامل" else "مانده امروز", style = MaterialTheme.typography.bodyMedium, color = tint.sub)
                            Text(Fa.clock(d.remainingMin), color = tint.title, style = MaterialTheme.typography.displayLarge.copy(fontSize = 46.sp, lineHeight = 52.sp))
                            Text("از ${Fa.duration(d.limitMin)}", style = MaterialTheme.typography.bodyMedium, color = tint.sub)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val enabled = !actions.busy
                        AdjustButton("−", Color.White, Palette.Ink, Modifier.width(56.dp), enabled && d.limitMin > 0) {
                            actions.run("${Fa.duration(15)} از وقت امروز کم شد") { app.call { it.adjust(id, -15) }; load() }
                        }
                        for (m in listOf(15, 30)) {
                            AdjustButton("+${Fa.num(m)}", Color.White, tint.title, Modifier.weight(1f), enabled) {
                                actions.run("${Fa.duration(m)} به وقت امروز اضافه شد") { app.call { it.adjust(id, m) }; load() }
                            }
                        }
                        AdjustButton("+۱ ساعت", tint.ring, Color.White, Modifier.weight(1.3f), enabled) {
                            actions.run("${Fa.duration(60)} به وقت امروز اضافه شد") { app.call { it.adjust(id, 60) }; load() }
                        }
                    }
                    Text(
                        syncLine(d) + " · مقدار دلخواه",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = tint.sub,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { custom = true }.padding(6.dp),
                    )
                }
            }

            // "Parents watching" on a TV: limits off, and the time isn't the child's.
            // On a phone the same window opens it up completely, for the parent to use.
            val watching = d.freeUntil > System.currentTimeMillis()
            val freeName = if (tv) "تماشای والدین" else "باز کردن کامل"
            if (watching) {
                Banner(
                    "$freeName تا ${untilText(d.freeUntil)} · همه‌ی محدودیت‌های $thing برداشته شده و این زمان از وقت بچه کم نمی‌شود.",
                    Palette.GreenSoft, Palette.GreenText, "پایان",
                ) { actions.run("محدودیت‌های $thing برگشت") { app.call { it.parentsWatching(id, 0) }; load() } }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Tile(if (tv) R.drawable.ic_tv else R.drawable.ic_unlock, freeName, watching, Modifier.weight(1f), !actions.busy) {
                    if (watching) actions.run("محدودیت‌های $thing برگشت") { app.call { it.parentsWatching(id, 0) }; load() }
                    else askWatch = true
                }
                Tile(R.drawable.ic_lock, "قفل فوری", d.locked, Modifier.weight(1f), !actions.busy) {
                    val on = !d.locked
                    actions.run(if (on) "$thing قفل شد" else "قفل برداشته شد") { app.call { it.lock(id, on) }; load() }
                }
                Tile(R.drawable.ic_wifi, "قطع نت", d.internetBlocked, Modifier.weight(1f), !actions.busy) {
                    val on = !d.internetBlocked
                    actions.run(if (on) "اینترنت $thing قطع شد" else "اینترنت $thing وصل شد") { app.call { it.internet(id, on) }; load() }
                }
                // A TV has no chat and nothing to keep open: the plain lock is the whole lock.
                if (!tv) {
                    Tile(R.drawable.ic_shield, "قفل کامل", d.fullLock, Modifier.weight(1f), !actions.busy) {
                        if (d.fullLock) actions.run("قفل کامل برداشته شد") { app.call { it.fullLock(id, false) }; load() }
                        else confirmFull = true
                    }
                    Tile(R.drawable.ic_chat, "پیام‌ها", false, Modifier.weight(1f), badge = d.unreadMessages) { go(Screen.Chat(id)) }
                }
            }

            if (!tv && d.devices.isNotEmpty()) LocationCard(app, d)

            val labels = appLabels(d)
            CardBox(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("مصرف امروز", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold), modifier = Modifier.weight(1f))
                        Text(
                            "قوانین اپ‌ها", color = Palette.Indigo, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { go(Screen.Apps(id)) }.padding(6.dp),
                        )
                    }
                    val top = d.todayApps.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(6)
                    if (top.isEmpty()) {
                        Text("امروز هنوز استفاده‌ای ثبت نشده.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val rules = d.rules.apps.associateBy { it.pkg }
                    val max = (top.firstOrNull()?.value ?: 1).toFloat()
                    for ((pkg, used) in top) {
                        val rule = rules[pkg]
                        val name = labels[pkg] ?: pkg.substringAfterLast('.')
                        when {
                            rule != null && rule.mode == AppMode.LIMIT && rule.limitMin > 0 ->
                                UsageBar(name, "${Fa.num(used)} از ${Fa.duration(rule.limitMin)}", used / rule.limitMin.toFloat(), Palette.Orange, Palette.OrangeSoft)
                            rule != null && rule.mode == AppMode.ALWAYS ->
                                UsageBar(name, "${Fa.duration(used)} · بدون سقف", used / max, Palette.Green, Palette.GreenSoft)
                            else -> UsageBar(name, Fa.duration(used), used / max, Palette.Violet, Palette.VioletSoft)
                        }
                    }
                }
            }

            SectionTitle(if (tv) "اتصال تلویزیون" else "گوشی‌ها")
            if (d.devices.isEmpty()) {
                Text(
                    if (tv) "با دکمه‌ی «نصب ابرک روی تلویزیون» همه‌چیز از همین گوشی و از روی وای‌فای انجام می‌شود. اگر ابرک را جور دیگری نصب کرده‌اید، این‌جا کد اتصال بگیرید و در ابرک وارد کنید."
                    else "ابرک را روی گوشی ${d.name} نصب کنید، بعد این‌جا کد اتصال بگیرید و در ابرک وارد کنید.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Only the family's admin may disconnect a phone.
            val ov = app.state.value.overview
            val admin = ov == null || ov.admin.isBlank() || ov.me == ov.admin
            for (device in d.devices) DeviceCard(device, labels, thing, if (admin) ({ unpair = device }) else null) { pinFor = device }
            val newCode = { actions.run { pairing = app.call { it.pairing(id) } } }
            if (d.devices.isEmpty()) PrimaryButton("گرفتن کد اتصال", newCode, Modifier.fillMaxWidth(), enabled = !actions.busy)
            else if (!tv) SoftButton("اتصال یک گوشی دیگر", newCode, Modifier.fillMaxWidth(), enabled = !actions.busy)
            // Install and connect ابرک through a cable from this phone (USB OTG).
            if (!tv && app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST)) {
                SoftButton("نصب ابرک با کابل از همین گوشی", { go(Screen.UsbInstall(id)) }, Modifier.fillMaxWidth(), enabled = !actions.busy, color = Palette.Indigo)
            }
            // TV: the same installer over Wi-Fi (adb on port 5555).
            if (tv) SoftButton(
                if (d.devices.isEmpty()) "نصب ابرک روی تلویزیون از همین گوشی" else "نصب دوباره / حالت کامل روی تلویزیون",
                { go(Screen.UsbInstall(id)) }, Modifier.fillMaxWidth(), enabled = !actions.busy, color = Palette.Indigo,
            )
            if (!tv) TextButton({ edit = true }, Modifier.fillMaxWidth()) { Text("ویرایش نام و سال تولد", color = Palette.Indigo) }
        }
    }

    if (edit && d != null) EditChildDialog(d, onDismiss = { edit = false }) { name, birthYear ->
        edit = false
        actions.run("ذخیره شد") { app.call { it.updateChild(id, name, birthYear) }; load(); app.refresh() }
    }
    if (custom) CustomAdjustDialog(onDismiss = { custom = false }) { minutes ->
        custom = false
        actions.run(if (minutes > 0) "${Fa.duration(minutes)} به وقت امروز اضافه شد" else "${Fa.duration(-minutes)} از وقت امروز کم شد") {
            app.call { it.adjust(id, minutes) }
            load()
        }
    }
    pairing?.let { PairingDialog(it, tv) { pairing = null } }
    if (askWatch && d != null) {
        AlertDialog(
            onDismissRequest = { askWatch = false },
            title = { Text(if (tv) "تماشای والدین" else "باز کردن کامل گوشی") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (tv) "تا چه وقت؟ در این مدت همه‌ی محدودیت‌های تلویزیون برداشته می‌شود (وقت روزانه، برنامه‌ها، اینترنت و قفل) و این زمان از وقت بچه کم نمی‌شود. بعدش همه‌چیز خودش برمی‌گردد."
                        else "تا چه وقت؟ در این مدت گوشی کاملاً باز است: وقت روزانه، برنامه‌ها، قفل و اینترنت آزادند و نصب و حذف برنامه، تنظیمات برنامه‌ها و VPN هم باز می‌شود. این زمان از وقت بچه کم نمی‌شود و بعدش همه‌چیز خودش برمی‌گردد. (بازگشت به تنظیمات کارخانه همیشه بسته می‌ماند.)",
                    )
                    val untilNight = minutesUntilMidnight()
                    for ((label, m) in listOf("۱ ساعت" to 60, "۲ ساعت" to 120, "۳ ساعت" to 180, "تا آخر امشب" to untilNight)) {
                        SoftButton(label, {
                            askWatch = false
                            actions.run("محدودیت‌های $thing تا ${untilText(System.currentTimeMillis() + m * 60_000L)} برداشته شد") {
                                app.call { it.parentsWatching(id, m) }; load()
                            }
                        }, Modifier.fillMaxWidth(), color = Palette.Indigo)
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ askWatch = false }) { Text("انصراف") } },
        )
    }
    if (confirmFull && d != null) {
        val contacts = d.rules.contacts
        AlertDialog(
            onDismissRequest = { confirmFull = false },
            title = { Text("قفل کامل گوشی ${d.name}؟") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("گوشی فقط صفحه‌ی ابرک را نشان می‌دهد: هیچ اپ، صفحه‌ی اصلی یا اعلانی باز نمی‌شود. ${d.name} فقط می‌تواند برایتان پیام بفرستد و به شماره‌های مجاز زنگ بزند. تماس اضطراری از منوی دکمه‌ی پاور می‌ماند.")
                    Text(
                        if (contacts.isEmpty()) "هنوز شماره‌ای برای تماس تعریف نکرده‌اید (قوانین ← شماره‌های مجاز)."
                        else "شماره‌های مجاز: " + contacts.joinToString("، ") { it.name.ifBlank { Fa.digits(it.phone) } },
                        color = if (contacts.isEmpty()) Palette.OrangeText else Palette.Sub,
                    )
                    if (d.devices.any { it.mode != "full" }) {
                        Text("روی گوشی در حالت سبک، قفل کامل قابل دور زدن است.", color = Palette.OrangeText)
                    }
                }
            },
            confirmButton = {
                TextButton({
                    confirmFull = false
                    actions.run("گوشی قفل کامل شد") { app.call { it.fullLock(id, true) }; load() }
                }) { Text("قفل کن") }
            },
            dismissButton = { TextButton({ confirmFull = false }) { Text("انصراف") } },
        )
    }
    pinFor?.let { device ->
        NewPinDialog(thing, onDismiss = { pinFor = null }) { pin ->
            pinFor = null
            actions.run("رمز جدید حالت والدین به $thing فرستاده شد") { app.call { it.setDevicePin(device.id, pin) } }
        }
    }
    unpair?.let { device ->
        val phone = device.model.ifBlank { thing }
        val child = d?.name.orEmpty()
        val close = { unpair = null; unpairSure = false }
        if (!unpairSure) AlertDialog(
            onDismissRequest = close,
            title = { Text(if (tv) "حذف اتصال $child؟" else "حذف اتصال گوشی $child؟") },
            text = {
                Text(
                    "با این کار «$phone» از خانواده جدا می‌شود و همان لحظه آزاد می‌شود:\n" +
                        "• محدودیت زمان، قفل‌ها و قوانین اپ‌ها برداشته می‌شوند.\n" +
                        "• دیگر مصرف، پیام و هشدار این $thing را نمی‌بینید.\n" +
                        "• برای برگرداندن، باید در ابرک دوباره کد اتصال تازه وارد کنید.\n\n" +
                        "اگر فقط می‌خواهید کمی آزاد باشد، به‌جای این کار وقت اضافه بدهید یا قفل را بردارید.",
                )
            },
            confirmButton = { TextButton({ unpairSure = true }) { Text("ادامه", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(close) { Text("انصراف") } },
        ) else AlertDialog(
            onDismissRequest = close,
            title = { Text("مطمئنید؟") },
            text = { Text("اتصال «$phone» برای همیشه حذف می‌شود و ${if (tv) child else "گوشی $child"} بی‌محدودیت می‌شود. این کار برگشت ندارد.") },
            confirmButton = {
                TextButton({
                    close()
                    actions.run(if (tv) "اتصال $child حذف شد" else "اتصال گوشی $child حذف شد") { app.call { it.deleteDevice(device.id) }; load(); app.refresh() }
                }) { Text("بله، حذف کن", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(close) { Text("نه، بماند") } },
        )
    }
}

private fun syncLine(d: ChildDetail): String {
    val where = if (d.isTv) d.name else "گوشی ${d.name}"
    return when {
        d.devices.isEmpty() -> if (d.isTv) "هنوز وصل نیست" else "هنوز گوشی‌ای وصل نیست"
        d.devices.all { it.policyApplied } -> "همگام با $where"
        else -> "در راه $where…"
    }
}

@Composable
private fun AdjustButton(text: String, bg: Color, fg: Color, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Text(
        text, color = fg, style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.ExtraBold),
        textAlign = TextAlign.Center, maxLines = 1,
        modifier = modifier.height(56.dp).clip(RoundedCornerShape(18.dp)).background(bg)
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 16.dp),
    )
}

@Composable
private fun DeviceCard(dev: DeviceSummary, labels: Map<String, String>, thing: String, onUnpair: (() -> Unit)?, onNewPin: () -> Unit) {
    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(dev.model.ifBlank { thing }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (dev.online) Chip("آنلاین", Palette.GreenText, Palette.GreenSoft) else Chip("آفلاین", Palette.Sub, Palette.Ground)
            }
            val facts = buildList {
                add(Format.deviceMode(dev.mode))
                if (dev.battery in 0..100 && thing == "گوشی") add("باتری ${Fa.num(dev.battery)}٪")
                if (!dev.online) add("آخرین ارتباط: ${Format.ago(dev.lastSeen)}")
                if (dev.online && dev.foreground.isNotBlank()) add("الان: ${labels[dev.foreground] ?: dev.foreground.substringAfterLast('.')}")
            }
            Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (dev.mode != "full") {
                Text("در حالت سبک، می‌شود ابرک را حذف یا متوقف کرد؛ در آن صورت هشدار می‌گیرید.", style = MaterialTheme.typography.bodyMedium, color = Palette.OrangeText)
            }
            if (!dev.permissionsOk) {
                Text("یکی از دسترسی‌های ابرک روی این $thing خاموش است؛ قوانین کامل اجرا نمی‌شوند.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            Text(
                if (dev.policyApplied) "آخرین تغییرها روی $thing اعمال شده" else "آخرین تغییرها هنوز به $thing نرسیده",
                style = MaterialTheme.typography.bodyMedium, color = if (dev.policyApplied) Palette.GreenText else Palette.OrangeText,
            )
            Row {
                TextButton(onNewPin) { Text("رمز جدید حالت والدین") }
                if (onUnpair != null) TextButton(onUnpair) { Text("حذف اتصال", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** A new parent-mode PIN for a phone or TV, for when it was forgotten. */
@Composable
private fun NewPinDialog(thing: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("رمز جدید حالت والدین") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "این رمز جای رمز فعلی «حالت والدین» ابرک روی $thing را می‌گیرد. اگر $thing خاموش است، وقتی روشن و وصل شود اعمال می‌شود.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DigitsField(pin, { pin = it; error = null }, "رمز ۴ تا ۸ رقمی", 8, Modifier.fillMaxWidth())
                DigitsField(pin2, { pin2 = it; error = null }, "تکرار رمز", 8, Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            TextButton({
                when {
                    pin.length < 4 -> error = "رمز حداقل ۴ رقم باشد"
                    pin != pin2 -> error = "دو رمز یکی نیستند"
                    else -> onSave(pin)
                }
            }) { Text("ذخیره") }
        },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
}

@Composable
private fun PairingDialog(code: PairingCode, tv: Boolean, onDone: () -> Unit) {
    var left by remember { mutableStateOf(Format.minutesUntil(code.expires)) }
    LaunchedEffect(code) {
        while (true) {
            left = Format.minutesUntil(code.expires)
            delay(15_000)
        }
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("کد اتصال") },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // No grouping space: in right-to-left text two digit groups would swap places.
                Text(Fa.digits(code.code), style = MaterialTheme.typography.displayLarge.copy(letterSpacing = 6.sp), textAlign = TextAlign.Center)
                Text(
                    if (left > 0) "این کد را در ابرک، روی ${if (tv) "تلویزیون" else "گوشی فرزندتان"} وارد کنید. تا ${Fa.num(left)} دقیقه‌ی دیگر معتبر است."
                    else "این کد منقضی شده است. کد تازه بگیرید.",
                    style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                )
            }
        },
        confirmButton = { TextButton(onDone) { Text("بستن") } },
    )
}

@Composable
private fun EditChildDialog(d: ChildDetail, onDismiss: () -> Unit, onSave: (String, Int) -> Unit) {
    var name by remember { mutableStateOf(d.name) }
    var year by remember { mutableStateOf(Fa.toLatinDigits(Format.birthYearToInput(d.birthYear))) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ویرایش") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it.take(30) }, label = { Text("نام") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                DigitsField(year, { year = it }, "سال تولد شمسی", 4, Modifier.fillMaxWidth())
                Text("ظاهر ابرک برای زیر ۱۲ سال کودکانه و برای بزرگ‌ترها ساده‌تر است.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                if (error == null && by != null) onSave(name.trim(), by)
            }) { Text("ذخیره") }
        },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
}

@Composable
private fun CustomAdjustDialog(onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    var minutes by remember { mutableStateOf(45) }
    var add by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تغییر وقت امروز") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("اضافه کن", add) { add = true }
                    Pill("کم کن", !add) { add = false }
                }
                MinuteStepper(minutes, { minutes = it }, step = 5, min = 5, max = 480)
                Text("فقط برای امروز است؛ فردا همان وقت همیشگی برقرار است.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton({ onApply(if (add) minutes else -minutes) }) { Text("اعمال") } },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
}

/**
 * "Where is it now?": asks the phone for one fresh position and shows the
 * last one with its age and accuracy; "show on map" hands it to whatever map
 * app is installed (Neshan, Balad, Google Maps…).
 */
@Composable
private fun LocationCard(app: ParentApp, d: ChildDetail) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val actions = rememberActions()
    val loc = d.devices.mapNotNull { it.location }.maxByOrNull { it.checked }
    var askedAt by remember { mutableStateOf<java.time.Instant?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val answered = askedAt?.let { a -> loc?.let { Format.parseTime(it.checked) }?.let { !it.isBefore(a.minusSeconds(5)) } } == true
    val waiting = askedAt != null && !answered
    LaunchedEffect(askedAt) {
        val a = askedAt ?: return@LaunchedEffect
        delay(50_000)
        if (askedAt == a) {
            askedAt = null
            note = "گوشی جواب نداد؛ شاید خاموش است یا اینترنت ندارد."
        }
    }
    LaunchedEffect(answered) { if (answered) askedAt = null }

    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("کجاست؟", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold))
            if (loc != null && loc.hasFix) {
                val acc = loc.accuracyM.toInt().coerceAtLeast(1)
                Text(
                    "آخرین موقعیت: ${Format.ago(loc.at)} · دقت حدود ${Fa.num(acc)} متر",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (!waiting) {
                Text("هنوز موقعیتی گرفته نشده.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val err = when (loc?.error) {
                "permission" -> "ابرک اجازه‌ی مکان ندارد. در حالت سبک باید روی گوشی، در تنظیمات ابرک، دسترسی مکان را «همیشه» بدهید."
                "off" -> "مکان‌یاب گوشی خاموش است."
                "nofix" -> "گوشی الان نتوانست موقعیتش را پیدا کند" + if (loc?.hasFix == true) "؛ موقعیت بالا مربوط به قبل است." else "."
                else -> null
            }
            if (!waiting) (err ?: note)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Palette.OrangeText) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton(
                    if (waiting) "در حال پیدا کردن…" else "الان کجاست؟",
                    {
                        note = null
                        actions.run {
                            val r = try {
                                app.call { it.locate(d.id) }
                            } catch (e: ir.abrak.core.ApiException) {
                                // An older server doesn't know "locate" yet.
                                if (e.code != 404) throw e
                                note = "سرور هنوز به‌روز نشده؛ اول در تنظیمات، بخش سرور، آن را به‌روز کنید."
                                return@run
                            }
                            if (!r.online) note = "گوشی الان وصل نیست؛ وقتی وصل شد دوباره بزنید."
                            else askedAt = java.time.Instant.now()
                        }
                    },
                    Modifier.weight(1f), enabled = !waiting && !actions.busy,
                )
                if (loc != null && loc.hasFix) SoftButton("روی نقشه", {
                    val label = android.net.Uri.encode(d.name)
                    val geo = android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("geo:${loc.lat},${loc.lon}?q=${loc.lat},${loc.lon}($label)"),
                    )
                    val web = android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://www.google.com/maps/search/?api=1&query=${loc.lat},${loc.lon}"),
                    )
                    runCatching { ctx.startActivity(geo) }.onFailure { runCatching { ctx.startActivity(web) } }
                }, Modifier.weight(1f))
            }
        }
    }
}

/** "۲۱:۴۵" for a unix-ms time, in this phone's time zone. */
private fun untilText(ms: Long): String {
    val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
    return Fa.digits("%02d:%02d".format(t.hour, t.minute))
}

/** Minutes left until midnight (at least 15, at most 12 hours). */
private fun minutesUntilMidnight(): Int {
    val now = java.time.ZonedDateTime.now()
    val end = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
    return java.time.Duration.between(now, end).toMinutes().toInt().coerceIn(15, 720)
}

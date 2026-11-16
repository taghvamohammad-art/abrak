package ir.abrak.parent.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.Alert
import ir.abrak.core.ServerVersion
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.AlertDialog
import ir.abrak.core.ParentInfo
import ir.abrak.core.InviteCode
import ir.abrak.core.DayUsageEntry
import ir.abrak.core.Fa
import ir.abrak.parent.Format
import ir.abrak.parent.LiveService
import ir.abrak.parent.Notifier
import ir.abrak.parent.ParentApp
import ir.abrak.parent.ParentState
import ir.abrak.parent.R
import ir.abrak.ui.CardBox
import ir.abrak.ui.Chip
import ir.abrak.ui.Palette
import ir.abrak.ui.UsageBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlinx.coroutines.launch

// ---- گزارش ----

@Composable
fun HistoryScreen(app: ParentApp, id: String) {
    val details by app.details.collectAsStateWithLifecycle()
    var days by remember { mutableStateOf<List<DayUsageEntry>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        try {
            days = app.call { it.usage(id) }
            if (!app.details.value.containsKey(id)) app.loadChild(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    val list = days
    if (list == null) {
        if (failed) Banner("گزارش دریافت نشد. اتصال را بررسی کنید.", Palette.OrangeSoft, Palette.OrangeText) else Loading()
        return
    }
    val labels = details[id]?.let { appLabels(it) }.orEmpty()
    val byDate = list.associateBy { it.date }
    val today = LocalDate.now()
    val week = (6 downTo 0).map { today.minusDays(it.toLong()) }
    val weekUsed = week.map { byDate[it.toString()]?.usedMin ?: 0 }

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            CardBox(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("۷ روز گذشته", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "میانگین روزانه: ${Fa.duration(weekUsed.sum() / 7)}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val max = (weekUsed.maxOrNull() ?: 0).coerceAtLeast(60)
                    Row(Modifier.fillMaxWidth().height(150.dp), verticalAlignment = Alignment.Bottom) {
                        week.forEachIndexed { i, date ->
                            val entry = byDate[date.toString()]
                            val over = entry != null && entry.limitMin > 0 && entry.usedMin >= entry.limitMin
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    Modifier.width(20.dp).height((110f * weekUsed[i] / max).coerceAtLeast(4f).dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (weekUsed[i] == 0) Palette.Ground else if (over) Palette.Orange else Palette.Green),
                                )
                                Text(
                                    Format.weekDays.first { it.first == date.dayOfWeek.value % 7 }.second,
                                    style = if (date == today) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall,
                                    color = if (date == today) Palette.Ink else Palette.Sub,
                                )
                            }
                        }
                    }
                    Text("نارنجی یعنی کل وقت آن روز مصرف شده.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (list.isEmpty()) item {
            Text("هنوز استفاده‌ای ثبت نشده.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(list.take(30), key = { it.date }) { day ->
            CardBox(Modifier.fillMaxWidth(), radius = 22.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val over = day.limitMin > 0 && day.usedMin >= day.limitMin
                    UsageBar(
                        Format.day(day.date),
                        if (day.limitMin > 0) "${Fa.duration(day.usedMin)} از ${Fa.duration(day.limitMin)}" else Fa.duration(day.usedMin),
                        if (day.limitMin > 0) day.usedMin / day.limitMin.toFloat() else 0f,
                        if (over) Palette.Orange else Palette.Green, if (over) Palette.OrangeSoft else Palette.GreenSoft,
                    )
                    val top = day.apps.entries.filter { it.value > 0 }.sortedByDescending { it.value }.take(3)
                    if (top.isNotEmpty()) {
                        Text(
                            top.joinToString(" · ") { "${labels[it.key] ?: it.key.substringAfterLast('.')} ${Fa.num(it.value)} دقیقه" },
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

// ---- هشدارها ----

@Composable
fun AlertsScreen(app: ParentApp, state: ParentState, back: () -> Unit) {
    val actions = rememberActions()
    var alerts by remember { mutableStateOf<List<Alert>?>(null) }
    var failed by remember { mutableStateOf(false) }
    suspend fun load() {
        try {
            val list = app.call { it.alerts() }
            alerts = list
            failed = false
            // Seen here: no notification for these later.
            app.store.seenAlerts = list.filter { !it.acked }.map { it.id }.toSet()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    LaunchedEffect(Unit) {
        load()
        app.events.collect { if (it.type == "alert") load() }
    }
    val names = state.overview?.children?.associate { it.id to it.name }.orEmpty()
    val list = alerts
    Column(Modifier.fillMaxSize()) {
        TopBar("هشدارها", back) {
            if (list != null && list.any { !it.acked }) {
                TextButton({
                    actions.run("همه دیده شد") {
                        for (a in list.filter { !it.acked }) app.call { it.ackAlert(a.id) }
                        load()
                        app.refresh()
                    }
                }, enabled = !actions.busy) { Text("همه را دیدم", color = Palette.Indigo) }
            }
        }
        when {
            list == null && failed -> Banner("هشدارها دریافت نشد. اتصال را بررسی کنید.", Palette.OrangeSoft, Palette.OrangeText)
            list == null -> Loading()
            list.isEmpty() -> Text(
                "هشداری نیست. اگر ابرک دست‌کاری بشه یا گوشی از دسترس خارج بشه، این‌جا می‌بینید.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(list, key = { it.id }) { a ->
                    val serious = Format.alertSerious(a.type) && !a.acked
                    CardBox(Modifier.fillMaxWidth(), color = if (serious) Palette.Cream else MaterialTheme.colorScheme.surface, radius = 22.dp) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(Format.alertTitle(a.type), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                if (!a.acked) Chip("تازه", Palette.OrangeText, Palette.OrangeSoft)
                            }
                            if (a.detail.isNotBlank()) Text(a.detail, style = MaterialTheme.typography.bodyLarge)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    listOfNotNull(names[a.childId], Format.ago(a.created)).joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                                )
                                if (!a.acked) {
                                    TextButton({ actions.run { app.call { it.ackAlert(a.id) }; load(); app.refresh() } }, enabled = !actions.busy) {
                                        Text("دیدم", color = Palette.Indigo)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---- تنظیمات ----

@Composable
fun SettingsScreen(app: ParentApp, state: ParentState) {
    val ctx = LocalContext.current
    val actions = rememberActions()
    var updateNote by remember { mutableStateOf<String?>(null) }
    // Re-read on every recomposition trigger below (coming back from system settings).
    var notifOk by remember { mutableStateOf(Notifier.allowed(ctx)) }
    LaunchedEffect(state) { notifOk = Notifier.allowed(ctx) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("تنظیمات", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 12.dp))
        var myName by remember { mutableStateOf(app.store.parentName) }
        var renaming by remember { mutableStateOf(false) }
        val renameActions = rememberActions()

        CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(state.overview?.family?.name?.ifBlank { null } ?: "خانواده", style = MaterialTheme.typography.titleLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "والد: ${myName.ifBlank { "بدون نام" }}", style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton({ renaming = true }) { Text("ویرایش نام", color = Palette.Indigo) }
                }
                Text(
                    if (state.offline) "اتصال به سرور: قطع" else "اتصال به سرور: برقرار",
                    style = MaterialTheme.typography.bodyMedium, color = if (state.offline) Palette.OrangeText else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (renaming) RenameDialog(myName, onDismiss = { renaming = false }) { name ->
            renaming = false
            renameActions.run("نام شما عوض شد") {
                app.call { it.renameMe(name) }
                app.store.parentName = name
                myName = name
                app.refresh()
            }
        }

        FamilyCards(app, state)

        if (state.overview?.owner == true) ServerCard(app)

        CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("اعلان‌ها", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (notifOk) "پیام‌ها، درخواست وقت و هشدارها را وقتی اپ بسته است هم خبر می‌دهیم."
                    else "اعلان‌های کودک‌بان خاموش است؛ درخواست وقت و هشدارها را فقط وقتی اپ باز است می‌بینید.",
                    style = MaterialTheme.typography.bodyMedium, color = if (notifOk) MaterialTheme.colorScheme.onSurfaceVariant else Palette.OrangeText,
                )
                var instant by remember { mutableStateOf(app.store.instant) }
                SwitchRow(
                    "اعلان فوری",
                    if (instant) "کودک‌بان در پس‌زمینه وصل می‌ماند و پیام‌ها چند ثانیه‌ای می‌رسند."
                    else "خاموش: بررسی حدوداً هر ۱۵ دقیقه، با مصرف باتری کمتر.",
                    instant,
                ) { on ->
                    instant = on
                    app.store.instant = on
                    if (on) LiveService.start(ctx) else LiveService.stop(ctx)
                }
                if (instant) SoftButton("پنهان کردن اعلان «اتصال همیشگی»", {
                    ctx.startActivity(Notifier.hideLiveIntent(ctx))
                }, Modifier.fillMaxWidth())
                SoftButton(if (notifOk) "تنظیمات اعلان" else "روشن کردن اعلان‌ها", {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }, Modifier.fillMaxWidth())
            }
        }

        CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("به‌روزرسانی", style = MaterialTheme.typography.titleLarge)
                Text("نسخه‌ی نصب‌شده: ${Fa.digits(app.versionName())}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val rel = state.update
                if (rel == null) {
                    SoftButton(if (actions.busy) "در حال بررسی…" else "بررسی نسخه‌ی جدید", {
                        updateNote = null
                        actions.run {
                            val found = app.checkUpdate(force = true)
                            if (found == null) updateNote = "نسخه‌ی تازه‌ای پیدا نشد."
                        }
                    }, Modifier.fillMaxWidth(), enabled = !actions.busy)
                } else {
                    Text("نسخه‌ی ${Fa.digits(rel.versionName)} آماده است." + if (rel.notes.isBlank()) "" else "\n${rel.notes}", style = MaterialTheme.typography.bodyLarge)
                    PrimaryButton(if (actions.busy) "در حال دریافت…" else "دریافت و نصب", {
                        updateNote = null
                        actions.run {
                            val dl = app.updater.download(rel)
                            val kb = Fa.num((dl.bytes / 1024).toInt().coerceAtLeast(1))
                            updateNote = if (dl.viaPatch) "فقط تغییرها دریافت شد ($kb کیلوبایت). نصب را تأیید کنید." else "فایل کامل دریافت شد ($kb کیلوبایت). نصب را تأیید کنید."
                            withContext(Dispatchers.IO) { app.updater.install(dl.file) }
                        }
                    }, Modifier.fillMaxWidth(), enabled = !actions.busy, color = Palette.Violet)
                }
                updateNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }

        KidAppUpdates(app, state)
    }
}

/**
 * ابرک on the children's phones: installed version per phone and, when a
 * newer one is published, a button that tells that phone to update now.
 */
@Composable
private fun KidAppUpdates(app: ParentApp, state: ParentState) {
    val phones = state.overview?.children.orEmpty().flatMap { c -> c.devices.map { c to it } }
    if (phones.isEmpty()) return
    val actions = rememberActions()
    var latest by remember { mutableStateOf<ir.abrak.core.UpdateRelease?>(null) }
    var checked by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        latest = runCatching { app.updater.latest("ir.abrak.kid") }.getOrNull()
        checked = true
    }
    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("ابرک روی گوشی‌ها و تلویزیون", style = MaterialTheme.typography.titleLarge)
            val next = latest
            for ((child, dev) in phones) {
                val installed = if (dev.appVersion > 0) "نسخه‌ی ${Fa.digits("0.1.${dev.appVersion}")}" else "نسخه‌ی نامشخص"
                val behind = next != null && next.versionCode > dev.appVersion
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (child.kind == "tv") child.name else "گوشی ${child.name}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        installed + when {
                            !checked -> ""
                            next == null -> ""
                            behind -> " · نسخه‌ی ${Fa.digits(next.versionName)} آماده است"
                            else -> " · به‌روز است"
                        },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (behind) PrimaryButton(if (actions.busy) "در حال فرستادن…" else "به‌روزرسانی ابرک", {
                        note = null
                        actions.run {
                            val r = app.call { it.updateDevice(dev.id) }
                            val what = if (child.kind == "tv") child.name else "گوشی ${child.name}"
                            note = if (r.online) "$what شروع به به‌روزرسانی کرد. چند دقیقه بعد نسخه‌ی تازه اینجا دیده می‌شود."
                            else "$what الان وصل نیست؛ به محض اینکه به اینترنت وصل شود، خودش به‌روز می‌شود."
                        }
                    }, Modifier.fillMaxWidth(), enabled = !actions.busy, color = Palette.Violet)
                }
            }
            if (checked && next == null) Text("فهرست نسخه‌ها دریافت نشد؛ کمی بعد دوباره سر بزنید.", style = MaterialTheme.typography.bodyMedium, color = Palette.OrangeText)
            note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

// ---- والدین و خانواده‌ها ----

@Composable
private fun FamilyCards(app: ParentApp, state: ParentState) {
    val actions = rememberActions()
    val o = state.overview ?: return
    var code by remember { mutableStateOf<Pair<Boolean, InviteCode>?>(null) } // (newFamily, code)
    var remove by remember { mutableStateOf<ParentInfo?>(null) }
    // In-app call to the other parent (the microphone is asked for once).
    var callTo by remember { mutableStateOf<ParentInfo?>(null) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val messenger = LocalMessenger.current
    val callScope = androidx.compose.runtime.rememberCoroutineScope()
    fun place(p: ParentInfo) {
        callScope.launch { app.callParent(p.id, p.name)?.let { messenger.show(it) } }
    }
    val mic = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { ok ->
        val p = callTo
        callTo = null
        if (ok && p != null) place(p) else if (!ok) messenger.show("برای تماس، اجازه‌ی میکروفون لازم است")
    }
    LaunchedEffect(callTo) {
        val p = callTo ?: return@LaunchedEffect
        if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            callTo = null
            place(p)
        } else {
            mic.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("والدین", style = MaterialTheme.typography.titleLarge)
            for (p in o.parents) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Avatar(p.name, Palette.VioletSoft, Palette.Violet, size = 36)
                    Text(p.name + if (p.id == o.me) " (این گوشی)" else "", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (p.id != o.me) {
                        SquareButton(R.drawable.ic_phone, "تماس با ${p.name}", { callTo = p }, size = 40, radius = 14, iconSize = 18)
                        TextButton({ remove = p }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            Text(
                "والد دیگر (مثلاً مادر) کودک‌بان را روی گوشی خودش نصب می‌کند و کد دعوت را وارد می‌کند. همه‌ی بچه‌ها، قوانین و پیام‌ها مشترک می‌شوند.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SoftButton("دعوت والد دیگر", {
                actions.run { code = false to app.call { it.invite(newFamily = false) } }
            }, Modifier.fillMaxWidth(), enabled = !actions.busy)
        }
    }

    if (o.owner) {
        CardBox(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("خانواده‌ی دیگر روی این سرور", style = MaterialTheme.typography.titleLarge)
                Text(
                    "برای یک نفر دیگر با بچه‌های خودش. خانواده‌ی جدید کاملاً جداست: نه آن‌ها بچه‌ها و پیام‌های شما را می‌بینند، نه شما مال آن‌ها را. این گزینه را فقط شما، صاحب سرور، دارید.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SoftButton("ساختن کد خانواده‌ی جدید", {
                    actions.run { code = true to app.call { it.invite(newFamily = true) } }
                }, Modifier.fillMaxWidth(), enabled = !actions.busy)
            }
        }
    }

    code?.let { (newFamily, c) ->
        AlertDialog(
            onDismissRequest = { code = null },
            title = { Text(if (newFamily) "کد خانواده‌ی جدید" else "کد دعوت والد") },
            text = {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        Fa.digits(c.code), style = MaterialTheme.typography.displayLarge.copy(fontSize = 40.sp, letterSpacing = 4.sp),
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        (if (newFamily) "کودک‌بان را روی گوشی آن شخص نصب کنید. در صفحه‌ی اول اسم خودش و اسم خانواده‌اش را بنویسد و این کد را وارد کند. بعد خودش بچه‌اش را اضافه می‌کند و ابرک را روی گوشی بچه وصل می‌کند."
                        else "کودک‌بان را روی گوشی والد دیگر نصب کنید و در صفحه‌ی اول، اسمش و این کد را وارد کنید.") +
                            "\nکد ۲۴ ساعت و فقط یک بار اعتبار دارد.",
                        style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    )
                }
            },
            confirmButton = { TextButton({ code = null }) { Text("بستن") } },
        )
    }
    remove?.let { p ->
        AlertDialog(
            onDismissRequest = { remove = null },
            title = { Text("حذف ${p.name}؟") },
            text = { Text("کودک‌بانِ گوشی ${p.name} از این خانواده بیرون می‌رود و دیگر به بچه‌ها دسترسی ندارد. برای برگشتن، کد دعوت تازه لازم است.") },
            confirmButton = {
                TextButton({
                    remove = null
                    actions.run("${p.name} حذف شد") { app.call { it.deleteParent(p.id) }; app.refresh() }
                }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ remove = null }) { Text("انصراف") } },
        )
    }
}

// ---- سرور (فقط صاحب سرور) ----

@Composable
private fun ServerCard(app: ParentApp) {
    val actions = rememberActions()
    var info by remember { mutableStateOf<ServerVersion?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { info = app.call { it.serverVersion() } } }

    CardBox(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("سرور", style = MaterialTheme.typography.titleLarge)
            val v = info
            Text(
                if (v == null) "در حال دریافت…" else "نسخه‌ی سرور: ${Fa.digits(v.version)}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when {
                v == null -> {}
                !v.canUpdate -> Text(
                    "این سرور هنوز آپدیت از داخل برنامه را ندارد. یک بار ایمیج جدید سرور را دستی روی میکروتیک نصب کنید.",
                    style = MaterialTheme.typography.bodyMedium, color = Palette.OrangeText,
                )
                v.available != null -> {
                    val next = v.available!!
                    Text(
                        "نسخه‌ی ${Fa.digits(next.versionName)} آماده است." + if (next.notes.isBlank()) "" else "\n${next.notes}",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    PrimaryButton(
                        if (actions.busy) "در حال به‌روزرسانی…" else "به‌روزرسانی سرور", { confirm = true },
                        Modifier.fillMaxWidth(), enabled = !actions.busy, color = Palette.Violet,
                    )
                }
                else -> SoftButton(if (actions.busy) "در حال بررسی…" else "بررسی نسخه‌ی جدید سرور", {
                    note = null
                    actions.run {
                        val nv = app.call { it.serverVersion(check = true) }
                        info = nv
                        if (nv.available == null) note = "سرور به‌روز است."
                    }
                }, Modifier.fillMaxWidth(), enabled = !actions.busy)
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("به‌روزرسانی سرور؟") },
            text = { Text("سرور چند ثانیه قطع و دوباره وصل می‌شود؛ گوشی بچه‌ها در این مدت با قوانین فعلی کار می‌کنند. اگر نسخه‌ی جدید بالا نیاید، با یک بار ری‌استارت کانتینر به نسخه‌ی قبلی برمی‌گردد.") },
            confirmButton = {
                TextButton({
                    confirm = false
                    val target = info?.available?.versionCode ?: 0
                    note = null
                    actions.run {
                        app.call { it.updateServer() }
                        note = "سرور در حال راه‌اندازی دوباره است…"
                        // Wait for the new version to answer.
                        var done = false
                        repeat(30) {
                            if (done) return@repeat
                            kotlinx.coroutines.delay(3_000)
                            val nv = runCatching { app.call { it.serverVersion() } }.getOrNull()
                            if (nv != null && nv.versionCode >= target) {
                                info = nv
                                done = true
                            }
                        }
                        note = if (done) "سرور به نسخه‌ی ${Fa.digits(info?.version.orEmpty())} به‌روز شد." else "سرور هنوز با نسخه‌ی جدید جواب نداده. چند دقیقه بعد دوباره نگاه کنید؛ اگر قطع ماند، کانتینر را در میکروتیک یک بار stop و start کنید."
                        app.refresh()
                    }
                }) { Text("به‌روزرسانی") }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("انصراف") } },
        )
    }
}

/** Your own name, as the other parent and the children's call buttons see it. */
@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("نام شما") },
        text = {
            OutlinedTextField(
                name, { name = it.take(40) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("مثلاً بابا محمد") },
            )
        },
        confirmButton = { TextButton({ if (name.isNotBlank()) onSave(name.trim()) }) { Text("ذخیره") } },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
}

package ir.abrak.parent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.AppMode
import ir.abrak.core.AppRule
import ir.abrak.core.ChildDetail
import ir.abrak.core.Fa
import ir.abrak.parent.Format
import ir.abrak.parent.ParentApp
import ir.abrak.ui.CardBox
import ir.abrak.ui.Chip
import ir.abrak.ui.Palette
import kotlinx.coroutines.CancellationException

private data class AppEntry(val pkg: String, val label: String, val rule: AppRule?, val installed: Boolean, val usedToday: Int) {
    val mode: String get() = rule?.mode ?: AppMode.ALLOW
}

private fun entries(d: ChildDetail): List<AppEntry> {
    val rules = d.rules.apps.associateBy { it.pkg }
    val installed = d.installed.associateBy { it.pkg }
    return (installed.keys + rules.keys).map { pkg ->
        val label = installed[pkg]?.label?.ifBlank { null } ?: rules[pkg]?.label?.ifBlank { null } ?: pkg
        AppEntry(pkg, label, rules[pkg], pkg in installed, d.todayApps[pkg] ?: 0)
    }.sortedWith(compareByDescending<AppEntry> { it.installed }.thenBy { it.label.lowercase() })
}

/** Per-app rules (mockup 3). Each change is sent to the server right away. */
@Composable
fun AppsScreen(app: ParentApp, id: String, back: () -> Unit) {
    val actions = rememberActions()
    val details by app.details.collectAsStateWithLifecycle()
    var failed by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("all") }
    var query by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<AppEntry?>(null) }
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
    Column(Modifier.fillMaxSize()) {
        TopBar("قوانین اپ‌ها", back, d?.let { "${it.name} · ${Fa.num(it.installed.size)} اپ نصب‌شده" })
        if (d == null) {
            if (failed) Banner("اطلاعات دریافت نشد. اتصال را بررسی کنید.", Palette.OrangeSoft, Palette.OrangeText) else Loading()
            return@Column
        }
        val all = remember(d) { entries(d) }
        val q = query.trim()
        val shown = all.filter { e ->
            val modeOk = when (filter) {
                "allow" -> e.mode == AppMode.ALLOW || e.mode == AppMode.ALWAYS
                "limit" -> e.mode == AppMode.LIMIT
                "block" -> e.mode == AppMode.BLOCK
                else -> true
            }
            modeOk && (q.isEmpty() || e.label.contains(q, ignoreCase = true) || e.pkg.contains(q, ignoreCase = true))
        }

        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((key, label) in listOf("all" to "همه", "allow" to "مجاز", "limit" to "با سقف", "block" to "مسدود")) {
                Pill(label, filter == key) { filter = key }
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 96.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(bottom = 14.dp)) {
                    CardBox(Modifier.fillMaxWidth()) { Column {
                        SwitchRow("اپ جدید نیاز به تأیید داره", "هر نصب جدید اول برای شما فرستاده می‌شه.", d.rules.approveNewApps, !actions.busy) { on ->
                            actions.run(if (on) "اپ‌های جدید منتظر تأیید می‌مونن" else "اپ‌های جدید بدون تأیید باز می‌شن") {
                                app.call { it.putRules(id, d.rules.copy(approveNewApps = on)) }
                                app.loadChild(id)
                            }
                        }
                        HorizontalDivider(color = Palette.Ground)
                        SwitchRow(
                            "VPN مسدود", "هم اپ‌های VPN بسته می‌شوند و هم هیچ VPNی روشن نمی‌شود. خاموش: VPN آزاد است (مثلاً برای تلویزیون).",
                            d.rules.blockVpnApps, !actions.busy,
                        ) { on ->
                            actions.run(if (on) "VPN مسدود شد" else "VPN آزاد شد") {
                                app.call { it.putRules(id, d.rules.copy(blockVpnApps = on)) }
                                app.loadChild(id)
                            }
                        }
                    } }
                    if (all.size > 8) {
                        OutlinedTextField(query, { query = it.take(40) }, label = { Text("جست‌وجوی اپ") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    if (d.installed.isEmpty()) {
                        Text(
                            "فهرست اپ‌ها بعد از اتصال گوشی و اولین گزارش ابرک این‌جا می‌آید.",
                            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (shown.isEmpty()) {
                        Text("اپی با این شرط پیدا نشد.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            // One white card made of rows: round only the first and last corners.
            itemsIndexed(shown, key = { _, e -> e.pkg }) { i, e ->
                val r = 26.dp
                val shape = RoundedCornerShape(
                    topStart = if (i == 0) r else 0.dp, topEnd = if (i == 0) r else 0.dp,
                    bottomStart = if (i == shown.lastIndex) r else 0.dp, bottomEnd = if (i == shown.lastIndex) r else 0.dp,
                )
                Column(Modifier.clip(shape).background(MaterialTheme.colorScheme.surface)) {
                    if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Color(0xFFEEF0F4))
                    AppRow(e, Modifier.clickable(enabled = !actions.busy) { editing = e })
                }
            }
        }
    }

    val current = editing
    if (current != null && d != null) {
        AppRuleDialog(
            current, onDismiss = { editing = null },
            onUninstall = {
                editing = null
                actions.run("«${current.label}» از گوشی حذف می‌شود") {
                    app.call { it.uninstallApp(id, current.pkg) }
                    app.loadChild(id)
                }
            },
        ) { mode, limit ->
            editing = null
            val rule = AppRule(pkg = current.pkg, label = if (current.label == current.pkg) "" else current.label, mode = mode, limitMin = if (mode == AppMode.LIMIT) limit else 0)
            val rules = d.rules.copy(apps = d.rules.apps.filter { it.pkg != current.pkg } + rule)
            actions.run("«${current.label}»: ${Format.mode(mode)}") {
                app.call { it.putRules(id, rules) }
                app.loadChild(id)
            }
        }
    }
}

@Composable
private fun AppRow(e: AppEntry, modifier: Modifier) {
    val (bg, fg) = when (e.mode) {
        AppMode.LIMIT -> Palette.OrangeSoft to Palette.OrangeText
        AppMode.ALWAYS -> Palette.GreenSoft to Palette.GreenText
        AppMode.BLOCK -> Palette.Ground to Palette.Sub
        else -> Palette.VioletSoft to Palette.Violet
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(e.label, bg, fg)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(e.label, style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val what = when (e.mode) {
                AppMode.LIMIT -> "${Fa.duration(e.rule?.limitMin ?: 0)} در روز"
                AppMode.ALWAYS -> "از زمان روزانه کم نمی‌شه"
                AppMode.BLOCK -> "باز نمی‌شه"
                else -> "از زمان روزانه کم می‌شه"
            }
            val extra = when {
                !e.installed -> " · روی گوشی نیست"
                e.usedToday > 0 -> " · امروز ${Fa.duration(e.usedToday)}"
                else -> ""
            }
            Text(what + extra, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (e.mode == AppMode.BLOCK) Chip(Format.mode(e.mode), Color.White, Palette.Ink) else Chip(Format.mode(e.mode), fg, bg)
    }
}

@Composable
private fun AppRuleDialog(e: AppEntry, onDismiss: () -> Unit, onUninstall: () -> Unit, onSave: (String, Int) -> Unit) {
    var mode by remember { mutableStateOf(e.mode) }
    var confirmRemove by remember { mutableStateOf(false) }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("حذف از گوشی") },
            text = { Text("«${e.label}» از گوشی پاک می‌شود، با همه‌ی اطلاعاتش. مطمئنید؟") },
            confirmButton = { TextButton({ confirmRemove = false; onUninstall() }) { Text("حذف", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmRemove = false }) { Text("انصراف") } },
        )
        return
    }
    var limit by remember { mutableStateOf((e.rule?.limitMin ?: 0).takeIf { it > 0 } ?: 60) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(e.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(e.pkg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(Format.mode(AppMode.ALLOW), mode == AppMode.ALLOW) { mode = AppMode.ALLOW }
                    Pill(Format.mode(AppMode.LIMIT), mode == AppMode.LIMIT) { mode = AppMode.LIMIT }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(Format.mode(AppMode.ALWAYS), mode == AppMode.ALWAYS) { mode = AppMode.ALWAYS }
                    Pill(Format.mode(AppMode.BLOCK), mode == AppMode.BLOCK) { mode = AppMode.BLOCK }
                }
                Text(Format.modeHelp(mode), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (mode == AppMode.LIMIT) MinuteStepper(limit, { limit = it }, step = 15, min = 15, max = 720)
                if (!e.pkg.startsWith("ir.abrak.")) TextButton({ confirmRemove = true }) {
                    Text("حذف این برنامه از گوشی", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton({ onSave(mode, limit) }) { Text("ذخیره") } },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
}

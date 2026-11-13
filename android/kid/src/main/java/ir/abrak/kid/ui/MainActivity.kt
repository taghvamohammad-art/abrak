package ir.abrak.kid.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import ir.abrak.kid.R
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.ApiException
import ir.abrak.core.Fa
import ir.abrak.kid.KidApp
import ir.abrak.kid.KidState
import ir.abrak.kid.admin.Admin
import ir.abrak.kid.service.GuardService
import ir.abrak.ui.AbrakLook
import ir.abrak.ui.AbrakTheme
import ir.abrak.ui.CardBox
import ir.abrak.ui.Palette
import ir.abrak.ui.TimeRing
import kotlinx.coroutines.launch
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** Chat with the parents, opened from the home page or a message notification. */
    private var chatOpen by mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_CHAT, false)) chatOpen = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GuardService.start(this)
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        val app = KidApp.get(this)
        if (intent.getBooleanExtra(EXTRA_CHAT, false)) chatOpen = true
        setContent {
            val state by app.state.collectAsStateWithLifecycle()
            val sunny = lookFor(state) == AbrakLook.KID
            AbrakTheme(if (sunny) AbrakLook.SUNNY else lookFor(state)) {
                Backdrop(sunny) {
                    BackHandler(enabled = chatOpen) { chatOpen = false }
                    when {
                        !state.paired -> SetupScreen(state)
                        chatOpen -> ChatScreen(lookFor(state) == AbrakLook.KID, state.policy?.rules?.contacts.orEmpty()) { chatOpen = false }
                        !state.usageAccess -> PermissionScreen()
                        else -> HomeScreen(state)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = KidApp.get(this)
        app.scope.launch { app.tick() }
    }

    @Composable
    private fun PermissionScreen() {
        val app = KidApp.get(this)
        Column(
            Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("یک قدم دیگه", style = MaterialTheme.typography.headlineMedium)
            Text(
                "برای شمردن زمان استفاده، ابرک به «دسترسی به استفاده» نیاز دارد. در صفحه بعد «ابرک» را پیدا و روشن کنید.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button({ startActivity(app.tracker.settingsIntent()) }, Modifier.fillMaxWidth().height(56.dp)) {
                Text("باز کردن تنظیمات دسترسی")
            }
            val pm = getSystemService(PowerManager::class.java)
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                OutlinedButton({
                    @Suppress("BatteryLife")
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                }, Modifier.fillMaxWidth().height(52.dp)) { Text("اجازه کار در پس‌زمینه") }
            }
            Text(
                "روی گوشی‌های سامسونگ و شیائومی، ابرک را از «برنامه‌های در حال خواب» خارج کنید تا خاموش نشود.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    @Composable
    private fun SetupScreen(state: KidState) {
        val app = KidApp.get(this)
        val scope = rememberCoroutineScope()
        var code by remember { mutableStateOf("") }
        var pin by remember { mutableStateOf("") }
        var pin2 by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }

        Column(
            Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("سلام! من ابرکم", style = MaterialTheme.typography.headlineMedium)
            Text(
                "این مرحله را پدر یا مادر انجام می‌دهد. در اپ «کودک‌بان» روی «اتصال گوشی» بزنید و کد ۶ رقمی را این‌جا وارد کنید.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            CardBox(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.ownerMode) {
                        Text("حالت کامل فعال است", style = MaterialTheme.typography.titleMedium, color = Palette.Mint)
                        Text("ابرک مدیر دستگاه است و قابل حذف یا دور زدن نیست.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text("حالت سبک", style = MaterialTheme.typography.titleMedium, color = Palette.Peach)
                        Text(
                            "برای حالت کامل (پیشنهادی) بعد از ریست کارخانه با QR نصب کنید، یا با کامپیوتر این دستور را اجرا کنید:",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(Admin.ADB_COMMAND, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            OutlinedTextField(
                code, { code = Fa.toLatinDigits(it).filter(Char::isDigit).take(6) },
                label = { Text("کد اتصال") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
            OutlinedTextField(
                pin, { pin = Fa.toLatinDigits(it).filter(Char::isDigit).take(8) },
                label = { Text("رمز والدین (۴ تا ۸ رقم)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
            OutlinedTextField(
                pin2, { pin2 = Fa.toLatinDigits(it).filter(Char::isDigit).take(8) },
                label = { Text("تکرار رمز") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            )
            error?.let { Text(it, color = Palette.Peach, style = MaterialTheme.typography.bodyMedium) }
            Button(
                onClick = {
                    error = when {
                        code.length != 6 -> "کد اتصال ۶ رقمی است"
                        pin.length < 4 -> "رمز حداقل ۴ رقم باشد"
                        pin != pin2 -> "دو رمز یکی نیستند"
                        else -> null
                    }
                    if (error != null) return@Button
                    busy = true
                    scope.launch {
                        try {
                            app.pair(code, pin)
                        } catch (e: ApiException) {
                            error = if (e.code == 400) "کد نادرست است یا منقضی شده" else "خطای سرور (${e.code})"
                        } catch (e: Exception) {
                            error = "اتصال به سرور ممکن نشد. اینترنت را بررسی کنید."
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text(if (busy) "در حال اتصال…" else "اتصال") }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun HomeScreen(state: KidState) {
        val app = KidApp.get(this)
        val d = state.decision
        val policy = state.policy
        var askTime by remember { mutableStateOf(false) }
        var askPin by remember { mutableStateOf(false) }
        var parentMode by remember { mutableStateOf(false) }

        val sub = MaterialTheme.colorScheme.onSurfaceVariant
        val sunny = lookFor(state) == AbrakLook.KID
        if (sunny) {
            val messages by app.messages.collectAsStateWithLifecycle()
            SunnyHome(
                state, d, d?.let { statusLine(it) }, unread = messages.count { it.from == "parent" && !it.read },
                onParentMode = { askPin = true }, onChat = { chatOpen = true }, onAskTime = { askTime = true },
            )
        } else Column(Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = 26.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // Long press: parent mode (PIN).
                Column(Modifier.weight(1f).combinedClickable(onClick = {}, onLongClick = { askPin = true }), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("سلام ${policy?.childName.orEmpty()}", style = MaterialTheme.typography.bodyMedium, color = sub)
                    Text("امروزت این‌شکلیه", style = MaterialTheme.typography.headlineMedium.copy(fontSize = 22.sp))
                }
                Row(
                    Modifier.clip(RoundedCornerShape(99.dp)).border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(99.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(if (state.online) Palette.Mint else sub))
                    Text(if (state.online) "متصل" else "آفلاین", style = MaterialTheme.typography.labelSmall, color = sub)
                }
            }

            if (d != null) {
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TimeRing(d.remainingMin, d.limitMin, size = 250.dp, stroke = 14.dp, locked = d.lockReason != null, dark = true, dotted = true) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(Fa.clock(d.remainingMin), style = MaterialTheme.typography.displayLarge.copy(fontSize = 56.sp, lineHeight = 62.sp))
                            Text("ساعت مونده", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.sp), color = sub)
                        }
                    }
                    Text(statusLine(d), style = MaterialTheme.typography.bodyMedium, color = sub, textAlign = TextAlign.Center)
                }

                AppCards(state, d)
            }
            Spacer(Modifier.weight(1f))

            val messages by app.messages.collectAsStateWithLifecycle()
            val unread = messages.count { it.from == "parent" && !it.read }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(18.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)).clickable { chatOpen = true },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    Icon(painterResource(R.drawable.ic_chat), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onBackground)
                    Text("پیام به بابا و مامان", style = MaterialTheme.typography.labelLarge)
                    if (unread > 0) {
                        Text(
                            Fa.num(unread), color = Color.White, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.clip(CircleShape).background(Palette.Orange).padding(horizontal = 7.dp, vertical = 1.dp),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.primary)
                        .clickable { askTime = true },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    Icon(painterResource(R.drawable.ic_timer), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimary)
                    Text(
                        "درخواست وقت بیشتر", color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.ExtraBold),
                    )
                }
                Text(
                    "درخواست برای بابا و مامان فرستاده می‌شه", style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                    color = sub, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        if (askTime) RequestTimeDialog { askTime = false }
        if (askPin) PinDialog(onDismiss = { askPin = false }) { ok -> askPin = false; parentMode = ok }
        if (parentMode) ParentModeDialog(app) { parentMode = false }
    }

    /** "اپ‌هات" from the mockup: apps with their own cap, then always-allowed ones ("آزاد"). */
    @Composable
    private fun AppCards(state: KidState, d: ir.abrak.kid.enforce.Decision) {
        val rules = state.policy?.rules?.apps.orEmpty()
        val installed = state.appLabels.keys
        val limited = rules.filter { it.mode == ir.abrak.core.AppMode.LIMIT && it.pkg in installed }
        val free = rules.filter { it.mode == ir.abrak.core.AppMode.ALWAYS && it.pkg in installed }
        val cards = (limited + free).take(6)
        if (cards.isEmpty()) return
        val colors = listOf(Palette.Peach, Palette.Lilac, Color(0xFF9FB0FF))
        val track = Color.White.copy(alpha = 0.09f)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("اپ‌هات", style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (row in cards.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (r in row) {
                        val i = cards.indexOf(r)
                        val always = r.mode == ir.abrak.core.AppMode.ALWAYS
                        val color = if (always) Palette.Mint else colors[i % colors.size]
                        val left = d.perAppRemaining[r.pkg] ?: r.limitMin
                        CardBox(Modifier.weight(1f), radius = 20.dp) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        state.appLabels[r.pkg] ?: r.label.ifBlank { r.pkg }, style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                    )
                                    Text(if (always) "آزاد" else "${Fa.num(left)} د", style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = color)
                                }
                                val fraction = if (always) 1f else if (r.limitMin > 0) left / r.limitMin.toFloat() else 0f
                                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(if (always) Palette.Mint.copy(alpha = 0.16f) else track)) {
                                    if (!always) Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).clip(RoundedCornerShape(99.dp)).background(color))
                                }
                            }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    private fun statusLine(d: ir.abrak.kid.enforce.Decision): String = when (d.lockReason) {
        ir.abrak.kid.enforce.LockReason.FULL -> "گوشی قفل کامل است"
        ir.abrak.kid.enforce.LockReason.SLEEP -> "وقت خوابه"
        ir.abrak.kid.enforce.LockReason.LOCKED -> "گوشی فعلاً قفل است"
        ir.abrak.kid.enforce.LockReason.SCHEDULE -> "الان زمان ${d.scheduleName ?: "استراحت"} است"
        ir.abrak.kid.enforce.LockReason.TIME_UP -> "وقت امروز تمام شده"
        null -> "از ${Fa.duration(d.limitMin)} امروز · درسی‌ها حساب نمی‌شن"
    }

    companion object {
        const val EXTRA_CHAT = "chat"

        fun lookFor(state: KidState): AbrakLook {
            val by = state.policy?.birthYear ?: 0
            val age = if (by > 0) LocalDate.now().year - by else 99
            return if (age in 1..11) AbrakLook.KID else AbrakLook.TEEN
        }
    }
}

@Composable
fun RequestTimeDialog(onDone: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val app = KidApp.get(ctx)
    val scope = rememberCoroutineScope()
    var minutes by remember { mutableStateOf(30) }
    var reason by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("چقدر وقت می‌خوای؟") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in listOf(15, 30, 60)) {
                        FilterChip(minutes == m, { minutes = m }, label = { Text("${Fa.num(m)} دقیقه") })
                    }
                }
                OutlinedTextField(reason, { reason = it.take(200) }, label = { Text("برای چی؟ (اختیاری)") }, modifier = Modifier.fillMaxWidth())
                msg?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    msg = try {
                        app.requestTime(minutes, reason)
                        onDone()
                        null
                    } catch (e: ApiException) {
                        if (e.code == 400) "یک درخواست قبلی هنوز جواب نگرفته" else "ارسال نشد"
                    } catch (e: Exception) {
                        "اتصال برقرار نیست"
                    }
                    busy = false
                }
            }) { Text("بفرست") }
        },
        dismissButton = { TextButton(onDone) { Text("بی‌خیال") } },
    )
}

@Composable
fun PinDialog(onDismiss: () -> Unit, onResult: (Boolean) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val app = KidApp.get(ctx)
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("رمز والدین") },
        text = {
            OutlinedTextField(
                pin, { pin = Fa.toLatinDigits(it).filter(Char::isDigit).take(8); wrong = false },
                singleLine = true, isError = wrong, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                supportingText = { if (wrong) Text("رمز اشتباه است") },
            )
        },
        confirmButton = {
            TextButton({
                if (app.store.checkPin(pin)) onResult(true) else {
                    wrong = true
                    app.reportAlert("tamper", "رمز والدین روی گوشی اشتباه وارد شد")
                }
            }) { Text("ورود") }
        },
        dismissButton = { TextButton(onDismiss) { Text("انصراف") } },
    )
}

/** "نصب فایل APK": opens installing from files for 15 minutes, then closes by itself. */
@Composable
private fun InstallWindowRow(app: KidApp) {
    var until by remember { mutableStateOf(app.store.installUntil) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(until) {
        while (true) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(15_000)
        }
    }
    val open = now < until
    fun set(v: Long) {
        until = v
        now = System.currentTimeMillis()
        app.store.installUntil = v
        app.admin.syncInstallWindow()
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("نصب فایل APK")
                Text(
                    if (open) "باز است تا ${Fa.num(((until - now + 59_999) / 60_000).toInt())} دقیقه‌ی دیگر" else "بسته است",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (open) TextButton({ set(0) }) { Text("ببند") }
            else TextButton({ set(System.currentTimeMillis() + 15 * 60_000L) }) { Text("۱۵ دقیقه باز کن") }
        }
        if (open) {
            Text(
                "اگر اندروید پرسید، به همان برنامه (مثلاً تلگرام یا فایل‌ها) اجازه‌ی «نصب برنامه‌های ناشناس» بدهید. اپ تازه تا تأیید شما در کودک‌بان بسته می‌ماند.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun ParentModeDialog(app: KidApp, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var maintenance by remember { mutableStateOf(app.store.maintenance) }
    var confirmRelease by remember { mutableStateOf(false) }
    var updateMsg by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("حالت والدین") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("گزینه‌های توسعه‌دهنده (ADB)", Modifier.weight(1f))
                    Switch(maintenance, {
                        maintenance = it
                        app.store.maintenance = it
                        app.admin.applyHardening()
                    })
                }
                InstallWindowRow(app)
                OutlinedButton({ scope.launch { app.refreshPolicy(); app.heartbeat() } }, Modifier.fillMaxWidth()) { Text("همگام‌سازی الان") }
                OutlinedButton({
                    updateMsg = "در حال بررسی…"
                    scope.launch {
                        updateMsg = try {
                            val rel = app.updater.check()
                            if (rel == null) "نسخه‌ی جدیدی نیست (${Fa.num(app.versionCode())})"
                            else {
                                val dl = app.updater.download(rel)
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.updater.install(dl.file) }
                                "نسخه‌ی ${Fa.digits(rel.versionName)} در حال نصب است…"
                            }
                        } catch (e: Exception) {
                            "به‌روزرسانی نشد؛ اینترنت را بررسی کنید."
                        }
                    }
                }, Modifier.fillMaxWidth()) { Text("به‌روزرسانی ابرک") }
                updateMsg?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                OutlinedButton({ confirmRelease = true }, Modifier.fillMaxWidth()) { Text("آزاد کردن گوشی و حذف ابرک") }
                if (confirmRelease) {
                    Text("همه محدودیت‌ها برداشته می‌شود و ابرک قابل حذف می‌شود. مطمئنید؟", color = Palette.Peach)
                    Button({
                        app.enforcer.releaseAll()
                        app.admin.release(emptySet())
                        app.store.clearPairing()
                        onDone()
                    }, Modifier.fillMaxWidth()) { Text("بله، آزاد کن") }
                }
            }
        },
        confirmButton = { TextButton(onDone) { Text("بستن") } },
    )
}

/** Kid look: the daytime candy sky; teen look: the plain dark background. */
@Composable
private fun Backdrop(sunny: Boolean, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val inner: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), content = content)
    }
    if (sunny) SunnySky(inner)
    else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), content = inner)
}

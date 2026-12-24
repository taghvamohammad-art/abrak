package ir.abrak.parent.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import ir.abrak.core.ChildSummary
import ir.abrak.parent.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.ApiException
import ir.abrak.core.ServerConfig
import ir.abrak.parent.Notifier
import ir.abrak.parent.ParentApp
import ir.abrak.parent.ParentState
import ir.abrak.ui.AbrakLook
import ir.abrak.ui.AbrakTheme
import ir.abrak.ui.CardBox
import ir.abrak.ui.Mascot
import ir.abrak.ui.Palette
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data class Child(val id: String) : Screen
    data class Rules(val id: String) : Screen
    data class Apps(val id: String) : Screen
    data class History(val id: String) : Screen
    data class Chat(val id: String) : Screen
    data class UsbInstall(val id: String) : Screen
    data class TvApkInstall(val id: String) : Screen
    data object Alerts : Screen
    data object Settings : Screen
}

class MainActivity : ComponentActivity() {
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** Child whose chat a tapped message notification asked for. */
    private var openChat by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(Notifier.EXTRA_CHAT)?.let { openChat = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra(Notifier.EXTRA_CHAT)?.let { openChat = it }
        val app = ParentApp.get(this)
        setContent {
            val state by app.state.collectAsStateWithLifecycle()
            val messenger = remember { Messenger() }
            AbrakTheme(AbrakLook.PARENT) {
                CompositionLocalProvider(LocalMessenger provides messenger) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
                        if (state.registered) {
                            LaunchedEffect(Unit) { askNotifications() }
                            Navigator(app, state, openChat) { openChat = null }
                        } else {
                            SetupScreen(app, state)
                        }
                        MessageBar(messenger, Modifier.align(Alignment.BottomCenter))
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ParentApp.get(this).onForeground()
    }

    override fun onStop() {
        ParentApp.get(this).onBackground()
        super.onStop()
    }

    /** Requests and alerts are useless if they can't be shown; ask once the family exists. */
    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/**
 * Four tabs from the mockup (خانه، گزارش، قوانین، تنظیمات) plus screens pushed
 * on top of them (one child, its app rules, alerts).
 */
@Composable
private fun Navigator(app: ParentApp, state: ParentState, chatRequest: String?, onChatShown: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val stack = remember { mutableStateListOf<Screen>() }
    val go: (Screen) -> Unit = { s ->
        when (s) {
            Screen.Home -> { stack.clear(); tab = 0 }
            is Screen.History -> { picked = s.id; stack.clear(); tab = 1 }
            is Screen.Rules -> { picked = s.id; stack.clear(); tab = 2 }
            Screen.Settings -> { stack.clear(); tab = 3 }
            else -> stack.add(s)
        }
    }
    val back: () -> Unit = { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) else tab = 0 }
    BackHandler(enabled = stack.isNotEmpty() || tab != 0, onBack = back)
    LaunchedEffect(chatRequest) {
        val id = chatRequest ?: return@LaunchedEffect
        if ((stack.lastOrNull() as? Screen.Chat)?.id != id) stack.add(Screen.Chat(id))
        onChatShown()
    }

    val top = stack.lastOrNull()
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (top) {
                is Screen.Child -> key(top.id) { ChildScreen(app, top.id, go, back) }
                is Screen.Apps -> key(top.id) { AppsScreen(app, top.id, back) }
                is Screen.Chat -> key(top.id) { ChatScreen(app, top.id, back) }
                is Screen.UsbInstall -> key(top.id) { UsbInstallScreen(app, top.id, back) }
                is Screen.TvApkInstall -> key(top.id) { TvApkInstallScreen(app, top.id, back) }
                Screen.Alerts -> AlertsScreen(app, state, back)
                else -> when (tab) {
                    0 -> HomeScreen(app, state, go)
                    1 -> ChildTab("گزارش", state, picked, { picked = it }) { c -> HistoryScreen(app, c.id) }
                    2 -> ChildTab("قوانین", state, picked, { picked = it }) { c -> RulesScreen(app, c.id, go) }
                    else -> SettingsScreen(app, state)
                }
            }
        }
        if (top == null) BottomBar(tab) { tab = it }
    }
}

@Composable
private fun BottomBar(tab: Int, onTab: (Int) -> Unit) {
    val tabs = listOf("خانه" to R.drawable.ic_home, "گزارش" to R.drawable.ic_chart, "قوانین" to R.drawable.ic_grid, "تنظیمات" to R.drawable.ic_gear)
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp, top = 6.dp).height(68.dp)
            .clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { i, (label, icon) ->
            val on = i == tab
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable { onTab(i) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(
                    Modifier.size(44.dp, 30.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Palette.Ink else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) { Icon(painterResource(icon), null, Modifier.size(if (on) 18.dp else 20.dp), tint = if (on) Color.White else Palette.Sub) }
                Text(label, style = if (on) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall, color = if (on) Palette.Ink else Palette.Sub)
            }
        }
    }
}

/** A tab that works on one child: shows a picker when the family has several. */
@Composable
private fun ChildTab(title: String, state: ParentState, picked: String?, onPick: (String) -> Unit, content: @Composable (ChildSummary) -> Unit) {
    val children = state.overview?.children.orEmpty()
    val current = children.firstOrNull { it.id == picked } ?: children.firstOrNull()
    Column(Modifier.fillMaxSize()) {
        TopBar(title)
        if (children.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in children) Pill(c.name, c.id == current?.id) { onPick(c.id) }
            }
        }
        when {
            current != null -> key(current.id) { content(current) }
            state.overview == null -> Loading()
            else -> Text(
                "اول از صفحه‌ی خانه یک فرزند اضافه کنید.", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp),
            )
        }
    }
}

@Composable
private fun SetupScreen(app: ParentApp, state: ParentState) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var family by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Mascot(Modifier.align(Alignment.CenterHorizontally), sleeping = false)
        Text("به کودک‌بان خوش آمدید", style = MaterialTheme.typography.headlineMedium)
        Text(
            "با این اپ زمان استفاده، اپ‌ها و اینترنت گوشی فرزندتان را از راه دور مدیریت می‌کنید. برای شروع، کد راه‌اندازی سرور را وارد کنید.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.revoked) {
            Banner("سرور دیگر این گوشی را نمی‌شناسد. با کد راه‌اندازی تازه دوباره ثبت‌نام کنید.", Palette.OrangeSoft, Palette.OrangeText)
        }

        OutlinedTextField(name, { name = it.take(40) }, label = { Text("نام شما") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(family, { family = it.take(40) }, label = { Text("نام خانواده (اختیاری)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        DigitsField(code, { code = it }, "کد راه‌اندازی یا کد دعوت (۸ رقم)", 8, Modifier.fillMaxWidth())
        Text(
            "اولین نفر: کد راه‌اندازی از لاگ سرور. بقیه: کد دعوتی که از کودک‌بانِ یک والد دیگر (تنظیمات ← والدین) گرفته‌اید. هر کد یک بار کار می‌کند.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text(
            if (manual) "پیدا کردن خودکار سرور" else "وارد کردن دستی نشانی سرور",
            color = Palette.Indigo, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.clickable { manual = !manual }.padding(vertical = 6.dp),
        )
        if (manual) {
            CardBox(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "فقط وقتی لازم است که فایل discovery هنوز منتشر نشده باشد. پین را از لاگ سرور بردارید.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(url, { url = it.trim() }, label = { Text("نشانی، مثل https://1.2.3.4:8443") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pin, { pin = it.trim() }, label = { Text("پین گواهی (sha256/…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        PrimaryButton(
            if (busy) "در حال اتصال…" else "شروع", enabled = !busy, modifier = Modifier.fillMaxWidth(),
            onClick = {
                error = when {
                    name.isBlank() -> "نام خود را وارد کنید"
                    code.length != 8 -> "کد ۸ رقم است"
                    manual && !url.startsWith("https://") -> "نشانی سرور باید با https:// شروع شود"
                    manual && !pin.startsWith("sha256/") -> "پین باید با sha256/ شروع شود"
                    else -> null
                }
                if (error != null) return@PrimaryButton
                busy = true
                scope.launch {
                    try {
                        val server = if (manual) ServerConfig(url.trimEnd('/'), pin) else null
                        app.register(code, name.trim(), family.trim(), server)
                    } catch (e: ApiException) {
                        error = if (e.code == 400) "کد نادرست است، منقضی شده یا قبلاً استفاده شده" else "خطای سرور (${e.code})"
                    } catch (e: Exception) {
                        error = if (manual) "اتصال به این سرور ممکن نشد. نشانی، پین و اینترنت را بررسی کنید."
                        else "سرور پیدا نشد. اینترنت را بررسی کنید یا نشانی را دستی وارد کنید."
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
}

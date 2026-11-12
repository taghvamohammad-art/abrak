package ir.abrak.kid.ui

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.kid.KidApp
import ir.abrak.kid.enforce.LockReason
import ir.abrak.kid.enforce.pinsPhone
import ir.abrak.core.Fa
import ir.abrak.ui.AbrakLook
import ir.abrak.ui.AbrakTheme
import ir.abrak.ui.Mascot
import ir.abrak.ui.Palette
import kotlinx.coroutines.launch

/**
 * The full-lock screen. In full mode the phone is pinned here (lock task):
 * no home, recents, notifications or other apps; only the chat with the
 * parents and calls to the numbers they allowed. It is also the home app
 * while the full lock lasts, so a restart comes straight back here.
 * Leaves by itself once the parent lifts the lock (or with the parent PIN).
 */
class KioskActivity : ComponentActivity() {
    private val app get() = KidApp.get(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {} // nowhere to go
        })
        setContent {
            val state by app.state.collectAsStateWithLifecycle()
            val reason = state.decision?.lockReason
            val active = reason.pinsPhone || (state.decision == null && state.policy?.rules?.fullLock == true)
            LaunchedEffect(active) { if (!active && state.decision != null) leave() }
            val kid = MainActivity.lookFor(state) == AbrakLook.KID
            val name = state.policy?.childName.orEmpty()
            val contacts = state.policy?.rules?.contacts.orEmpty()
            if (reason == LockReason.SLEEP) {
                // Bedtime looks the same for every age: the sleepy night sky.
                AbrakTheme(AbrakLook.KID) { Bedtime(name, state.decision?.scheduleEnd, contacts) }
            } else {
                AbrakTheme(if (kid) AbrakLook.KID else AbrakLook.TEEN) { Content(kid, name, contacts) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        app.scope.launch { app.tick() }
        pin()
    }

    /** Pins only when the device owner allows it; otherwise Android would ask the child. */
    private fun pin() {
        if (!app.admin.canPin) return
        if (!app.state.value.decision?.lockReason.pinsPhone && app.store.policy?.rules?.fullLock != true) return
        runCatching { startLockTask() }.onFailure { Log.w("AbrakKiosk", "startLockTask: ${it.message}") }
    }

    private fun leave() {
        runCatching { stopLockTask() }
        finish()
    }

    /**
     * "وقت خوابه!" with the sleeping cloud from the mockup. No chat at night;
     * only calls to the parents' numbers. Long press on the title: parent PIN.
     */
    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Bedtime(name: String, end: String?, contacts: List<ir.abrak.core.Contact>) {
        var askPin by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(Palette.Sky)) {
            NightSky()
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(start = 24.dp, end = 24.dp, bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.weight(0.9f))
                Mascot(sleeping = true)
                Spacer(Modifier.height(18.dp))
                Text(
                    "وقت خوابه!", style = MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp, lineHeight = 44.sp),
                    color = Color.White, textAlign = TextAlign.Center,
                    modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { askPin = true }),
                )
                Spacer(Modifier.height(10.dp))
                // "07:00" -> " ساعت ۷", "06:30" -> " ساعت ۶:۳۰"
                val morning = end?.takeIf { it.length == 5 }?.let { e ->
                    val h = e.substring(0, 2).toIntOrNull() ?: return@let ""
                    val m = e.substring(3, 5)
                    " ساعت ${Fa.num(h)}" + if (m == "00") "" else ":${Fa.digits(m)}"
                } ?: ""
                Text(
                    "${name.ifBlank { "عزیزم" }}، ابرک هم رفت بخوابه. فردا$morning دوباره همدیگه رو می‌بینیم. شب بخیر!",
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 28.sp), color = Color(0xFFD5DBF5),
                    textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 290.dp),
                )
                Spacer(Modifier.weight(1f))
                CallButtons(contacts, kid = true)
            }
        }
        if (askPin) PinDialog(onDismiss = { askPin = false }) { ok ->
            askPin = false
            if (ok) {
                app.store.fullLockBypass = app.store.policy?.version ?: -1
                app.scope.launch { app.tick() }
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Content(kid: Boolean, name: String, contacts: List<ir.abrak.core.Contact>) {
        var askPin by remember { mutableStateOf(false) }
        Column(
            Modifier.fillMaxSize().background(if (kid) Palette.Sky else Palette.Night).safeDrawingPadding().imePadding()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (kid) Mascot(Modifier.size(88.dp, 64.dp), sleeping = true)
                // Long press: the parent's way out on the phone itself (PIN).
                Column(Modifier.weight(1f).combinedClickable(onClick = {}, onLongClick = { askPin = true })) {
                    Text("گوشی قفله", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                    Text(
                        "${name.ifBlank { "عزیزم" }}، الان فقط می‌تونی با بابا و مامان حرف بزنی.",
                        style = MaterialTheme.typography.bodyMedium, color = Color(0xFFD5DBF5),
                    )
                }
            }
            CallButtons(contacts, kid)
            ChatPanel(Modifier.weight(1f), kid)
        }
        if (askPin) PinDialog(onDismiss = { askPin = false }) { ok ->
            askPin = false
            if (ok) {
                // Lifted on this phone until the parent changes anything again.
                app.store.fullLockBypass = app.store.policy?.version ?: -1
                app.scope.launch { app.tick() }
            }
        }
    }
}

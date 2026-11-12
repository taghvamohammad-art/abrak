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
            val active = state.decision?.lockReason == LockReason.FULL ||
                (state.decision == null && state.policy?.rules?.fullLock == true)
            LaunchedEffect(active) { if (!active && state.decision != null) leave() }
            val kid = MainActivity.lookFor(state) == AbrakLook.KID
            AbrakTheme(if (kid) AbrakLook.KID else AbrakLook.TEEN) {
                Content(kid, state.policy?.childName.orEmpty(), state.policy?.rules?.contacts.orEmpty())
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
        if (app.state.value.decision?.lockReason != LockReason.FULL && app.store.policy?.rules?.fullLock != true) return
        runCatching { startLockTask() }.onFailure { Log.w("AbrakKiosk", "startLockTask: ${it.message}") }
    }

    private fun leave() {
        runCatching { stopLockTask() }
        finish()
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

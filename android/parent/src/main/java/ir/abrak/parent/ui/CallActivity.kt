package ir.abrak.parent.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.CallPhase
import ir.abrak.core.CallService
import ir.abrak.core.Calls
import ir.abrak.parent.ParentApp
import ir.abrak.parent.R
import ir.abrak.ui.AbrakLook
import ir.abrak.ui.AbrakTheme
import ir.abrak.ui.CallScreen
import kotlinx.coroutines.delay

/** The call page: over the lock screen, wakes the screen, closes itself after the call. */
class CallActivity : ComponentActivity() {
    /** Volume keys while it rings silence it, as with normal phone calls. */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == android.view.KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            if (Calls.state.value?.phase == CallPhase.RINGING_IN) {
                Calls.silenceRinging()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        val app = ParentApp.get(this)
        setContent {
            val s by Calls.state.collectAsStateWithLifecycle()
            val cur = s
            // Answering needs the microphone; Android asks once.
            val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                if (ok) Calls.accept() else Calls.decline()
            }
            BackHandler { /* stay: hang up with the red button */ }
            LaunchedEffect(cur?.phase) {
                when (cur?.phase) {
                    null -> finish()
                    CallPhase.RINGING_IN, CallPhase.RINGING_OUT -> {}
                    CallPhase.ENDED -> {
                        app.cancelCallNotification()
                        delay(2_000)
                        Calls.clear()
                        finish()
                    }
                    else -> {
                        app.cancelCallNotification()
                        CallService.start(this@CallActivity, CallActivity::class.java, R.drawable.ic_stat)
                    }
                }
            }
            if (cur != null) AbrakTheme(AbrakLook.PARENT) {
                CallScreen(
                    cur,
                    onAccept = {
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) Calls.accept()
                        else mic.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onDecline = { Calls.decline(); app.cancelCallNotification() },
                    onHangup = { Calls.hangup() },
                    onMute = { Calls.toggleMute() },
                    onSpeaker = { Calls.toggleSpeaker() },
                )
            }
        }
    }
}

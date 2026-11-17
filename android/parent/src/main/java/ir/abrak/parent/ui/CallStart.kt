package ir.abrak.parent.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import ir.abrak.parent.ParentApp
import kotlinx.coroutines.launch

/**
 * Returns a function that places an in-app call: it asks for the microphone
 * the first time, then runs [start] (which returns a note when the call
 * can't begin, shown as a message).
 */
@Composable
fun rememberCaller(app: ParentApp): (suspend () -> String?) -> Unit {
    val ctx = LocalContext.current
    val messenger = LocalMessenger.current
    val scope = rememberCoroutineScope()
    val pending = remember { Pending() }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val start = pending.start
        pending.start = null
        if (!ok) messenger.show("برای تماس، اجازه‌ی میکروفون لازم است")
        else if (start != null) scope.launch { start()?.let { messenger.show(it) } }
    }
    return { start ->
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            scope.launch { start()?.let { messenger.show(it) } }
        } else {
            pending.start = start
            mic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

/** The call waiting for the microphone answer (kept across recompositions). */
private class Pending {
    var start: (suspend () -> String?)? = null
}

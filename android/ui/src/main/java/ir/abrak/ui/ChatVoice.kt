package ir.abrak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import ir.abrak.core.VoicePlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A voice message in a chat bubble: round play/pause button, a bar of
 * "sound" ticks that fills while playing, and the length. Downloaded once
 * on first play, then kept in the cache.
 */
@Composable
fun ChatVoice(id: String, durationMs: Int, fetch: suspend () -> ByteArray, tint: Color, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by VoicePlayer.state.collectAsState()
    val mine = st.id == id
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(mine && st.playing) {
        while (mine && st.playing) {
            VoicePlayer.tick()
            delay(100)
        }
    }
    val total = if (mine && st.durationMs > 0) st.durationMs else durationMs
    val progress = if (mine && total > 0) st.positionMs.toFloat() / total else 0f

    Row(modifier.width(220.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(42.dp).clip(CircleShape).background(tint.copy(alpha = 0.18f)).clickable(enabled = !loading) {
                scope.launch {
                    failed = false
                    loading = true
                    try {
                        val f = VoicePlayer.file(ctx, id, fetch)
                        VoicePlayer.toggle(id, f)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed = true
                    } finally {
                        loading = false
                    }
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator(Modifier.size(20.dp), color = tint, strokeWidth = 2.dp)
                mine && st.playing -> Icon(painterResource(R.drawable.chat_pause), "مکث", Modifier.size(20.dp), tint = tint)
                else -> Icon(painterResource(R.drawable.chat_play), "پخش", Modifier.size(20.dp), tint = tint)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // "Waveform": fixed tick heights from the id, so each message looks its own.
            Row(Modifier.fillMaxWidth().height(24.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                val n = 26
                for (i in 0 until n) {
                    val h = 0.25f + ((id.hashCode() ushr (i % 24)) and 7) / 10f
                    val played = (i + 0.5f) / n <= progress
                    Box(
                        Modifier.weight(1f).fillMaxHeight(h.coerceAtMost(1f)).clip(RoundedCornerShape(2.dp))
                            .background(if (played) tint else tint.copy(alpha = 0.35f)),
                    )
                }
            }
            Text(
                if (failed) "پخش نشد" else clock(if (mine && st.positionMs > 0) st.positionMs else total),
                color = tint.copy(alpha = 0.75f), style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(start = 2.dp),
            )
        }
    }
}

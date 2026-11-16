package ir.abrak.ui

import android.os.SystemClock
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.abrak.core.CallPhase
import ir.abrak.core.CallState
import ir.abrak.core.Fa
import kotlinx.coroutines.delay

/**
 * Full-screen call page shared by both apps: the other person's initial in
 * a softly pulsing circle, their name, what's happening, and big round
 * buttons (answer / decline while it rings; mute, speaker, hang up after).
 */
@Composable
fun CallScreen(
    s: CallState,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onHangup: () -> Unit,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(s.phase) {
        while (s.phase == CallPhase.CONNECTED) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    val status = when (s.phase) {
        CallPhase.RINGING_OUT -> "در حال زنگ خوردن…"
        CallPhase.RINGING_IN -> "زنگ می‌زند…"
        CallPhase.CONNECTING -> "در حال وصل شدن…"
        CallPhase.CONNECTED -> {
            val sec = ((now - s.connectedAt) / 1000).coerceAtLeast(0)
            Fa.digits("%d:%02d".format(sec / 60, sec % 60))
        }
        CallPhase.ENDED -> when (s.endReason) {
            "decline" -> "تماس رد شد"
            "missed" -> "جواب نداد"
            "busy" -> "مشغول است"
            "taken" -> "روی گوشی دیگری جواب داده شد"
            "failed" -> "وصل نشد؛ اینترنت را بررسی کنید"
            "offline" -> "الان وصل نیست"
            else -> "تماس تمام شد"
        }
    }
    val pulse = rememberInfiniteTransition(label = "pulse")
    val ring by pulse.animateFloat(1f, 1.12f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "ring")
    val ringing = s.phase == CallPhase.RINGING_IN || s.phase == CallPhase.RINGING_OUT

    Box(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF1B1F4B), Color(0xFF3B2A86), Color(0xFF6A2C8C)))),
    ) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(0.6f))
            Box(
                Modifier.size(132.dp).scale(if (ringing) ring else 1f).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0xFF7CC6FF), Color(0xFFB59CFF)))),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    s.peer.trim().take(1).ifBlank { "؟" },
                    style = MaterialTheme.typography.headlineLarge.copy(fontSize = 56.sp, fontWeight = FontWeight.ExtraBold, color = Color.White),
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(s.peer, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, color = Color.White))
            Spacer(Modifier.height(8.dp))
            Text(status, style = MaterialTheme.typography.titleMedium.copy(color = Color(0xFFD9D2FF)))
            Spacer(Modifier.weight(1f))

            when (s.phase) {
                CallPhase.RINGING_IN -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    RoundAction(R.drawable.call_end, "رد", Color(0xFFE5484D), onDecline)
                    RoundAction(R.drawable.call_phone, "جواب", Color(0xFF22B573), onAccept)
                }
                CallPhase.ENDED -> {}
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        RoundAction(
                            if (s.muted) R.drawable.call_mic_off else R.drawable.call_mic, if (s.muted) "صدا بسته" else "میکروفون",
                            if (s.muted) Color.White.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.14f), onMute, small = true,
                        )
                        RoundAction(
                            R.drawable.call_speaker, "بلندگو",
                            if (s.speaker) Color.White.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.14f), onSpeaker, small = true,
                        )
                    }
                    RoundAction(R.drawable.call_end, "قطع", Color(0xFFE5484D), onHangup)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun RoundAction(icon: Int, label: String, bg: Color, onClick: () -> Unit, small: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.size(if (small) 64.dp else 76.dp).clip(CircleShape).background(bg).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), label, Modifier.size(if (small) 26.dp else 32.dp), tint = Color.White)
        }
        Text(label, style = MaterialTheme.typography.labelLarge.copy(color = Color.White))
    }
}

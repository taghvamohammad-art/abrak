package ir.abrak.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import ir.abrak.core.Fa
import ir.abrak.core.VoiceRecorder
import kotlinx.coroutines.delay

/** Colours of the composer, so each app keeps its own look. */
data class ComposerColors(
    val field: Color,
    val onField: Color,
    val hint: Color,
    val icon: Color,
    val button: Color,
    val onButton: Color,
)

/**
 * Message bar like Telegram's: one rounded field with a paper clip for photos
 * (gallery or camera) inside it, and a round button next to it — "send" while
 * there is text, a microphone (hold to record a voice message) when empty.
 *
 * Recording: hold the mic; let go to send; slide the finger off the button
 * to cancel. [micAllowed] is asked first; when it says no, [askMic] runs
 * (the app asks for the permission) and nothing is recorded this time.
 */
@Composable
fun ChatComposer(
    text: String,
    onText: (String) -> Unit,
    placeholder: String,
    busy: Boolean,
    colors: ComposerColors,
    onSend: () -> Unit,
    /** The paper clip's menu: label → action (photo, camera, video, file…). */
    attachments: List<Pair<String, () -> Unit>>,
    onVoice: (ByteArray, Int) -> Unit,
    micAllowed: () -> Boolean,
    askMic: () -> Unit,
    onNote: (String) -> Unit = {},
    /** Called (at most every few seconds) while typing: "در حال نوشتن…" for the other side. */
    onTyping: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var emojiOpen by remember { mutableStateOf(false) }
    var lastTyping by remember { mutableStateOf(0L) }
    val typed: (String) -> Unit = { t ->
        onText(t.take(500))
        val now = System.currentTimeMillis()
        if (t.isNotBlank() && now - lastTyping > 4_000) {
            lastTyping = now
            onTyping()
        }
    }
    Column(modifier.fillMaxWidth()) {
    ChatComposerRow(
        text, typed, placeholder, busy, colors, onSend, attachments, onVoice, micAllowed, askMic, onNote,
        emojiOpen, { emojiOpen = !emojiOpen },
    )
    if (emojiOpen) EmojiPanel(colors) { e -> typed(text + e) }
    }
}

/** Emojis to type with one tap (the keyboard's own are there too). */
private val EMOJIS = listOf(
    "😀", "😂", "🥰", "😍", "😘", "😊", "😉", "😎", "🤗", "🤔", "😴", "😢", "😭", "😡", "😮", "🥳",
    "👍", "👎", "👏", "🙏", "💪", "👋", "🤝", "✌️", "❤️", "💙", "💚", "💛", "💔", "⭐", "🔥", "🎉",
    "🎂", "🎁", "⚽", "🎮", "📚", "✏️", "🏠", "🚗", "🍕", "🍦", "🌙", "☀️", "🌧", "⏰", "✅", "❌",
)

@Composable
private fun EmojiPanel(colors: ComposerColors, onPick: (String) -> Unit) {
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        androidx.compose.foundation.lazy.grid.GridCells.Fixed(8),
        Modifier.fillMaxWidth().heightIn(max = 220.dp).padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp)).background(colors.field),
    ) {
        items(EMOJIS.size) { i ->
            Box(Modifier.size(44.dp).clickable { onPick(EMOJIS[i]) }, contentAlignment = Alignment.Center) {
                Text(EMOJIS[i], style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

@Composable
private fun ChatComposerRow(
    text: String,
    onText: (String) -> Unit,
    placeholder: String,
    busy: Boolean,
    colors: ComposerColors,
    onSend: () -> Unit,
    attachments: List<Pair<String, () -> Unit>>,
    onVoice: (ByteArray, Int) -> Unit,
    micAllowed: () -> Boolean,
    askMic: () -> Unit,
    onNote: (String) -> Unit,
    emojiOpen: Boolean,
    toggleEmoji: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val recorder = remember { VoiceRecorder(ctx.applicationContext) }
    var recording by remember { mutableStateOf(false) }
    var willCancel by remember { mutableStateOf(false) }
    var elapsed by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val sendVoice by rememberUpdatedState(onVoice)
    val note by rememberUpdatedState(onNote)
    DisposableEffect(Unit) { onDispose { recorder.cancel() } }
    LaunchedEffect(recording) {
        while (recording) {
            elapsed = recorder.elapsedMs()
            if (elapsed >= VoiceRecorder.MAX_MS) break
            delay(200)
        }
    }

    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The round button: send, or hold to record. First in the row, so in
        // right-to-left it sits on the right, under the thumb, like Telegram.
        val hasText = text.isNotBlank()
        val grow = if (recording) 1.25f else 1f
        Box(
            Modifier.size(52.dp).scale(grow).clip(CircleShape)
                .background(if (recording && willCancel) Color(0xFFE5484D) else colors.button)
                .then(
                    if (hasText) Modifier.clickable(enabled = !busy) { onSend() }
                    else Modifier.pointerInput(busy) {
                        if (busy) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            if (!micAllowed()) {
                                askMic()
                                return@awaitEachGesture
                            }
                            if (!recorder.start()) {
                                note("میکروفون باز نشد")
                                return@awaitEachGesture
                            }
                            recording = true
                            willCancel = false
                            elapsed = 0
                            var cancelled = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                willCancel = outside(c.position, size)
                                if (!c.pressed) {
                                    cancelled = willCancel
                                    break
                                }
                            }
                            recording = false
                            willCancel = false
                            if (cancelled) {
                                recorder.cancel()
                            } else {
                                val r = recorder.stop()
                                if (r == null) note("برای پیام صوتی، دکمه را نگه دارید و حرف بزنید")
                                else sendVoice(r.first, r.second)
                            }
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            when {
                busy && !recording -> Text("…", color = colors.onButton, style = MaterialTheme.typography.titleMedium)
                hasText -> Icon(painterResource(R.drawable.chat_send), "بفرست", Modifier.size(24.dp), tint = colors.onButton)
                else -> Icon(painterResource(R.drawable.call_mic), "پیام صوتی (نگه دارید)", Modifier.size(24.dp), tint = colors.onButton)
            }
        }
        // The field (or, while recording, the timer).
        Row(
            Modifier.weight(1f).defaultMinSize(minHeight = 52.dp).clip(RoundedCornerShape(26.dp)).background(colors.field)
                .padding(start = 18.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (recording) {
                val pulse by rememberInfiniteTransition(label = "rec").animateFloat(
                    1f, 0.25f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "dot",
                )
                Box(Modifier.size(10.dp).alpha(pulse).clip(CircleShape).background(Color(0xFFE5484D)))
                Spacer(Modifier.width(10.dp))
                Text(clock(elapsed), color = colors.onField, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(12.dp))
                Text(
                    if (willCancel) "رها کنید تا لغو شود" else "برای لغو، انگشت را بیرون ببرید",
                    color = if (willCancel) Color(0xFFE5484D) else colors.hint, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, modifier = Modifier.weight(1f),
                )
            } else {
                Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                    if (text.isEmpty()) Text(placeholder, color = colors.hint, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                    BasicTextField(
                        text, { onText(it) }, Modifier.fillMaxWidth().heightIn(max = 120.dp),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onField),
                        cursorBrush = SolidColor(colors.button), maxLines = 5,
                    )
                }
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable { toggleEmoji() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (emojiOpen) "⌨" else "☺", color = colors.icon, style = MaterialTheme.typography.titleLarge)
                }
                if (attachments.isNotEmpty()) Box {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).clickable(enabled = !busy) { menu = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.chat_attach), "فرستادن عکس", Modifier.size(24.dp), tint = colors.icon)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        for ((label, action) in attachments) {
                            DropdownMenuItem({ Text(label) }, { menu = false; action() })
                        }
                    }
                }
            }
        }

    }
}

/** The finger left the button by more than half its size. */
private fun outside(p: androidx.compose.ui.geometry.Offset, size: IntSize): Boolean {
    val mx = size.width * 0.5f
    val my = size.height * 0.5f
    return p.x < -mx || p.y < -my || p.x > size.width + mx || p.y > size.height + my
}

internal fun clock(ms: Int): String {
    val s = ms / 1000
    return Fa.digits("%d:%02d".format(java.util.Locale.ROOT, s / 60, s % 60))
}

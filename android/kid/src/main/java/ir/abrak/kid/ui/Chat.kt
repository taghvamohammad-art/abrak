package ir.abrak.kid.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.ChatMessage
import ir.abrak.core.Contact
import ir.abrak.core.Fa
import ir.abrak.core.Photos
import ir.abrak.kid.KidApp
import ir.abrak.kid.R
import ir.abrak.ui.ChatComposer
import ir.abrak.ui.ChatPhoto
import ir.abrak.ui.ChatVoice
import ir.abrak.ui.ComposerColors
import ir.abrak.ui.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.ZoneId

/** Quick replies so a young child can answer without typing. */
private val QUICK = listOf("بیا دنبالم", "رسیدم", "کارت دارم", "باشه 👍")

/**
 * The child's side of the chat with the parents. Used inside the full-lock
 * screen and as its own screen from the home page.
 */
@Composable
fun ChatPanel(modifier: Modifier = Modifier, kid: Boolean) {
    val app = KidApp.get(LocalContext.current)
    val messages by app.messages.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()

    DisposableEffect(Unit) {
        app.chatVisible = true
        onDispose { app.chatVisible = false }
    }
    LaunchedEffect(Unit) { app.loadMessages() }
    // Seen while on screen: mark parent messages read and jump to the newest.
    LaunchedEffect(messages.size, messages.lastOrNull()?.read) {
        if (messages.isNotEmpty()) list.animateScrollToItem(messages.lastIndex)
        app.markMessagesRead()
    }

    // Gallery picker (Android's own; nothing to install). The picture is
    // shrunk on the phone and sent with whatever is typed as its caption.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null || sending) return@rememberLauncherForActivityResult
        sending = true
        error = null
        scope.launch {
            try {
                val jpeg = Photos.shrink(app, uri)
                app.sendPhoto(jpeg, text.trim())
                text = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: ir.abrak.core.ApiException) {
                error = if (e.code == 400) "عکس نرفت (شاید خیلی بزرگه)" else "عکس نرفت"
            } catch (e: Exception) {
                error = "اینترنت وصل نیست، عکس نرفت"
            } finally {
                sending = false
            }
        }
    }

    var camera by remember { mutableStateOf(false) }
    fun sendJpeg(jpeg: ByteArray) {
        sending = true
        error = null
        scope.launch {
            try {
                app.sendPhoto(jpeg, text.trim())
                text = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: ir.abrak.core.ApiException) {
                error = if (e.code == 400) "عکس نرفت (شاید خیلی بزرگه)" else "عکس نرفت"
            } catch (e: Exception) {
                error = "اینترنت وصل نیست، عکس نرفت"
            } finally {
                sending = false
            }
        }
    }
    if (camera) CameraDialog(onClose = { camera = false }) { jpeg ->
        camera = false
        sendJpeg(jpeg)
    }

    fun send(t: String) {
        val body = t.trim()
        if (body.isEmpty() || sending) return
        sending = true
        error = null
        scope.launch {
            try {
                app.sendMessage(body)
                text = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: ir.abrak.core.ApiException) {
                error = if (e.code == 400) "پیام‌های قبلی هنوز خونده نشده" else "پیام نرفت"
            } catch (e: Exception) {
                error = "اینترنت وصل نیست، پیام نرفت"
            } finally {
                sending = false
            }
        }
    }

    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val bubbleMine = when {
        light -> Palette.Lemon
        kid -> Palette.Sun
        else -> Palette.Mint
    }
    val onMine = when {
        light -> Palette.Navy
        kid -> Palette.Sky
        else -> Palette.Night
    }
    val bubbleTheirs = when {
        light -> Palette.Grape
        kid -> Palette.SkyButton
        else -> MaterialTheme.colorScheme.surface
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (messages.isEmpty()) item {
                Text(
                    "هر چی بنویسی برای بابا و مامان فرستاده می‌شه.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                )
            }
            items(messages, key = { it.id }) { m -> Bubble(m, bubbleMine, onMine, bubbleTheirs, { app.photo(m.photo) }, { app.voice(m.voice) }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (q in QUICK) {
                Text(
                    q, color = Color.White, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(bubbleTheirs)
                        .clickable(enabled = !sending) { send(q) }.padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
        error?.let { Text(it, color = Palette.Peach, style = MaterialTheme.typography.bodyMedium) }
        val ctx = LocalContext.current
        val recordMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            error = if (ok) "حالا دکمه‌ی میکروفون رو نگه دار و حرف بزن" else "برای پیام صوتی، اجازه‌ی میکروفون لازمه"
        }
        ChatComposer(
            text = text, onText = { text = it },
            placeholder = "پیام به بابا و مامان",
            busy = sending,
            colors = ComposerColors(
                field = if (light) Color.White else MaterialTheme.colorScheme.surface,
                onField = MaterialTheme.colorScheme.onSurface,
                hint = MaterialTheme.colorScheme.onSurfaceVariant,
                icon = MaterialTheme.colorScheme.onSurfaceVariant,
                button = bubbleMine, onButton = onMine,
            ),
            onSend = { send(text) },
            onGallery = {
                runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    .onFailure { error = "الان نمی‌شه عکس انتخاب کرد" }
            },
            onCamera = { camera = true },
            onVoice = { bytes, ms ->
                sending = true
                error = null
                scope.launch {
                    try {
                        app.sendVoice(bytes, ms)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ir.abrak.core.ApiException) {
                        error = if (e.code == 400) "پیام صوتی نرفت (شاید خیلی طولانیه)" else "پیام صوتی نرفت"
                    } catch (e: Exception) {
                        error = "اینترنت وصل نیست، پیام صوتی نرفت"
                    } finally {
                        sending = false
                    }
                }
            },
            micAllowed = { ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED },
            askMic = { recordMic.launch(Manifest.permission.RECORD_AUDIO) },
            onNote = { error = it },
        )
    }
}

@Composable
private fun Bubble(m: ChatMessage, mine: Color, onMine: Color, theirs: Color, fetch: suspend () -> ByteArray, fetchVoice: suspend () -> ByteArray) {
    val fromMe = m.from == "child"
    // Layout is right-to-left: Start is the right edge, where my messages go.
    Box(Modifier.fillMaxWidth(), contentAlignment = if (fromMe) Alignment.CenterStart else Alignment.CenterEnd) {
        Column(
            Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(18.dp)).background(if (fromMe) mine else theirs)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (!fromMe && m.author.isNotBlank()) {
                Text(m.author, style = MaterialTheme.typography.labelMedium, color = Palette.Lilac)
            }
            if (m.photo.isNotEmpty()) ChatPhoto(m.photo, fetch, Modifier.padding(vertical = 4.dp))
            if (m.voice.isNotEmpty()) ChatVoice(m.voice, m.voiceMs, fetchVoice, if (fromMe) onMine else Color.White, Modifier.padding(vertical = 4.dp))
            if (m.text.isNotBlank()) Text(m.text, style = MaterialTheme.typography.bodyLarge, color = if (fromMe) onMine else Color.White)
            val meta = listOfNotNull(clock(m.created), if (fromMe && m.read) "دیده شد" else null).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.labelSmall, color = (if (fromMe) onMine else Color.White).copy(alpha = 0.7f))
            }
        }
    }
}

private fun clock(created: String): String? = runCatching {
    val t = OffsetDateTime.parse(created).atZoneSameInstant(ZoneId.systemDefault())
    Fa.digits("%02d:%02d".format(java.util.Locale.ROOT, t.hour, t.minute))
}.getOrNull()

/**
 * Call buttons: first an in-app call to each parent (works on Wi-Fi, without
 * phone credit), then the phone numbers the parent allowed.
 */
@Composable
fun CallButtons(contacts: List<Contact>, kid: Boolean) {
    val ctx = LocalContext.current
    val app = KidApp.get(ctx)
    val state by app.state.collectAsStateWithLifecycle()
    val parents = state.policy?.parents.orEmpty()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    if (contacts.isEmpty() && parents.isEmpty()) return
    note?.let {
        Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
    }
    // Two rows: in-app calls on top, phone calls below; buttons share the width.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (parents.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in parents) {
                val name = p.name.ifBlank { "بابا یا مامان" }
                CallChip("🎧 $name", Color.White, Color(0xFF22B573), Modifier.weight(1f)) {
                    note = null
                    scope.launch { note = app.callParent(p.id, name) }
                }
            }
        }
        if (contacts.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c in contacts) {
                CallChip(
                    "📞 ${c.name.ifBlank { Fa.digits(c.phone) }}",
                    if (kid) Palette.Sky else Palette.Night, if (kid) Palette.Moon else Palette.Mint, Modifier.weight(1f),
                ) { call(ctx, c.phone) }
            }
        }
    }
}

@Composable
private fun CallChip(text: String, fg: Color, bg: Color, modifier: Modifier, onClick: () -> Unit) {
    Text(
        text, color = fg, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier.clip(RoundedCornerShape(16.dp)).background(bg).clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
    )
}

/** Calls directly when allowed (granted by the device owner); otherwise opens the dialer with the number. */
fun call(ctx: Context, phone: String) {
    val uri = Uri.fromParts("tel", phone, null)
    val direct = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
    val intent = Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(intent) }
}

/** Full-screen chat reached from the home page. */
@Composable
fun ChatScreen(kid: Boolean, contacts: List<Contact>, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("بابا و مامان", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Text(
                "بازگشت", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onBack).padding(10.dp),
            )
        }
        CallButtons(contacts, kid)
        ChatPanel(Modifier.weight(1f), kid)
    }
}

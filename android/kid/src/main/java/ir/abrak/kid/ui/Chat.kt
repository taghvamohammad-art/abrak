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
import ir.abrak.ui.ChatColors
import ir.abrak.ui.ChatFiles
import ir.abrak.ui.ChatMessages
import ir.abrak.ui.ChatReplyBar
import ir.abrak.ui.ChatSearchBar
import ir.abrak.ui.chatRows
import ir.abrak.ui.rememberChatUiState
import ir.abrak.ui.typingText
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

/** A send that stopped before reaching the server, with the reason to show. */
private class NotSent(message: String) : Exception(message)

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
    val chat = rememberChatUiState()

    DisposableEffect(Unit) {
        app.chatVisible = true
        onDispose { app.chatVisible = false }
    }
    LaunchedEffect(Unit) { app.loadMessages() }
    LaunchedEffect(Unit) { app.typingEvents.collect { chat.showTyping(it) } }
    // Seen while on screen: mark parent messages read and jump to the newest.
    LaunchedEffect(messages.size, messages.lastOrNull()?.read) {
        chat.typing = null
        if (messages.isNotEmpty() && chat.query == null) list.animateScrollToItem(chatRows(messages) - 1)
        app.markMessagesRead()
    }

    /** Runs a send; [what] gets the message replied to and the caption. */
    fun sendWith(failText: String, what: suspend (replyTo: String?, caption: String) -> Unit) {
        if (sending) return
        val reply = chat.replyTo?.id
        val caption = text.trim()
        sending = true
        error = null
        scope.launch {
            try {
                what(reply, caption)
                text = ""
                chat.done()
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotSent) {
                error = e.message
            } catch (e: ir.abrak.core.ApiException) {
                error = if (e.code == 400) "$failText (شاید خیلی بزرگه یا پیام‌های قبلی هنوز خونده نشده)" else failText
            } catch (e: Exception) {
                error = "اینترنت وصل نیست، $failText"
            } finally {
                sending = false
            }
        }
    }

    // Gallery picker (Android's own; nothing to install). The picture is
    // shrunk on the phone and sent with whatever is typed as its caption.
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) sendWith("عکس نرفت") { reply, caption -> app.sendPhoto(Photos.shrink(app, uri), caption, reply) }
    }
    fun sendPicked(uri: Uri, fallback: String) = sendWith("فایل نرفت") { reply, caption ->
        val (f, why) = ChatFiles.read(ctx, uri, fallback)
        if (f == null) throw NotSent(why ?: "فایل نرفت")
        app.sendFile(f.bytes, f.name, f.mime, caption, reply)
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) sendPicked(uri, "video.mp4")
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) sendPicked(uri, "file")
    }

    var camera by remember { mutableStateOf(false) }
    if (camera) CameraDialog(onClose = { camera = false }) { jpeg ->
        camera = false
        sendWith("عکس نرفت") { reply, caption -> app.sendPhoto(jpeg, caption, reply) }
    }

    fun send(t: String) {
        val body = t.trim()
        if (body.isEmpty() || sending) return
        val editing = chat.editing
        if (editing != null) {
            sendWith("ویرایش نشد") { _, _ -> app.editMessage(editing.id, body) }
            return
        }
        sendWith("پیام نرفت") { reply, _ -> app.sendMessage(body, reply) }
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
    val colors = ChatColors(
        mine = bubbleMine, onMine = onMine, theirs = bubbleTheirs, onTheirs = Color.White,
        accent = if (light) Palette.Navy else Palette.Lemon,
        faint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    fun nameOf(m: ChatMessage) = if (m.from == "child") "خودت" else m.author.ifBlank { "بابا یا مامان" }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChatSearchBar(chat, colors)
        ChatMessages(
            messages = messages, state = chat, list = list, colors = colors,
            isMine = { it.from == "child" },
            authorLabel = { m -> if (m.from == "parent") m.author else null },
            displayName = ::nameOf,
            myKey = "child",
            fetchPhoto = { app.photo(it.photo) },
            fetchVoice = { app.voice(it.voice) },
            fetchFile = { app.file(it.file) },
            onReact = { m, e -> scope.launch { runCatching { app.react(m.id, e) }.onFailure { error = "واکنش نرفت" } } },
            onDelete = { m -> scope.launch { runCatching { app.deleteMessage(m.id) }.onFailure { error = "حذف نشد" } } },
            onEdit = { m -> text = m.text },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            empty = {
                Text(
                    "هر چی بنویسی برای بابا و مامان فرستاده می‌شه.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                )
            },
        )
        typingText(chat.typing)?.let { Text(it, color = colors.accent, style = MaterialTheme.typography.labelLarge) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "🔍", color = Color.White, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(bubbleTheirs)
                    .clickable { chat.query = if (chat.query == null) "" else null }.padding(horizontal = 14.dp, vertical = 9.dp),
            )
            for (q in QUICK) {
                Text(
                    q, color = Color.White, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(bubbleTheirs)
                        .clickable(enabled = !sending) { send(q) }.padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
        error?.let { Text(it, color = Palette.Peach, style = MaterialTheme.typography.bodyMedium) }
        val recordMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            error = if (ok) "حالا دکمه‌ی میکروفون رو نگه دار و حرف بزن" else "برای پیام صوتی، اجازه‌ی میکروفون لازمه"
        }
        ChatReplyBar(chat, ::nameOf, colors, onCancelEdit = { text = "" })
        ChatComposer(
            text = text, onText = { text = it },
            placeholder = if (chat.editing != null) "ویرایش پیام" else "پیام به بابا و مامان",
            busy = sending,
            colors = ComposerColors(
                field = if (light) Color.White else MaterialTheme.colorScheme.surface,
                onField = MaterialTheme.colorScheme.onSurface,
                hint = MaterialTheme.colorScheme.onSurfaceVariant,
                icon = MaterialTheme.colorScheme.onSurfaceVariant,
                button = bubbleMine, onButton = onMine,
            ),
            onSend = { send(text) },
            attachments = listOf(
                "📷  عکس با دوربین" to { camera = true },
                "🖼  عکس از گالری" to {
                    runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        .onFailure { error = "الان نمی‌شه عکس انتخاب کرد" }
                    Unit
                },
                "🎬  ویدیو از گالری" to {
                    runCatching { pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }
                        .onFailure { error = "الان نمی‌شه ویدیو انتخاب کرد" }
                    Unit
                },
                "📎  فایل" to {
                    runCatching { pickFile.launch(arrayOf("*/*")) }.onFailure { error = "الان نمی‌شه فایل انتخاب کرد" }
                    Unit
                },
            ),
            onVoice = { bytes, ms -> sendWith("پیام صوتی نرفت") { reply, _ -> app.sendVoice(bytes, ms, reply) } },
            micAllowed = { ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED },
            askMic = { recordMic.launch(Manifest.permission.RECORD_AUDIO) },
            onNote = { error = it },
            onTyping = { scope.launch { app.typing() } },
        )
    }
}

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

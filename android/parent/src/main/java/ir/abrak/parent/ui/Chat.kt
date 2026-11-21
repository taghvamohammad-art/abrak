package ir.abrak.parent.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.abrak.core.ChatMessage
import ir.abrak.core.Photos
import ir.abrak.parent.R
import ir.abrak.ui.ChatComposer
import ir.abrak.ui.ChatPhoto
import ir.abrak.ui.ChatVoice
import ir.abrak.ui.ComposerColors
import kotlinx.coroutines.launch
import ir.abrak.parent.Format
import ir.abrak.parent.Notifier
import ir.abrak.parent.ParentApp
import ir.abrak.ui.Palette
import kotlinx.coroutines.CancellationException

/** The parents' own chat uses this id in place of a child id (same screen, same endpoints). */
const val PARENTS_CHAT = "parents"

/**
 * Chat with one child — or, for [PARENTS_CHAT], between the parents.
 * Opening it marks the other side's messages read ("دیده شد").
 */
@Composable
fun ChatScreen(app: ParentApp, id: String, back: () -> Unit) {
    val actions = rememberActions()
    val details by app.details.collectAsStateWithLifecycle()
    val parentsChat = id == PARENTS_CHAT
    val me = app.state.value.overview?.me.orEmpty()
    val otherParents = app.state.value.overview?.parents.orEmpty().filter { it.id != me }
    fun isMine(m: ChatMessage) = if (parentsChat) m.parentId == me else m.from == "parent"
    var messages by remember { mutableStateOf<List<ChatMessage>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val list = rememberLazyListState()

    suspend fun load() {
        try {
            val m = app.call { it.messages(id) }
            messages = m
            failed = false
            if (m.any { !isMine(it) && !it.read }) {
                app.call { it.readMessages(id) }
                app.refresh()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    LaunchedEffect(id) {
        load()
        app.events.collect { ev -> if (ev.type == "message" && (ev.childId.isEmpty() || ev.childId == id)) load() }
    }
    DisposableEffect(id) {
        app.openChat = id
        Notifier.cancel(app, "msg-$id")
        onDispose { if (app.openChat == id) app.openChat = null }
    }
    // Gallery picker; the picture is shrunk here and sent with the typed caption.
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val caption = text.trim()
        actions.run {
            val jpeg = Photos.shrink(ctx, uri)
            app.call { it.sendPhoto(id, jpeg, caption) }
            text = ""
            load()
        }
    }
    // Camera: the phone's camera app saves into a private file, then it's sent like a gallery pick.
    val shotFile = remember { java.io.File(java.io.File(ctx.cacheDir, "camera").apply { mkdirs() }, "shot.jpg") }
    val shotUri = remember { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", shotFile) }
    val shoot = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (!ok) return@rememberLauncherForActivityResult
        val caption = text.trim()
        actions.run {
            val jpeg = Photos.shrink(ctx, shotUri)
            app.call { it.sendPhoto(id, jpeg, caption) }
            text = ""
            load()
        }
    }
    LaunchedEffect(messages?.size) { messages?.let { if (it.isNotEmpty()) list.animateScrollToItem(it.lastIndex) } }

    val name = if (parentsChat) otherParents.joinToString("، ") { it.name.ifBlank { "والد دیگر" } }.ifBlank { "والدین" }
    else details[id]?.name ?: app.state.value.overview?.children?.firstOrNull { it.id == id }?.name.orEmpty()
    // In-app voice call to the child's phone (needs the microphone once).
    val messenger = LocalMessenger.current
    val callScope = rememberCoroutineScope()
    fun placeCall() {
        callScope.launch {
            val msg = if (parentsChat) otherParents.firstOrNull()?.let { app.callParent(it.id, it.name.ifBlank { "والد دیگر" }) }
            else app.startCall(id, name)
            msg?.let { messenger.show(it) }
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) placeCall() else messenger.show("برای تماس، اجازه‌ی میکروفون لازم است")
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        TopBar(name, back, if (parentsChat) "پیام بین والدین" else "پیام‌ها") {
            if (!parentsChat || otherParents.size == 1) SquareButton(R.drawable.ic_call, "تماس", {
                if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) placeCall()
                else mic.launch(android.Manifest.permission.RECORD_AUDIO)
            })
        }
        val m = messages
        when {
            m == null && failed -> Box(Modifier.padding(16.dp)) {
                Banner("پیام‌ها دریافت نشد.", Palette.OrangeSoft, Palette.OrangeText, "تلاش دوباره") { actions.run { load() } }
            }
            m == null -> Loading(Modifier.weight(1f))
            else -> LazyColumn(
                Modifier.weight(1f).fillMaxWidth(), state = list,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (m.isEmpty()) item {
                    Text(
                        if (parentsChat) "هنوز پیامی نیست. این گفتگو فقط بین والدین است و بچه‌ها آن را نمی‌بینند."
                        else "هنوز پیامی نیست. ${name.ifBlank { "فرزندتان" }} از ابرک، حتی وقتی گوشی قفل کامل است، می‌تواند برایتان بنویسد.",
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp),
                    )
                }
                items(m, key = { it.id }) { msg ->
                    Bubble(msg, isMine(msg), !parentsChat, { app.call { it.photo(id, msg.photo) } }, { app.call { it.voice(id, msg.voice) } })
                }
            }
        }
        val recordMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            messenger.show(if (ok) "حالا دکمه‌ی میکروفون را نگه دارید و حرف بزنید" else "برای پیام صوتی، اجازه‌ی میکروفون لازم است")
        }
        ChatComposer(
            text = text, onText = { text = it },
            placeholder = "پیام به ${name.ifBlank { "فرزند" }}",
            busy = actions.busy,
            colors = ComposerColors(
                field = MaterialTheme.colorScheme.surface, onField = Palette.Ink, hint = Palette.Sub,
                icon = Palette.Sub, button = Palette.Indigo, onButton = Color.White,
            ),
            onSend = {
                val body = text.trim()
                actions.run {
                    app.call { it.sendMessage(id, body) }
                    text = ""
                    load()
                }
            },
            onGallery = { runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } },
            onCamera = { runCatching { shoot.launch(shotUri) } },
            onVoice = { bytes, ms ->
                actions.run {
                    app.call { it.sendVoice(id, bytes, ms) }
                    load()
                }
            },
            micAllowed = { ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED },
            askMic = { recordMic.launch(android.Manifest.permission.RECORD_AUDIO) },
            onNote = { messenger.show(it) },
            modifier = Modifier.background(Palette.Ground),
        )
    }
}

@Composable
private fun Bubble(m: ChatMessage, mine: Boolean, showAuthor: Boolean, fetch: suspend () -> ByteArray, fetchVoice: suspend () -> ByteArray) {
    // Right-to-left layout: Start is the right edge, where my messages go.
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterStart else Alignment.CenterEnd) {
        Column(
            Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(18.dp)).background(if (mine) Palette.Ink else MaterialTheme.colorScheme.surface)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (showAuthor && mine && m.author.isNotBlank()) Text(m.author, style = MaterialTheme.typography.labelMedium, color = Palette.Lilac)
            if (m.photo.isNotEmpty()) ChatPhoto(m.photo, fetch, Modifier.padding(vertical = 4.dp))
            if (m.voice.isNotEmpty()) ChatVoice(m.voice, m.voiceMs, fetchVoice, if (mine) Color.White else Palette.Indigo, Modifier.padding(vertical = 4.dp))
            if (m.text.isNotBlank()) Text(m.text, style = MaterialTheme.typography.bodyLarge, color = if (mine) Color.White else Palette.Ink)
            val meta = listOfNotNull(Format.clock(m.created), if (mine && m.read) "دیده شد" else null).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, style = MaterialTheme.typography.labelSmall, color = if (mine) Color(0xFFB8BED0) else Palette.Sub)
            }
        }
    }
}

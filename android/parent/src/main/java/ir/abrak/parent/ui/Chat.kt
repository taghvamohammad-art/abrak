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
import ir.abrak.ui.ChatColors
import ir.abrak.ui.ChatComposer
import ir.abrak.ui.ChatFiles
import ir.abrak.ui.ChatMessages
import ir.abrak.ui.ChatReplyBar
import ir.abrak.ui.ChatSearchBar
import ir.abrak.ui.rememberChatUiState
import ir.abrak.ui.typingText
import ir.abrak.ui.chatRows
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
    val chat = rememberChatUiState()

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
        app.events.collect { ev ->
            when {
                ev.type == "message" && (ev.childId.isEmpty() || ev.childId == id) -> {
                    chat.typing = null
                    load()
                }
                ev.type == "typing" && ev.childId == id && ev.by != me -> chat.showTyping(ev.name)
            }
        }
    }
    DisposableEffect(id) {
        app.openChat = id
        Notifier.cancel(app, "msg-$id")
        onDispose { if (app.openChat == id) app.openChat = null }
    }
    val ctx = LocalContext.current
    val messenger = LocalMessenger.current

    /** Sends something, replying to what [chat] says, then clears the composer. */
    fun sendWith(what: suspend (replyTo: String?, caption: String) -> Unit) {
        val reply = chat.replyTo?.id
        val caption = text.trim()
        actions.run {
            what(reply, caption)
            text = ""
            chat.done()
            load()
        }
    }
    // Gallery picker; the picture is shrunk here and sent with the typed caption.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        sendWith { reply, caption -> app.call { it.sendPhoto(id, Photos.shrink(ctx, uri), caption, reply) } }
    }
    // Camera: the phone's camera app saves into a private file, then it's sent like a gallery pick.
    val shotFile = remember { java.io.File(java.io.File(ctx.cacheDir, "camera").apply { mkdirs() }, "shot.jpg") }
    val shotUri = remember { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", shotFile) }
    val shoot = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (!ok) return@rememberLauncherForActivityResult
        sendWith { reply, caption -> app.call { it.sendPhoto(id, Photos.shrink(ctx, shotUri), caption, reply) } }
    }
    // A file or a video: sent as it is (up to 25 MB).
    fun sendPicked(uri: android.net.Uri, fallback: String) {
        actions.run {
            val (f, why) = ChatFiles.read(ctx, uri, fallback)
            if (f == null) {
                messenger.show(why ?: "فایل نرفت")
                return@run
            }
            val reply = chat.replyTo?.id
            val caption = text.trim()
            app.call { it.sendFile(id, f.bytes, f.name, f.mime, caption, reply) }
            text = ""
            chat.done()
            load()
        }
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) sendPicked(uri, "video.mp4")
    }
    val clipFile = remember { java.io.File(java.io.File(ctx.cacheDir, "camera").apply { mkdirs() }, "clip.mp4") }
    val clipUri = remember { FileProvider.getUriForFile(ctx, ctx.packageName + ".files", clipFile) }
    val recordVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        if (ok) sendPicked(clipUri, "video.mp4")
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) sendPicked(uri, "file")
    }
    LaunchedEffect(messages?.size) { messages?.let { if (it.isNotEmpty() && chat.query == null) list.animateScrollToItem(chatRows(it) - 1) } }

    val name = if (parentsChat) otherParents.joinToString("، ") { it.name.ifBlank { "والد دیگر" } }.ifBlank { "والدین" }
    else details[id]?.name ?: app.state.value.overview?.children?.firstOrNull { it.id == id }?.name.orEmpty()
    // In-app voice call to the child's phone (needs the microphone once).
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
    val colors = ChatColors(
        mine = Palette.Ink, onMine = Color.White, theirs = MaterialTheme.colorScheme.surface, onTheirs = Palette.Ink,
        accent = Palette.Indigo, faint = Palette.Sub,
    )
    fun nameOf(m: ChatMessage): String = when {
        isMine(m) -> "شما"
        m.from == "child" -> name.ifBlank { "فرزند" }
        else -> m.author.ifBlank { "والد" }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        TopBar(name, back, typingText(chat.typing) ?: if (parentsChat) "پیام بین والدین" else "پیام‌ها") {
            SquareButton(R.drawable.ic_search, "جست‌وجو", { chat.query = if (chat.query == null) "" else null })
            if (!parentsChat || otherParents.size == 1) SquareButton(R.drawable.ic_call, "تماس", {
                if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) placeCall()
                else mic.launch(android.Manifest.permission.RECORD_AUDIO)
            })
        }
        ChatSearchBar(chat, colors)
        val m = messages
        when {
            m == null && failed -> Box(Modifier.padding(16.dp)) {
                Banner("پیام‌ها دریافت نشد.", Palette.OrangeSoft, Palette.OrangeText, "تلاش دوباره") { actions.run { load() } }
            }
            m == null -> Loading(Modifier.weight(1f))
            else -> ChatMessages(
                messages = m, state = chat, list = list, colors = colors,
                isMine = ::isMine,
                // Which parent wrote it, in a child's chat (two parents share it).
                authorLabel = { msg -> if (!parentsChat && isMine(msg) && msg.parentId.isNotEmpty() && msg.parentId != me) msg.author else null },
                displayName = ::nameOf,
                myKey = me,
                fetchPhoto = { msg -> app.call { it.photo(id, msg.photo) } },
                fetchVoice = { msg -> app.call { it.voice(id, msg.voice) } },
                fetchFile = { msg -> app.call { it.file(id, msg.file) } },
                onReact = { msg, e -> actions.run { app.call { it.react(id, msg.id, e) }; load() } },
                onDelete = { msg -> actions.run { app.call { it.deleteMessage(id, msg.id) }; load() } },
                onEdit = { msg -> text = msg.text },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                empty = {
                    Text(
                        if (parentsChat) "هنوز پیامی نیست. این گفتگو فقط بین والدین است و بچه‌ها آن را نمی‌بینند."
                        else "هنوز پیامی نیست. ${name.ifBlank { "فرزندتان" }} از ابرک، حتی وقتی گوشی قفل کامل است، می‌تواند برایتان بنویسد.",
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp),
                    )
                },
            )
        }
        val recordMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            messenger.show(if (ok) "حالا دکمه‌ی میکروفون را نگه دارید و حرف بزنید" else "برای پیام صوتی، اجازه‌ی میکروفون لازم است")
        }
        ChatReplyBar(chat, ::nameOf, colors, onCancelEdit = { text = "" }, modifier = Modifier.background(Palette.Ground).padding(top = 4.dp))
        ChatComposer(
            text = text, onText = { text = it },
            placeholder = if (chat.editing != null) "ویرایش پیام" else "پیام به ${name.ifBlank { "فرزند" }}",
            busy = actions.busy,
            colors = ComposerColors(
                field = MaterialTheme.colorScheme.surface, onField = Palette.Ink, hint = Palette.Sub,
                icon = Palette.Sub, button = Palette.Indigo, onButton = Color.White,
            ),
            onSend = {
                val body = text.trim()
                val editing = chat.editing
                if (editing != null) actions.run {
                    app.call { it.editMessage(id, editing.id, body) }
                    text = ""
                    chat.done()
                    load()
                } else sendWith { reply, _ -> app.call { it.sendMessage(id, body, reply) } }
            },
            attachments = listOf(
                "📷  عکس با دوربین" to { runCatching { shoot.launch(shotUri) }; Unit },
                "🖼  عکس از گالری" to { runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }; Unit },
                "🎥  فیلم با دوربین" to { runCatching { recordVideo.launch(clipUri) }; Unit },
                "🎬  ویدیو از گالری" to { runCatching { pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }; Unit },
                "📎  فایل" to { runCatching { pickFile.launch(arrayOf("*/*")) }; Unit },
            ),
            onVoice = { bytes, ms ->
                val reply = chat.replyTo?.id
                actions.run {
                    app.call { it.sendVoice(id, bytes, ms, reply) }
                    chat.done()
                    load()
                }
            },
            micAllowed = { ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED },
            askMic = { recordMic.launch(android.Manifest.permission.RECORD_AUDIO) },
            onNote = { messenger.show(it) },
            onTyping = { callScope.launch { runCatching { app.call { it.typing(id) } } } },
            modifier = Modifier.background(Palette.Ground),
        )
    }
}

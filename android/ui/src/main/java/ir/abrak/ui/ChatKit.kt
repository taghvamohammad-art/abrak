package ir.abrak.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import ir.abrak.core.ChatMessage
import ir.abrak.core.Fa
import ir.abrak.core.preview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/*
 * The messenger pieces shared by کودک‌بان and ابرک: the message list (day
 * headers, replies, reactions, edited/deleted, files and videos, search),
 * the long-press menu, and the bar above the composer that says what you are
 * replying to or editing. Each app keeps its own colours and its own sending.
 */

/** What the user is doing in a chat right now. */
class ChatUiState {
    /** Replying to this message (its id goes with the next thing sent). */
    var replyTo by mutableStateOf<ChatMessage?>(null)

    /** Editing this message of mine: the composer holds its text. */
    var editing by mutableStateOf<ChatMessage?>(null)

    /** Search text; null while search is closed. */
    var query by mutableStateOf<String?>(null)

    /** Who is typing on the other side, for a few seconds. */
    var typing by mutableStateOf<String?>(null)
    private var typingAt = 0L

    fun showTyping(name: String) {
        typing = name.ifBlank { "…" }
        typingAt = System.currentTimeMillis()
    }

    internal fun typingExpired() = System.currentTimeMillis() - typingAt >= TYPING_SHOWN_MS

    /** After sending: forget the reply / edit. */
    fun done() {
        replyTo = null
        editing = null
    }

    companion object {
        const val TYPING_SHOWN_MS = 6_000L
    }
}

@Composable
fun rememberChatUiState(): ChatUiState {
    val s = remember { ChatUiState() }
    // "در حال نوشتن…" goes away by itself.
    LaunchedEffect(s.typing) {
        if (s.typing != null) {
            delay(ChatUiState.TYPING_SHOWN_MS)
            if (s.typingExpired()) s.typing = null
        }
    }
    return s
}

/** Colours of the bubbles, so each app keeps its own look. */
data class ChatColors(
    val mine: Color,
    val onMine: Color,
    val theirs: Color,
    val onTheirs: Color,
    /** Reply bars, links, highlights. */
    val accent: Color,
    /** Day headers and empty-chat text. */
    val faint: Color,
)

/** Quick reactions (long-press a message). */
val REACTIONS = listOf("❤️", "👍", "😂", "😮", "😢", "🙏")

/** One-line description of a message, for reply quotes. */
fun ChatMessage.snippet(): String = preview

/** "۲.۴ مگابایت" */
fun fileSizeText(bytes: Long): String = when {
    bytes >= 1_000_000 -> Fa.digits("%.1f".format(java.util.Locale.ROOT, bytes / 1_000_000.0)) + " مگابایت"
    bytes >= 1_000 -> Fa.num((bytes / 1_000).toInt()) + " کیلوبایت"
    else -> Fa.num(bytes.toInt()) + " بایت"
}

private fun dayOf(created: String): LocalDate? = runCatching {
    OffsetDateTime.parse(created).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate()
}.getOrNull()

private fun clockOf(created: String): String? = runCatching {
    val t = OffsetDateTime.parse(created).atZoneSameInstant(ZoneId.systemDefault())
    Fa.digits("%02d:%02d".format(java.util.Locale.ROOT, t.hour, t.minute))
}.getOrNull()

private fun dayTitle(d: LocalDate): String {
    val today = LocalDate.now()
    return when (d) {
        today -> "امروز"
        today.minusDays(1) -> "دیروز"
        else -> Fa.dateTitle(d)
    }
}

private sealed interface Row_ {
    data class Day(val date: LocalDate) : Row_
    data class Msg(val m: ChatMessage) : Row_
}

/**
 * The conversation: messages oldest first, with a header for each day.
 * Long-press a message for reactions, reply, copy, edit and delete.
 */
@Composable
fun ChatMessages(
    messages: List<ChatMessage>,
    state: ChatUiState,
    list: LazyListState,
    colors: ChatColors,
    /** My message (right side)? */
    isMine: (ChatMessage) -> Boolean,
    /** Name shown over a bubble, or null for none. */
    authorLabel: (ChatMessage) -> String?,
    /** Name for reply quotes ("شما" for mine). */
    displayName: (ChatMessage) -> String,
    /** My key in [ChatMessage.reactions]: "child" or my parent id. */
    myKey: String,
    fetchPhoto: suspend (ChatMessage) -> ByteArray,
    fetchVoice: suspend (ChatMessage) -> ByteArray,
    fetchFile: suspend (ChatMessage) -> ByteArray,
    onReact: (ChatMessage, String) -> Unit,
    onDelete: (ChatMessage) -> Unit,
    /** Start editing: put the text in the composer. */
    onEdit: (ChatMessage) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    empty: @Composable () -> Unit = {},
) {
    val q = state.query?.trim().orEmpty()
    val shown = if (q.isEmpty()) messages else messages.filter { !it.deleted && (it.text.contains(q, true) || it.fileName.contains(q, true)) }
    val rows = remember(shown) {
        buildList {
            var last: LocalDate? = null
            for (m in shown) {
                val d = dayOf(m.created)
                if (d != null && d != last) {
                    add(Row_.Day(d))
                    last = d
                }
                add(Row_.Msg(m))
            }
        }
    }
    val byId = remember(messages) { messages.associateBy { it.id } }
    val scope = rememberCoroutineScope()
    var menuFor by remember { mutableStateOf<ChatMessage?>(null) }
    var confirmDelete by remember { mutableStateOf<ChatMessage?>(null) }

    LazyColumn(modifier, state = list, contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (shown.isEmpty()) item {
            if (q.isNotEmpty()) Text(
                "پیامی با «$q» پیدا نشد.", color = colors.faint, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.fillMaxWidth().padding(24.dp),
            ) else empty()
        }
        items(rows, key = { r -> if (r is Row_.Day) "day-${r.date}" else (r as Row_.Msg).m.id }) { r ->
            when (r) {
                is Row_.Day -> DayHeader(dayTitle(r.date), colors)
                is Row_.Msg -> {
                    val m = r.m
                    Bubble(
                        m, isMine(m), authorLabel(m), byId[m.replyTo], displayName, myKey, colors,
                        fetchPhoto, fetchVoice, fetchFile,
                        onLongPress = { if (!m.deleted) menuFor = m },
                        onJump = { target ->
                            val i = rows.indexOfFirst { it is Row_.Msg && it.m.id == target }
                            if (i >= 0) scope.launch { list.animateScrollToItem(i) }
                        },
                        onReact = { e -> onReact(m, e) },
                    )
                }
            }
        }
    }

    menuFor?.let { m ->
        MessageMenu(
            m, isMine(m), m.reactions[myKey], colors,
            onDismiss = { menuFor = null },
            onReact = { e -> menuFor = null; onReact(m, if (m.reactions[myKey] == e) "" else e) },
            onReply = { menuFor = null; state.editing = null; state.replyTo = m },
            onEdit = { menuFor = null; state.replyTo = null; state.editing = m; onEdit(m) },
            onDelete = { menuFor = null; confirmDelete = m },
        )
    }
    confirmDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("حذف پیام") },
            text = { Text("این پیام برای همه حذف می‌شود.") },
            confirmButton = { TextButton({ confirmDelete = null; onDelete(m) }) { Text("حذف", color = Color(0xFFE5484D)) } },
            dismissButton = { TextButton({ confirmDelete = null }) { Text("انصراف") } },
        )
    }
}

@Composable
private fun DayHeader(title: String, colors: ChatColors) {
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            title, color = colors.faint, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(colors.faint.copy(alpha = 0.12f))
                .padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    m: ChatMessage,
    mine: Boolean,
    author: String?,
    replied: ChatMessage?,
    displayName: (ChatMessage) -> String,
    myKey: String,
    colors: ChatColors,
    fetchPhoto: suspend (ChatMessage) -> ByteArray,
    fetchVoice: suspend (ChatMessage) -> ByteArray,
    fetchFile: suspend (ChatMessage) -> ByteArray,
    onLongPress: () -> Unit,
    onJump: (String) -> Unit,
    onReact: (String) -> Unit,
) {
    val bg = if (mine) colors.mine else colors.theirs
    val fg = if (mine) colors.onMine else colors.onTheirs
    // Right-to-left layout: Start is the right edge, where my messages go.
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.Start else Alignment.End) {
        Column(
            Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(18.dp)).background(bg)
                .combinedClickable(onClick = {}, onLongClick = onLongPress)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (author != null && author.isNotBlank()) Text(author, style = MaterialTheme.typography.labelMedium, color = colors.accent)
            if (m.deleted) {
                Text("🚫 این پیام حذف شد", style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic), color = fg.copy(alpha = 0.7f))
            } else {
                if (m.replyTo.isNotEmpty()) ReplyQuote(replied, displayName, fg, colors.accent) { onJump(m.replyTo) }
                if (m.photo.isNotEmpty()) ChatPhoto(m.photo, { fetchPhoto(m) }, Modifier.padding(vertical = 2.dp))
                if (m.voice.isNotEmpty()) ChatVoice(m.voice, m.voiceMs, { fetchVoice(m) }, fg, Modifier.padding(vertical = 2.dp))
                if (m.file.isNotEmpty()) FileTile(m, fg, { fetchFile(m) })
                if (m.text.isNotBlank()) Text(m.text, style = MaterialTheme.typography.bodyLarge, color = fg)
            }
            val meta = listOfNotNull(
                if (m.edited && !m.deleted) "ویرایش‌شده" else null,
                clockOf(m.created),
                if (mine && m.read) "دیده شد" else null,
            ).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.65f))
        }
        if (m.reactions.isNotEmpty() && !m.deleted) {
            Row(Modifier.padding(top = 2.dp, start = 6.dp, end = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((emoji, n) in m.reactions.values.groupingBy { it }.eachCount()) {
                    val minePick = m.reactions[myKey] == emoji
                    Text(
                        if (n > 1) "$emoji ${Fa.num(n)}" else emoji,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onTheirs,
                        modifier = Modifier.clip(RoundedCornerShape(99.dp))
                            .background(if (minePick) colors.accent.copy(alpha = 0.35f) else colors.theirs)
                            .clickable { onReact(if (minePick) "" else emoji) }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReplyQuote(replied: ChatMessage?, displayName: (ChatMessage) -> String, fg: Color, accent: Color, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(fg.copy(alpha = 0.08f)).clickable(onClick = onClick)
            .padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).height(36.dp).background(accent))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.padding(vertical = 4.dp)) {
            Text(
                replied?.let(displayName) ?: "پیام", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = accent, maxLines = 1,
            )
            Text(
                replied?.snippet() ?: "پیام قدیمی", style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.8f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A file or video: tap to download, then open (videos play in the app). */
@Composable
private fun FileTile(m: ChatMessage, fg: Color, fetch: suspend () -> ByteArray) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var play by remember { mutableStateOf<File?>(null) }
    Row(
        Modifier.widthIn(min = 200.dp).clip(RoundedCornerShape(12.dp)).background(fg.copy(alpha = 0.08f))
            .clickable(enabled = !busy) {
                busy = true
                failed = false
                scope.launch {
                    try {
                        val f = ChatFiles.cached(ctx, m) ?: ChatFiles.save(ctx, m, fetch())
                        if (m.isVideo) play = f else ChatFiles.open(ctx, f, m.fileMime)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed = true
                    } finally {
                        busy = false
                    }
                }
            }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(fg.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = fg, strokeWidth = 2.5.dp)
            else Text(if (m.isVideo) "▶" else "📄", color = fg, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                m.fileName.ifBlank { if (m.isVideo) "ویدیو" else "فایل" }, color = fg, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (failed) "باز نشد · دوباره بزنید" else fileSizeText(m.fileSize) + if (m.isVideo) " · ویدیو" else "",
                color = fg.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall,
            )
        }
    }
    play?.let { VideoDialog(it) { play = null } }
}

@Composable
private fun VideoDialog(file: File, onClose: () -> Unit) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { c ->
                    VideoView(c).apply {
                        val mc = MediaController(c)
                        mc.setAnchorView(this)
                        setMediaController(mc)
                        setVideoPath(file.path)
                        setOnPreparedListener { start() }
                    }
                },
                onRelease = { it.stopPlayback() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun MessageMenu(
    m: ChatMessage,
    mine: Boolean,
    myReaction: String?,
    colors: ChatColors,
    onDismiss: () -> Unit,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val clip = LocalClipboardManager.current
    Dialog(onDismiss) {
        Column(
            Modifier.clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surface).padding(vertical = 10.dp),
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (e in REACTIONS) {
                    Box(
                        Modifier.size(46.dp).clip(CircleShape)
                            .background(if (myReaction == e) colors.accent.copy(alpha = 0.25f) else Color.Transparent)
                            .clickable { onReact(e) },
                        contentAlignment = Alignment.Center,
                    ) { Text(e, style = MaterialTheme.typography.headlineSmall) }
                }
            }
            MenuItem("↩  پاسخ", onReply)
            if (m.text.isNotBlank()) MenuItem("⧉  کپی متن", { clip.setText(AnnotatedString(m.text)); onDismiss() })
            val plainText = m.photo.isEmpty() && m.voice.isEmpty() && m.file.isEmpty()
            if (mine && plainText) MenuItem("✎  ویرایش", onEdit)
            if (mine) MenuItem("🗑  حذف برای همه", onDelete, Color(0xFFE5484D))
        }
    }
}

@Composable
private fun MenuItem(label: String, onClick: () -> Unit, color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(
        label, color = color, style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp),
    )
}

/** Above the composer: what I'm replying to or editing, with a ✕ to stop. */
@Composable
fun ChatReplyBar(state: ChatUiState, displayName: (ChatMessage) -> String, colors: ChatColors, onCancelEdit: () -> Unit, modifier: Modifier = Modifier) {
    val m = state.editing ?: state.replyTo ?: return
    val editing = state.editing != null
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(14.dp)).background(colors.theirs)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).height(34.dp).background(colors.accent))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (editing) "ویرایش پیام" else "پاسخ به ${displayName(m)}",
                color = colors.accent, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            )
            Text(m.snippet(), color = colors.onTheirs, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable {
                if (editing) onCancelEdit()
                state.done()
            },
            contentAlignment = Alignment.Center,
        ) { Text("✕", color = colors.onTheirs, style = MaterialTheme.typography.titleMedium) }
    }
}

/** The search field over the messages, while [ChatUiState.query] is not null. */
@Composable
fun ChatSearchBar(state: ChatUiState, colors: ChatColors, modifier: Modifier = Modifier) {
    val q = state.query ?: return
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(99.dp)).background(colors.theirs)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (q.isEmpty()) Text("جست‌وجو در پیام‌ها", color = colors.onTheirs.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyLarge)
            BasicTextField(
                q, { state.query = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onTheirs), cursorBrush = SolidColor(colors.accent),
            )
        }
        Box(Modifier.size(40.dp).clip(CircleShape).clickable { state.query = null }, contentAlignment = Alignment.Center) {
            Text("✕", color = colors.onTheirs, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** Files of the chat: reading a picked one, caching downloads, opening them. */
object ChatFiles {
    const val MAX_BYTES = 25L * 1024 * 1024

    class Picked(val bytes: ByteArray, val name: String, val mime: String)

    /** Reads a file the user picked; null with a reason when it can't be sent. */
    suspend fun read(ctx: Context, uri: Uri, fallbackName: String): Pair<Picked?, String?> = withContext(Dispatchers.IO) {
        val cr = ctx.contentResolver
        var name = fallbackName
        var size = -1L
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        if (size > MAX_BYTES) return@withContext null to "فایل بزرگ‌تر از ۲۵ مگابایت است"
        val bytes = runCatching { cr.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            ?: return@withContext null to "فایل خوانده نشد"
        if (bytes.size > MAX_BYTES) return@withContext null to "فایل بزرگ‌تر از ۲۵ مگابایت است"
        val mime = cr.getType(uri) ?: "application/octet-stream"
        Picked(bytes, name, mime) to null
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "chat").apply { mkdirs() }

    private fun fileFor(ctx: Context, m: ChatMessage): File {
        val safe = m.fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file" }.takeLast(80)
        return File(dir(ctx), "${m.file}_$safe")
    }

    fun cached(ctx: Context, m: ChatMessage): File? = fileFor(ctx, m).takeIf { it.exists() && it.length() > 0 }

    suspend fun save(ctx: Context, m: ChatMessage, bytes: ByteArray): File = withContext(Dispatchers.IO) {
        fileFor(ctx, m).also { it.writeBytes(bytes) }
    }

    /** Opens a downloaded file in an app that can show it. */
    fun open(ctx: Context, f: File, mime: String) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime.ifBlank { "*/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(Intent.createChooser(i, "باز کردن با").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { android.widget.Toast.makeText(ctx, "برنامه‌ای برای باز کردن این فایل نیست", android.widget.Toast.LENGTH_SHORT).show() }
    }
}

/** Rows [ChatMessages] shows for these messages (day headers included), to scroll to the newest. */
fun chatRows(messages: List<ChatMessage>): Int = messages.size + messages.mapNotNull { dayOf(it.created) }.distinct().size

/** "مامان در حال نوشتن…" */
fun typingText(name: String?): String? = name?.let { "$it در حال نوشتن…" }

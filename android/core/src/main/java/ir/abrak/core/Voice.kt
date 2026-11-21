package ir.abrak.core

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Voice messages: AAC, mono, 48 kbit/s in an .m4a file — about 6 KB a second,
 * so a minute is ~360 KB. The server takes up to 5 minutes.
 */
class VoiceRecorder(private val ctx: Context) {
    private var rec: MediaRecorder? = null
    private var file: File? = null
    private var started = 0L

    val recording get() = rec != null

    /** Milliseconds since [start]. */
    fun elapsedMs(): Int = if (rec == null) 0 else (SystemClock.elapsedRealtime() - started).toInt()

    /** Starts recording; false if the microphone couldn't be opened. */
    fun start(): Boolean {
        stopQuietly()
        val f = File(File(ctx.cacheDir, "voice").apply { mkdirs() }, "rec.m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(32_000)
            r.setAudioEncodingBitRate(48_000)
            r.setMaxDuration(MAX_MS)
            r.setOutputFile(f.path)
            r.prepare()
            r.start()
            rec = r
            file = f
            started = SystemClock.elapsedRealtime()
            true
        } catch (e: Exception) {
            runCatching { r.release() }
            false
        }
    }

    /** Stops and returns the recording with its length, or null if too short or failed. */
    fun stop(): Pair<ByteArray, Int>? {
        val r = rec ?: return null
        val ms = elapsedMs().coerceAtMost(MAX_MS)
        rec = null
        val ok = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        val f = file ?: return null
        if (!ok || ms < MIN_MS) {
            f.delete()
            return null
        }
        return runCatching { f.readBytes() }.getOrNull()?.also { f.delete() }?.let { it to ms }
    }

    /** Drops a recording in progress. */
    fun cancel() {
        stopQuietly()
        file?.delete()
    }

    private fun stopQuietly() {
        val r = rec ?: return
        rec = null
        runCatching { r.stop() }
        runCatching { r.release() }
    }

    companion object {
        const val MIN_MS = 700
        const val MAX_MS = 5 * 60 * 1000
    }
}

/** Plays one voice message at a time; the chat bubbles watch [state]. */
object VoicePlayer {
    data class State(val id: String = "", val playing: Boolean = false, val positionMs: Int = 0, val durationMs: Int = 0)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var player: MediaPlayer? = null

    /** The cached file of a voice message, downloading it once with [fetch]. */
    suspend fun file(ctx: Context, id: String, fetch: suspend () -> ByteArray): File {
        val f = File(File(ctx.cacheDir, "voice").apply { mkdirs() }, "${id.filter { it.isLetterOrDigit() || it == '_' }}.m4a")
        if (!f.exists() || f.length() == 0L) {
            val tmp = File(f.path + ".part")
            tmp.writeBytes(fetch())
            tmp.renameTo(f)
        }
        return f
    }

    fun toggle(id: String, file: File) {
        val s = _state.value
        val p = player
        if (s.id == id && p != null) {
            if (p.isPlaying) {
                p.pause()
                _state.value = s.copy(playing = false)
            } else {
                p.start()
                _state.value = s.copy(playing = true)
            }
            return
        }
        stop()
        val mp = MediaPlayer()
        try {
            mp.setDataSource(file.path)
            mp.prepare()
        } catch (e: Exception) {
            mp.release()
            return
        }
        mp.setOnCompletionListener { stop() }
        mp.start()
        player = mp
        _state.value = State(id, true, 0, mp.duration)
    }

    /** Called by the playing bubble about ten times a second. */
    fun tick() {
        val p = player ?: return
        val s = _state.value
        runCatching { _state.value = s.copy(positionMs = p.currentPosition, playing = p.isPlaying) }
    }

    fun stop() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        _state.value = State()
    }
}

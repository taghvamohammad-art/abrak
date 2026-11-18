package ir.abrak.core

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Self-update with delta patches (docs/PROTOCOL.md "Update index"):
 * 1. signed index from our server's mirror, falling back to GitHub;
 * 2. BSDIFF40 patch against the installed APK if one matches its exact hash,
 *    otherwise the full APK; every file is checked by SHA-256;
 * 3. install via PackageInstaller (silent for a device owner).
 */
class Updater(
    private val context: Context,
    private val currentVersionCode: Int,
    private val server: () -> ServerConfig?,
) {
    private val prefs = context.getSharedPreferences("abrak_updates", Context.MODE_PRIVATE)
    private val keys = listOfNotNull(Signed.decodeKey(BuildConfig.UPDATE_PUBKEY))
    private val dir = File(context.cacheDir, "updates").apply { mkdirs() }

    data class Download(val file: File, val release: UpdateRelease, val viaPatch: Boolean, val bytes: Long)

    /** Returns a newer release for this app, or null. */
    suspend fun check(): UpdateRelease? {
        val rel = latest(context.packageName) ?: return null
        return rel.takeIf { it.versionCode > currentVersionCode && it.minSdk <= Build.VERSION.SDK_INT }
    }

    /** The newest published release of [app] (this one or another, e.g. ابرک from کودک‌بان). */
    suspend fun latest(app: String): UpdateRelease? = withContext(Dispatchers.IO) {
        if (keys.isEmpty()) return@withContext null
        val sources = buildList {
            server()?.let { s -> add(Http.pinned(s.pin) to s.url + "/updates/index.json") }
            add(Http.public to BuildConfig.UPDATE_INDEX_URL)
        }
        // Ask every source and keep the newest signed index: our server's
        // mirror can lag behind GitHub by up to one sync interval, and the
        // first answer isn't necessarily the latest.
        var best: UpdateIndex? = null
        for ((client, url) in sources) {
            try {
                val text = fetchText(client, url)
                val ix = AbrakJson.decodeFromString(UpdateIndex.serializer(), Signed.verifyJson(text, keys))
                if (ix.v != 1) continue
                if (ix.issuedAt < prefs.getLong("issued_at", 0)) continue // rollback attempt
                if (best == null || ix.issuedAt > best.issuedAt) best = ix
            } catch (e: Exception) {
                Log.w(TAG, "update index from $url: ${e.message}")
            }
        }
        val ix = best ?: return@withContext null
        prefs.edit().putLong("issued_at", ix.issuedAt).apply()
        ix.apps[app]
    }

    /** Downloads the cheapest valid way. */
    suspend fun download(rel: UpdateRelease): Download = withContext(Dispatchers.IO) {
        val target = File(dir, "${rel.versionCode}.apk")
        val installed = File(context.applicationInfo.sourceDir)
        val installedSha = sha256(installed.readBytes())
        val patch = rel.patches.firstOrNull { it.fromSha256 == installedSha }
        if (patch != null) {
            try {
                val p = fetchFile(patch.sha256, patch.url, patch.size)
                val out = BsPatch.apply(installed.readBytes(), p)
                if (sha256(out) == rel.apk.sha256) {
                    target.writeBytes(out)
                    return@withContext Download(target, rel, true, p.size.toLong())
                }
                Log.w(TAG, "patched APK hash mismatch; falling back to full download")
            } catch (e: Exception) {
                Log.w(TAG, "patch failed: ${e.message}; falling back to full download")
            }
        }
        val full = fetchFile(rel.apk.sha256, rel.apk.url, rel.apk.size)
        target.writeBytes(full)
        Download(target, rel, false, full.size.toLong())
    }

    /** The whole APK of [rel] (no patch), hash-checked — e.g. to install ابرک over USB. */
    suspend fun downloadFull(rel: UpdateRelease): ByteArray = withContext(Dispatchers.IO) {
        fetchFile(rel.apk.sha256, rel.apk.url, rel.apk.size)
    }

    /** Commits the APK. Without device-owner rights Android asks the user. */
    fun install(apk: File) {
        val pi = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallResultReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
        }
    }

    private fun fetchText(client: OkHttpClient, url: String): String =
        client.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body!!.string()
        }

    /** Our server's content-addressed copy first, then the original URL. */
    private fun fetchFile(sha: String, url: String, size: Long): ByteArray {
        val sources = buildList {
            server()?.let { s -> add(Http.pinned(s.pin) to "${s.url}/updates/files/$sha") }
            add(Http.public to url)
        }
        var last: Exception? = null
        for ((client, u) in sources) {
            try {
                val b = client.newCall(Request.Builder().url(u).build()).execute().use {
                    if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                    it.body!!.bytes()
                }
                if (size > 0 && b.size.toLong() != size) throw IOException("size mismatch")
                if (sha256(b) != sha) throw IOException("hash mismatch")
                return b
            } catch (e: Exception) {
                last = e
                Log.w(TAG, "download $u: ${e.message}")
            }
        }
        throw IOException("download failed: ${last?.message}")
    }

    companion object {
        private const val TAG = "AbrakUpdater"
        fun sha256(b: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    }
}

/** Receives the PackageInstaller result; shows the system confirm dialog when needed. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> Log.i("AbrakUpdater", "update installed")
            else -> Log.w("AbrakUpdater", "install failed ($status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}

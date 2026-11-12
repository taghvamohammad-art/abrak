package ir.abrak.core

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/** Where the server is and how to trust it. Persisted across restarts. */
data class ServerConfig(val url: String, val pin: String)

/**
 * Finds the server. Order: cached server (if reachable) → signed
 * discovery.json from each configured URL (GitHub raw, jsDelivr, ...).
 * An older issued_at than the last accepted one is rejected (anti-rollback).
 */
class Discovery(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("abrak_discovery", Context.MODE_PRIVATE)
    private val keys = listOfNotNull(Signed.decodeKey(BuildConfig.DISCOVERY_PUBKEY))
    private val urls = BuildConfig.DISCOVERY_URLS.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    var current: ServerConfig?
        get() {
            val u = prefs.getString("url", null) ?: return null
            val p = prefs.getString("pin", null) ?: return null
            return ServerConfig(u, p)
        }
        private set(v) {
            prefs.edit().putString("url", v?.url).putString("pin", v?.pin).apply()
        }

    /** All servers from the last accepted discovery file, in priority order. */
    private val known: List<ServerConfig>
        get() = prefs.getString("servers", null)?.lines()?.mapNotNull { line ->
            val parts = line.split(' ')
            if (parts.size == 2) ServerConfig(parts[0], parts[1]) else null
        } ?: emptyList()

    /** Manual override, e.g. from a QR code scanned in the parent app (still pinned). */
    fun setManual(cfg: ServerConfig) {
        current = cfg
    }

    /**
     * Returns a reachable server, refreshing discovery if the cached one is
     * down. Throws if nothing is reachable.
     */
    suspend fun resolve(forceRefresh: Boolean = false): ServerConfig = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            current?.let { if (reachable(it)) return@withContext it }
            for (s in known) if (reachable(s)) { current = s; return@withContext s }
        }
        val fresh = refresh()
        for (s in fresh) if (reachable(s)) { current = s; return@withContext s }
        current?.let { return@withContext it } // keep last known; caller retries later
        throw java.io.IOException("سرور پیدا نشد")
    }

    private fun reachable(s: ServerConfig): Boolean = try {
        Http.pinned(s.pin).newCall(Request.Builder().url(s.url + "/healthz").build()).execute().use { it.isSuccessful }
    } catch (e: Exception) {
        Log.w(TAG, "server ${s.url} unreachable: ${e.message}")
        false
    }

    /** Fetches and verifies discovery.json; returns its servers (or empty). */
    fun refresh(): List<ServerConfig> {
        val lastIssued = prefs.getLong("issued_at", 0)
        for (u in urls) {
            try {
                val text = Http.public.newCall(Request.Builder().url(u).build()).execute().use {
                    if (!it.isSuccessful) throw java.io.IOException("HTTP ${it.code}")
                    it.body!!.string()
                }
                val payload = AbrakJson.decodeFromString(DiscoveryPayload.serializer(), Signed.verifyJson(text, keys))
                if (payload.v != 1) continue
                if (payload.issuedAt < lastIssued) {
                    Log.w(TAG, "ignoring older discovery from $u")
                    continue
                }
                val servers = payload.servers.filter { it.url.startsWith("https://") && it.pin.startsWith("sha256/") }
                    .map { ServerConfig(it.url.trimEnd('/'), it.pin) }
                if (servers.isEmpty()) continue
                prefs.edit()
                    .putLong("issued_at", payload.issuedAt)
                    .putString("servers", servers.joinToString("\n") { "${it.url} ${it.pin}" })
                    .apply()
                return servers
            } catch (e: Exception) {
                Log.w(TAG, "discovery from $u failed: ${e.message}")
            }
        }
        return emptyList()
    }

    companion object {
        private const val TAG = "AbrakDiscovery"
    }
}

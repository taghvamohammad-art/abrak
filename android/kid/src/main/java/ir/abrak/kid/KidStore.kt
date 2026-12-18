package ir.abrak.kid

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import ir.abrak.core.AbrakJson
import ir.abrak.core.Policy
import java.security.MessageDigest
import java.security.SecureRandom

/** Everything ابرک persists. Small, so SharedPreferences is enough. */
class KidStore(context: Context) {
    private val ctx = context.applicationContext
    private val p = ctx.getSharedPreferences("abrak_kid", Context.MODE_PRIVATE)

    var token: String?
        get() = p.getString("token", null)
        set(v) = p.edit().putString("token", v).apply()

    var deviceId: String?
        get() = p.getString("device_id", null)
        set(v) = p.edit().putString("device_id", v).apply()

    val paired: Boolean get() = token != null

    var policy: Policy?
        get() = p.getString("policy", null)?.let { runCatching { AbrakJson.decodeFromString(Policy.serializer(), it) }.getOrNull() }
        set(v) = p.edit().putString("policy", v?.let { AbrakJson.encodeToString(Policy.serializer(), it) }).apply()

    var maintenance: Boolean
        get() = p.getBoolean("maintenance", false)
        set(v) = p.edit().putBoolean("maintenance", v).apply()

    /** Apps installed at pairing time; anything newer needs the parent's OK. */
    var baseline: Set<String>
        get() = p.getStringSet("baseline", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("baseline", v).apply()

    var suspendedByUs: Set<String>
        get() = p.getStringSet("suspended", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("suspended", v).apply()

    var reported: Set<String>
        get() = p.getStringSet("reported", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("reported", v).apply()

    /** Until when (epoch ms) the parent allowed installing APK files on the phone. */
    var installUntil: Long
        get() = p.getLong("install_until", 0)
        set(v) = p.edit().putLong("install_until", v).apply()

    /** Policy version for which the parent lifted the full lock on the phone with the PIN. */
    var fullLockBypass: Long
        get() = p.getLong("full_lock_bypass", -1)
        set(v) = p.edit().putLong("full_lock_bypass", v).apply()

    /** Parent messages already shown as a notification. */
    var notifiedMessages: Set<String>
        get() = p.getStringSet("notified_messages", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("notified_messages", v).apply()

    var pendingRequestAt: Long
        get() = p.getLong("pending_request_at", 0)
        set(v) = p.edit().putLong("pending_request_at", v).apply()

    // ---- parent PIN (salted SHA-256; only for unlocking settings on the phone) ----

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        p.edit().putString("pin_salt", salt).putString("pin_hash", hash(salt + pin)).apply()
    }

    /**
     * Wrong PINs: after 5 in a row the PIN can't be tried for 1 minute, then
     * 2, 4… up to 30 minutes per further miss, so a 4-digit PIN can't be
     * found by trying them all. A right PIN clears it.
     */
    fun pinLockedUntil(): Long = p.getLong("pin_locked_until", 0)

    /** Records a try; returns true if the PIN was right. */
    fun tryPin(pin: String): Boolean {
        if (System.currentTimeMillis() < pinLockedUntil()) return false
        if (checkPin(pin)) {
            p.edit().putInt("pin_fails", 0).putLong("pin_locked_until", 0).apply()
            return true
        }
        val fails = p.getInt("pin_fails", 0) + 1
        val e = p.edit().putInt("pin_fails", fails)
        if (fails >= 5) {
            val minutes = minOf(30L, 1L shl minOf(fails - 5, 5))
            e.putLong("pin_locked_until", System.currentTimeMillis() + minutes * 60_000)
        }
        e.apply()
        return false
    }

    fun checkPin(pin: String): Boolean {
        val salt = p.getString("pin_salt", null) ?: return false
        return MessageDigest.isEqual(hash(salt + pin).toByteArray(), (p.getString("pin_hash", "") ?: "").toByteArray())
    }

    private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    // ---- usage never decreases within a day ----

    fun recordUsed(date: String, minutes: Int): Int {
        val key = "used_$date"
        val v = maxOf(p.getInt(key, 0), minutes)
        val e = p.edit().putInt(key, v)
        // Drop keys older than today so prefs don't grow forever.
        p.all.keys.filter { it.startsWith("used_") && it != key }.forEach { e.remove(it) }
        e.apply()
        return v
    }

    // ---- trusted time: server time + monotonic clock, valid until reboot ----

    fun syncTime(serverMs: Long) {
        p.edit()
            .putLong("t_server", serverMs)
            .putLong("t_elapsed", SystemClock.elapsedRealtime())
            .putInt("t_boot", bootCount())
            .apply()
    }

    /** Server-anchored now if synced during this boot, otherwise the system clock. */
    /**
     * "Parents watching" windows (server ms), kept for two days so their time
     * stays out of the child's count even after one has ended.
     */
    fun noteFreeWindow(from: Long, until: Long) {
        if (from <= 0 || until <= from) return
        if ((from to until) in freeWindows()) return // already kept; tick() calls this every 15 s
        val keep = freeWindows().filter { it.first != from && it.second > System.currentTimeMillis() - 2 * 86_400_000L } + (from to until)
        p.edit().putString("free_windows", keep.joinToString(",") { "${it.first}:${it.second}" }).apply()
    }

    fun freeWindows(): List<Pair<Long, Long>> =
        p.getString("free_windows", "").orEmpty().split(',').mapNotNull {
            val a = it.split(':')
            val f = a.getOrNull(0)?.toLongOrNull()
            val u = a.getOrNull(1)?.toLongOrNull()
            if (f != null && u != null) f to u else null
        }

    fun trustedNow(): Long {
        val server = p.getLong("t_server", 0)
        if (server > 0 && p.getInt("t_boot", -1) == bootCount()) {
            val elapsed = SystemClock.elapsedRealtime() - p.getLong("t_elapsed", 0)
            if (elapsed >= 0) return server + elapsed
        }
        return System.currentTimeMillis()
    }

    private fun bootCount(): Int = runCatching {
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT)
    }.getOrDefault(-1)

    fun clearPairing() {
        p.edit().remove("token").remove("device_id").remove("policy").remove("baseline")
            .remove("reported").remove("pending_request_at").remove("full_lock_bypass")
            .remove("notified_messages").apply()
    }
}

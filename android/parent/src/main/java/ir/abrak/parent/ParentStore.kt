package ir.abrak.parent

import android.content.Context
import ir.abrak.core.RegisterResponse

/** Everything کودک‌بان persists. The token is the only secret; backups are off in the manifest. */
class ParentStore(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("kodakban", Context.MODE_PRIVATE)

    val token: String? get() = p.getString("token", null)
    val registered: Boolean get() = token != null
    var parentName: String
        get() = p.getString("name", "") ?: ""
        set(v) = p.edit().putString("name", v).apply()

    fun saveRegistration(r: RegisterResponse, name: String) {
        p.edit().putString("token", r.token).putString("parent_id", r.parentId)
            .putString("family_id", r.familyId).putString("name", name).apply()
    }

    /** Requests and alerts the parent has already seen or been notified about. */
    var seenRequests: Set<String>
        get() = p.getStringSet("seen_requests", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("seen_requests", v).apply()

    var seenAlerts: Set<String>
        get() = p.getStringSet("seen_alerts", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("seen_alerts", v).apply()

    var seenMessages: Set<String>
        get() = p.getStringSet("seen_messages", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("seen_messages", v).apply()

    /** Keep a live connection in the background for instant notifications. */
    var instant: Boolean
        get() = p.getBoolean("instant", true)
        set(v) = p.edit().putBoolean("instant", v).apply()

    var lastUpdateCheck: Long
        get() = p.getLong("last_update_check", 0)
        set(v) = p.edit().putLong("last_update_check", v).apply()

    fun clear() {
        p.edit().clear().apply()
    }
}

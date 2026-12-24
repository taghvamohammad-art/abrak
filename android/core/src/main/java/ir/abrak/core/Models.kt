package ir.abrak.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Shared JSON settings: tolerant of fields added by newer servers. */
val AbrakJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true // Go encodes empty slices as null
}

// ---- rules / policy (mirror of server/internal/model) ----

@Serializable
data class Schedule(
    val name: String = "",
    val kind: String = "custom",
    val days: List<Int> = emptyList(),
    val start: String,
    val end: String,
)

object AppMode {
    const val ALLOW = "allow"
    const val LIMIT = "limit"
    const val BLOCK = "block"
    const val ALWAYS = "always"
}

@Serializable
data class AppRule(
    @SerialName("package") val pkg: String,
    val label: String = "",
    val mode: String = AppMode.ALLOW,
    @SerialName("limit_min") val limitMin: Int = 0,
)

@Serializable
data class Rules(
    @SerialName("daily_limit_min") val dailyLimitMin: Int = 180,
    val schedules: List<Schedule> = emptyList(),
    val apps: List<AppRule> = emptyList(),
    val locked: Boolean = false,
    @SerialName("internet_blocked") val internetBlocked: Boolean = false,
    @SerialName("approve_new_apps") val approveNewApps: Boolean = true,
    @SerialName("block_vpn_apps") val blockVpnApps: Boolean = true,
    /** Phone pinned to ابرک: only chat with the parents and calls to [contacts]. */
    @SerialName("full_lock") val fullLock: Boolean = false,
    val contacts: List<Contact> = emptyList(),
)

@Serializable
data class Contact(val name: String = "", val phone: String)

@Serializable
data class ChatMessage(
    val id: String,
    @SerialName("child_id") val childId: String = "",
    /** "child" or "parent" */
    val from: String,
    val author: String = "",
    /** The text, or a picture's optional caption. */
    val text: String = "",
    /** Which parent wrote it; tells "mine" apart in the parents' own chat. */
    @SerialName("parent_id") val parentId: String = "",
    /** Id of an attached picture; empty for a plain text. */
    val photo: String = "",
    /** Id of a voice message (AAC in MP4) and its length in ms. */
    val voice: String = "",
    @SerialName("voice_ms") val voiceMs: Int = 0,
    /** Id of an attached file or video, its name, size and type. */
    val file: String = "",
    @SerialName("file_name") val fileName: String = "",
    @SerialName("file_size") val fileSize: Long = 0,
    @SerialName("file_mime") val fileMime: String = "",
    /** The message this one answers. */
    @SerialName("reply_to") val replyTo: String = "",
    val edited: Boolean = false,
    /** Deleted by its writer: nothing left to show but the fact. */
    val deleted: Boolean = false,
    /** who → emoji; who is "child" or a parent's id. */
    val reactions: Map<String, String> = emptyMap(),
    val created: String = "",
    val read: Boolean = false,
) {
    val isVideo: Boolean get() = file.isNotEmpty() && fileMime.startsWith("video/")
}

/** One line for notifications and pop-ups: "📷 عکس" for a picture without caption. */
val ChatMessage.preview: String
    get() = when {
        deleted -> "پیام حذف‌شده"
        photo.isNotEmpty() -> "📷 " + text.ifBlank { "عکس" }
        voice.isNotEmpty() -> "🎤 پیام صوتی"
        isVideo -> "🎬 " + text.ifBlank { "ویدیو" }
        file.isNotEmpty() -> "📎 " + fileName.ifBlank { "فایل" }
        else -> text
    }

@Serializable
data class Policy(
    val version: Long,
    @SerialName("child_name") val childName: String = "",
    @SerialName("birth_year") val birthYear: Int = 0,
    /** "tv" when this device is the family TV. */
    val kind: String = "",
    val timezone: String = "Asia/Tehran",
    val date: String,
    @SerialName("today_extra_min") val todayExtraMin: Int = 0,
    val rules: Rules = Rules(),
    @SerialName("server_time") val serverTime: Long = 0,
    /** The parent turned down a time request on [date]: no more asking that day. */
    @SerialName("requests_closed") val requestsClosed: Boolean = false,
    /** The family's parents, for the child's in-app call buttons. */
    val parents: List<PolicyParent> = emptyList(),
    /** "Parents watching" (unix ms, server clock): no limits, time not counted. */
    @SerialName("free_from") val freeFrom: Long = 0,
    @SerialName("free_until") val freeUntil: Long = 0,
)

// ---- parent API ----

@Serializable
data class DeviceSummary(
    val id: String,
    val model: String = "",
    val mode: String = "",
    val online: Boolean = false,
    @SerialName("last_seen") val lastSeen: String = "",
    @SerialName("policy_applied") val policyApplied: Boolean = false,
    val foreground: String = "",
    val battery: Int = -1,
    @SerialName("permissions_ok") val permissionsOk: Boolean = true,
    @SerialName("app_version") val appVersion: Int = 0,
    val labels: Map<String, String> = emptyMap(),
    /** Last answer to "where is it now?". */
    val location: DeviceLocation? = null,
)

@Serializable
data class DeviceLocation(
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    @SerialName("accuracy_m") val accuracyM: Double = 0.0,
    val provider: String = "",
    val at: String = "",
    /** When the phone last answered, with a fix or not. */
    val checked: String = "",
    /** "permission", "off" or "nofix" when the last try failed (lat/lon then are the previous fix, if any). */
    val error: String = "",
) {
    val hasFix: Boolean get() = lat != 0.0 || lon != 0.0
}

@Serializable
data class LocateReply(val online: Boolean = false, val devices: Int = 0)

@Serializable
data class ChildSummary(
    val id: String,
    val name: String,
    @SerialName("birth_year") val birthYear: Int = 0,
    /** "tv" for a shared TV, empty for a child. */
    val kind: String = "",
    @SerialName("limit_min") val limitMin: Int = 0,
    @SerialName("used_min") val usedMin: Int = 0,
    @SerialName("remaining_min") val remainingMin: Int = 0,
    val locked: Boolean = false,
    @SerialName("internet_blocked") val internetBlocked: Boolean = false,
    @SerialName("full_lock") val fullLock: Boolean = false,
    @SerialName("policy_version") val policyVersion: Long = 0,
    val devices: List<DeviceSummary> = emptyList(),
    @SerialName("unread_messages") val unreadMessages: Int = 0,
    /** Parents watching until (unix ms); 0 when not. */
    @SerialName("free_until") val freeUntil: Long = 0,
)

@Serializable
data class InstalledApp(
    @SerialName("package") val pkg: String,
    val label: String = "",
    val system: Boolean = false,
)

@Serializable
data class ChildDetail(
    val id: String,
    val name: String,
    @SerialName("birth_year") val birthYear: Int = 0,
    /** "tv" for a shared TV, empty for a child. */
    val kind: String = "",
    @SerialName("limit_min") val limitMin: Int = 0,
    @SerialName("used_min") val usedMin: Int = 0,
    @SerialName("remaining_min") val remainingMin: Int = 0,
    val locked: Boolean = false,
    @SerialName("internet_blocked") val internetBlocked: Boolean = false,
    @SerialName("full_lock") val fullLock: Boolean = false,
    @SerialName("policy_version") val policyVersion: Long = 0,
    val devices: List<DeviceSummary> = emptyList(),
    @SerialName("unread_messages") val unreadMessages: Int = 0,
    val rules: Rules = Rules(),
    val installed: List<InstalledApp> = emptyList(),
    @SerialName("today_apps") val todayApps: Map<String, Int> = emptyMap(),
    /** Parents watching until (unix ms); 0 when not. */
    @SerialName("free_until") val freeUntil: Long = 0,
)

@Serializable
data class DayUsageEntry(
    val date: String,
    @SerialName("used_min") val usedMin: Int = 0,
    val apps: Map<String, Int> = emptyMap(),
    @SerialName("limit_min") val limitMin: Int = 0,
)

@Serializable
data class TimeRequest(
    val id: String,
    @SerialName("child_id") val childId: String,
    val minutes: Int,
    val reason: String = "",
    val status: String,
    val granted: Int = 0,
    val created: String = "",
)

@Serializable
data class Alert(
    val id: String,
    @SerialName("child_id") val childId: String,
    val type: String,
    val detail: String = "",
    val created: String = "",
    val acked: Boolean = false,
)

@Serializable
data class Family(val id: String, val name: String = "", val timezone: String = "Asia/Tehran")

@Serializable
data class FamilyOverview(
    val family: Family,
    val children: List<ChildSummary> = emptyList(),
    @SerialName("pending_requests") val pendingRequests: List<TimeRequest> = emptyList(),
    @SerialName("unacked_alerts") val unackedAlerts: Int = 0,
    val parents: List<ParentInfo> = emptyList(),
    /** This phone's parent ID. */
    val me: String = "",
    /** This parent owns the server and may create codes for new families. */
    val owner: Boolean = false,
    /** The family's admin (its first parent): only they remove parents or a child's phone. */
    val admin: String = "",
    /** Unread messages from the other parents in the parents' chat. */
    @SerialName("parents_unread") val parentsUnread: Int = 0,
)

@Serializable
data class ParentInfo(val id: String, val name: String = "", val created: String = "")

@Serializable
data class InviteCode(val code: String, val expires: String)

@Serializable
data class ServerVersion(
    val version: String = "",
    @SerialName("version_code") val versionCode: Int = 0,
    val available: ServerRelease? = null,
    @SerialName("can_update") val canUpdate: Boolean = false,
)

@Serializable
data class ServerRelease(
    @SerialName("version_name") val versionName: String,
    @SerialName("version_code") val versionCode: Int,
    val notes: String = "",
)

@Serializable
data class RegisterResponse(
    val token: String,
    @SerialName("parent_id") val parentId: String,
    @SerialName("family_id") val familyId: String,
)

@Serializable
data class PairingCode(val code: String, val expires: String)

// ---- device API ----

@Serializable
data class PairResponse(
    val token: String,
    @SerialName("device_id") val deviceId: String,
    val policy: Policy,
)

@Serializable
data class Heartbeat(
    @SerialName("policy_version") val policyVersion: Long,
    val date: String,
    @SerialName("used_min") val usedMin: Int,
    val apps: Map<String, Int>,
    val foreground: String = "",
    val battery: Int = -1,
    @SerialName("permissions_ok") val permissionsOk: Boolean,
    @SerialName("device_time") val deviceTime: Long,
    @SerialName("app_version") val appVersion: Int,
    val mode: String,
    /** Names for the packages in [apps] and [foreground]. */
    val labels: Map<String, String> = emptyMap(),
    /** This version confirms what it applied (the PIN, uninstalls) on the next heartbeat. */
    val acks: Boolean = true,
    @SerialName("pin_applied") val pinApplied: Boolean = false,
    /** This ابرک runs on a TV. */
    val tv: Boolean = false,
    val uninstalled: List<String> = emptyList(),
)

@Serializable
data class HeartbeatResponse(
    @SerialName("server_time") val serverTime: Long,
    @SerialName("policy_version") val policyVersion: Long,
    /** A parent asked this phone to update ابرک now. */
    val update: Boolean = false,
    /** A new parent-mode PIN set from کودک‌بان (delivered once). */
    @SerialName("new_pin") val newPin: String = "",
    /** Apps a parent asked to remove from this phone. */
    val uninstall: List<String> = emptyList(),
)

@Serializable
data class DeviceUpdateReply(
    /** The phone is connected and starts at once; otherwise on its next check-in. */
    val online: Boolean = false,
)

@Serializable
data class ServerEvent(
    val type: String,
    val version: Long = 0,
    @SerialName("child_id") val childId: String = "",
    // Voice calls: "call" rings, "call_signal" carries kind + data.
    @SerialName("call_id") val callId: String = "",
    val kind: String = "",
    val data: kotlinx.serialization.json.JsonElement? = null,
    val name: String = "",
    val ice: List<IceServer> = emptyList(),
    /** typing: the parent who is typing (their own app ignores it). */
    val by: String = "",
)

/** One STUN/TURN server for a call (credentials are short-lived). */
@Serializable
data class IceServer(val urls: List<String> = emptyList(), val username: String = "", val credential: String = "")

@Serializable
data class StartedCall(@SerialName("call_id") val callId: String, @SerialName("ice_servers") val iceServers: List<IceServer> = emptyList())

@Serializable
data class PolicyParent(val id: String, val name: String = "")

// ---- signed files ----

@Serializable
data class Envelope(val payload: String, val sig: String, @SerialName("key_id") val keyId: String = "")

@Serializable
data class DiscoveryServer(val url: String, val pin: String)

@Serializable
data class DiscoveryPayload(
    val v: Int,
    @SerialName("issued_at") val issuedAt: Long,
    val servers: List<DiscoveryServer>,
)

@Serializable
data class UpdateFile(val url: String, val sha256: String, val size: Long)

@Serializable
data class UpdatePatch(
    @SerialName("from_version_code") val fromVersionCode: Int,
    @SerialName("from_sha256") val fromSha256: String,
    val url: String,
    val sha256: String,
    val size: Long,
)

@Serializable
data class UpdateRelease(
    @SerialName("version_code") val versionCode: Int,
    @SerialName("version_name") val versionName: String = "",
    @SerialName("min_sdk") val minSdk: Int = 26,
    val notes: String = "",
    val apk: UpdateFile,
    val patches: List<UpdatePatch> = emptyList(),
)

@Serializable
data class UpdateIndex(
    val v: Int,
    @SerialName("issued_at") val issuedAt: Long,
    val apps: Map<String, UpdateRelease> = emptyMap(),
)

const val KIND_TV = "tv"
val ChildSummary.isTv get() = kind == KIND_TV
val ChildDetail.isTv get() = kind == KIND_TV
val Policy.isTv get() = kind == KIND_TV

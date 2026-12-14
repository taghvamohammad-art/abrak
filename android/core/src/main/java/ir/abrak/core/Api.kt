package ir.abrak.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Non-2xx answer from the server. [code] 401 means the token is no longer valid. */
class ApiException(val code: Int, message: String) : IOException(message)

@Serializable
private data class ErrorBody(val error: String = "")

/** Thin JSON-over-HTTPS client shared by both apps. */
open class ApiClient(private val server: ServerConfig, private val token: String?) {
    private val client = Http.pinned(server.pin)
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    protected suspend fun <T> call(method: String, path: String, body: JsonElement?, ser: KSerializer<T>?): T? =
        withContext(Dispatchers.IO) {
            val rb = when {
                body != null -> body.toString().toRequestBody(jsonType)
                method == "GET" || method == "DELETE" -> null
                else -> "{}".toRequestBody(jsonType)
            }
            val req = Request.Builder().url(server.url + path).method(method, rb).apply {
                token?.let { header("Authorization", "Bearer $it") }
            }.build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = runCatching { AbrakJson.decodeFromString(ErrorBody.serializer(), text).error }.getOrNull()
                    throw ApiException(resp.code, msg?.ifBlank { null } ?: "HTTP ${resp.code}")
                }
                if (ser == null || text.isBlank()) null else AbrakJson.decodeFromString(ser, text)
            }
        }

    /** Uploads raw bytes (a picture) and decodes the JSON answer. */
    protected suspend fun <T> postBytes(path: String, bytes: ByteArray, mime: String, ser: KSerializer<T>): T =
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url(server.url + path).post(bytes.toRequestBody(mime.toMediaType())).apply {
                token?.let { header("Authorization", "Bearer $it") }
            }.build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = runCatching { AbrakJson.decodeFromString(ErrorBody.serializer(), text).error }.getOrNull()
                    throw ApiException(resp.code, msg?.ifBlank { null } ?: "HTTP ${resp.code}")
                }
                AbrakJson.decodeFromString(ser, text)
            }
        }

    /** Downloads raw bytes (a picture). */
    protected suspend fun getBytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(server.url + path).get().apply {
            token?.let { header("Authorization", "Bearer $it") }
        }.build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException(resp.code, "HTTP ${resp.code}")
            resp.body?.bytes() ?: ByteArray(0)
        }
    }

    protected suspend fun <T> get(path: String, ser: KSerializer<T>): T = call("GET", path, null, ser)!!
    protected suspend fun <T> post(path: String, body: JsonElement?, ser: KSerializer<T>): T = call("POST", path, body, ser)!!
    protected suspend fun send(method: String, path: String, body: JsonElement?) {
        call<Unit>(method, path, body, null)
    }

    /**
     * Server-Sent Events. Emits each event; completes when the connection
     * drops (callers reconnect with backoff).
     */
    fun events(path: String): Flow<ServerEvent> = flow {
        val sseClient = client.newBuilder().readTimeout(70, TimeUnit.SECONDS).build()
        val req = Request.Builder().url(server.url + path)
            .header("Accept", "text/event-stream")
            .apply { token?.let { header("Authorization", "Bearer $it") } }
            .build()
        val call = sseClient.newCall(req)
        // A blocking read doesn't notice coroutine cancellation; cancel the call instead.
        val handle = currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) throw ApiException(resp.code, "HTTP ${resp.code}")
                val src = resp.body!!.source()
                while (true) {
                    val line = src.readUtf8Line() ?: break
                    if (line.startsWith("data: ")) {
                        val ev = runCatching {
                            AbrakJson.decodeFromString(ServerEvent.serializer(), line.removePrefix("data: "))
                        }.getOrNull()
                        if (ev != null) emit(ev)
                    }
                }
            }
        } finally {
            handle?.dispose()
        }
    }.flowOn(Dispatchers.IO)
}

private fun signalBody(kind: String, data: kotlinx.serialization.json.JsonElement?): JsonObject = buildJsonObject {
    put("kind", kind)
    if (data != null) put("data", data)
}

private fun enc(s: String): String = java.net.URLEncoder.encode(s.trim(), "UTF-8")

private fun replyQ(replyTo: String?): String = if (replyTo.isNullOrEmpty()) "" else "&reply_to=${enc(replyTo)}"

private fun obj(vararg pairs: Pair<String, Any?>): JsonObject = buildJsonObject {
    for ((k, v) in pairs) when (v) {
        null -> {}
        is String -> put(k, v)
        is Int -> put(k, v)
        is Long -> put(k, v)
        is Double -> put(k, v)
        is Boolean -> put(k, v)
        is JsonElement -> put(k, v)
        else -> error("unsupported $v")
    }
}

/** API used by کودک‌بان. */
class ParentApi(server: ServerConfig, token: String?) : ApiClient(server, token) {
    suspend fun register(setupCode: String, name: String, familyName: String? = null): RegisterResponse =
        post(
            "/api/v1/parent/register",
            obj("setup_code" to setupCode, "name" to name, "family_name" to familyName?.ifBlank { null }),
            RegisterResponse.serializer(),
        )

    suspend fun family(): FamilyOverview = get("/api/v1/family", FamilyOverview.serializer())

    /** Code for another parent of this family, or (owner only) for a new separate family. */
    suspend fun invite(newFamily: Boolean = false): InviteCode =
        post("/api/v1/family/invite", obj("new_family" to newFamily), InviteCode.serializer())

    suspend fun deleteParent(id: String) = send("DELETE", "/api/v1/parents/$id", null)

    /** Server owner only. [check] syncs the update index on the server first. */
    suspend fun serverVersion(check: Boolean = false): ServerVersion =
        get("/api/v1/server/version" + if (check) "?check=1" else "", ServerVersion.serializer())

    /** Server owner only: installs the newer server and restarts it (a short disconnect follows). */
    suspend fun updateServer() = send("POST", "/api/v1/server/update", null)
    suspend fun createChild(name: String, birthYear: Int, dailyLimitMin: Int, kind: String = ""): ChildSummary =
        post(
            "/api/v1/children",
            obj("name" to name, "birth_year" to birthYear, "daily_limit_min" to dailyLimitMin, "kind" to kind),
            ChildSummary.serializer(),
        )

    suspend fun child(id: String): ChildDetail = get("/api/v1/children/$id", ChildDetail.serializer())
    suspend fun updateChild(id: String, name: String? = null, birthYear: Int? = null): ChildSummary =
        call("PATCH", "/api/v1/children/$id", obj("name" to name, "birth_year" to birthYear), ChildSummary.serializer())!!

    /** Recorded days, newest first (the server keeps 90). */
    suspend fun usage(id: String): List<DayUsageEntry> =
        get("/api/v1/children/$id/usage", ListSerializer(DayUsageEntry.serializer()))

    suspend fun putRules(id: String, rules: Rules): ChildSummary =
        call("PUT", "/api/v1/children/$id/rules", AbrakJson.encodeToJsonElement(Rules.serializer(), rules), ChildSummary.serializer())!!

    suspend fun adjust(id: String, minutes: Int): ChildSummary =
        post("/api/v1/children/$id/adjust", obj("minutes" to minutes), ChildSummary.serializer())

    /** "Parents watching" for [minutes] (0 ends it): no limits, not the child's time. */
    suspend fun parentsWatching(id: String, minutes: Int): ChildSummary =
        post("/api/v1/children/$id/free", obj("minutes" to minutes), ChildSummary.serializer())

    suspend fun lock(id: String, on: Boolean): ChildSummary =
        post("/api/v1/children/$id/lock", obj("on" to on), ChildSummary.serializer())

    suspend fun internet(id: String, blocked: Boolean): ChildSummary =
        post("/api/v1/children/$id/internet", obj("blocked" to blocked), ChildSummary.serializer())

    suspend fun fullLock(id: String, on: Boolean): ChildSummary =
        post("/api/v1/children/$id/full-lock", obj("on" to on), ChildSummary.serializer())

    suspend fun messages(childId: String): List<ChatMessage> =
        get("/api/v1/children/$childId/messages", ListSerializer(ChatMessage.serializer()))

    suspend fun sendMessage(childId: String, text: String, replyTo: String? = null): ChatMessage =
        post("/api/v1/children/$childId/messages", obj("text" to text, "reply_to" to replyTo), ChatMessage.serializer())
    suspend fun editMessage(childId: String, id: String, text: String): ChatMessage =
        call("PATCH", "/api/v1/children/$childId/messages/$id", obj("text" to text), ChatMessage.serializer())!!
    suspend fun deleteMessage(childId: String, id: String) = send("DELETE", "/api/v1/children/$childId/messages/$id", null)
    suspend fun react(childId: String, id: String, emoji: String): ChatMessage =
        post("/api/v1/children/$childId/messages/$id/react", obj("emoji" to emoji), ChatMessage.serializer())
    suspend fun typing(childId: String) = send("POST", "/api/v1/children/$childId/typing", null)
    suspend fun sendFile(childId: String, bytes: ByteArray, name: String, mime: String, caption: String = "", replyTo: String? = null): ChatMessage =
        postBytes("/api/v1/children/$childId/files?name=${enc(name)}&text=${enc(caption)}${replyQ(replyTo)}", bytes, mime, ChatMessage.serializer())
    suspend fun file(childId: String, fileId: String): ByteArray = getBytes("/api/v1/children/$childId/files/$fileId")
    /** A new parent-mode PIN for a phone or TV (when it was forgotten). */
    suspend fun setDevicePin(deviceId: String, pin: String) = send("POST", "/api/v1/devices/$deviceId/pin", obj("pin" to pin))
    /** Removes an app from the child's phones (ابرک does it as device owner). */
    suspend fun uninstallApp(childId: String, pkg: String) = send("POST", "/api/v1/children/$childId/uninstall", obj("pkg" to pkg))

    suspend fun readMessages(childId: String) = send("POST", "/api/v1/children/$childId/messages/read", null)
    suspend fun sendPhoto(childId: String, jpeg: ByteArray, caption: String = "", replyTo: String? = null): ChatMessage =
        postBytes("/api/v1/children/$childId/photos?text=${enc(caption)}${replyQ(replyTo)}", jpeg, "image/jpeg", ChatMessage.serializer())
    suspend fun photo(childId: String, photoId: String): ByteArray = getBytes("/api/v1/children/$childId/photos/$photoId")
    suspend fun sendVoice(childId: String, m4a: ByteArray, ms: Int, replyTo: String? = null): ChatMessage =
        postBytes("/api/v1/children/$childId/voices?ms=$ms${replyQ(replyTo)}", m4a, "audio/mp4", ChatMessage.serializer())
    suspend fun voice(childId: String, voiceId: String): ByteArray = getBytes("/api/v1/children/$childId/voices/$voiceId")

    suspend fun pairing(id: String): PairingCode = post("/api/v1/children/$id/pairing", null, PairingCode.serializer())
    suspend fun deleteDevice(id: String) = send("DELETE", "/api/v1/devices/$id", null)
    suspend fun startCall(childId: String): StartedCall = post("/api/v1/children/$childId/calls", null, StartedCall.serializer())
    suspend fun renameMe(name: String) = send("PATCH", "/api/v1/parent/me", obj("name" to name))
    suspend fun callParent(parentId: String): StartedCall = post("/api/v1/parents/$parentId/calls", null, StartedCall.serializer())
    suspend fun callSignal(callId: String, kind: String, data: kotlinx.serialization.json.JsonElement?) =
        send("POST", "/api/v1/calls/$callId/signal", signalBody(kind, data))
    suspend fun locate(childId: String): LocateReply = post("/api/v1/children/$childId/locate", null, LocateReply.serializer())
    suspend fun updateDevice(id: String): DeviceUpdateReply =
        post("/api/v1/devices/$id/update", null, DeviceUpdateReply.serializer())
    suspend fun approve(requestId: String, minutes: Int): TimeRequest =
        post("/api/v1/requests/$requestId/approve", obj("minutes" to minutes), TimeRequest.serializer())

    suspend fun deny(requestId: String): TimeRequest = post("/api/v1/requests/$requestId/deny", null, TimeRequest.serializer())
    suspend fun alerts(): List<Alert> = get("/api/v1/alerts", ListSerializer(Alert.serializer()))
    suspend fun ackAlert(id: String) = send("POST", "/api/v1/alerts/$id/ack", null)
    fun parentEvents(): Flow<ServerEvent> = events("/api/v1/parent/events")
}

/** API used by ابرک. */
class DeviceApi(server: ServerConfig, token: String?) : ApiClient(server, token) {
    suspend fun pair(code: String, model: String, sdk: Int, mode: String): PairResponse =
        post("/api/v1/device/pair", obj("code" to code, "model" to model, "android_sdk" to sdk, "mode" to mode), PairResponse.serializer())

    suspend fun policy(): Policy = get("/api/v1/device/policy", Policy.serializer())
    suspend fun heartbeat(hb: Heartbeat): HeartbeatResponse =
        post("/api/v1/device/heartbeat", AbrakJson.encodeToJsonElement(Heartbeat.serializer(), hb), HeartbeatResponse.serializer())

    suspend fun requestTime(minutes: Int, reason: String): TimeRequest =
        post("/api/v1/device/requests", obj("minutes" to minutes, "reason" to reason), TimeRequest.serializer())

    suspend fun alert(type: String, detail: String) = send("POST", "/api/v1/device/alerts", obj("type" to type, "detail" to detail))
    suspend fun reportApps(apps: List<InstalledApp>) = send(
        "PUT", "/api/v1/device/apps",
        buildJsonObject { put("apps", AbrakJson.encodeToJsonElement(ListSerializer(InstalledApp.serializer()), apps)) },
    )

    suspend fun messages(): List<ChatMessage> = get("/api/v1/device/messages", ListSerializer(ChatMessage.serializer()))
    suspend fun sendMessage(text: String, replyTo: String? = null): ChatMessage =
        post("/api/v1/device/messages", obj("text" to text, "reply_to" to replyTo), ChatMessage.serializer())
    suspend fun editMessage(id: String, text: String): ChatMessage =
        call("PATCH", "/api/v1/device/messages/$id", obj("text" to text), ChatMessage.serializer())!!
    suspend fun deleteMessage(id: String) = send("DELETE", "/api/v1/device/messages/$id", null)
    suspend fun react(id: String, emoji: String): ChatMessage =
        post("/api/v1/device/messages/$id/react", obj("emoji" to emoji), ChatMessage.serializer())
    suspend fun typing() = send("POST", "/api/v1/device/typing", null)
    suspend fun sendFile(bytes: ByteArray, name: String, mime: String, caption: String = "", replyTo: String? = null): ChatMessage =
        postBytes("/api/v1/device/files?name=${enc(name)}&text=${enc(caption)}${replyQ(replyTo)}", bytes, mime, ChatMessage.serializer())
    suspend fun file(fileId: String): ByteArray = getBytes("/api/v1/device/files/$fileId")

    suspend fun readMessages() = send("POST", "/api/v1/device/messages/read", null)
    suspend fun sendPhoto(jpeg: ByteArray, caption: String = "", replyTo: String? = null): ChatMessage =
        postBytes("/api/v1/device/photos?text=${enc(caption)}${replyQ(replyTo)}", jpeg, "image/jpeg", ChatMessage.serializer())
    suspend fun photo(photoId: String): ByteArray = getBytes("/api/v1/device/photos/$photoId")
    suspend fun sendVoice(m4a: ByteArray, ms: Int, replyTo: String? = null): ChatMessage =
        postBytes("/api/v1/device/voices?ms=$ms${replyQ(replyTo)}", m4a, "audio/mp4", ChatMessage.serializer())
    suspend fun voice(voiceId: String): ByteArray = getBytes("/api/v1/device/voices/$voiceId")
    suspend fun sendLocation(lat: Double, lon: Double, accuracyM: Double, provider: String, timeMs: Long) = send(
        "POST", "/api/v1/device/location",
        obj("lat" to lat, "lon" to lon, "accuracy_m" to accuracyM, "provider" to provider, "time" to timeMs),
    )
    suspend fun startCall(parentId: String): StartedCall =
        post("/api/v1/device/calls", obj("parent_id" to parentId), StartedCall.serializer())
    suspend fun callSignal(callId: String, kind: String, data: kotlinx.serialization.json.JsonElement?) =
        send("POST", "/api/v1/device/calls/$callId/signal", signalBody(kind, data))
    suspend fun sendLocationError(reason: String) = send("POST", "/api/v1/device/location", obj("error" to reason))

    fun deviceEvents(): Flow<ServerEvent> = events("/api/v1/device/events")
}

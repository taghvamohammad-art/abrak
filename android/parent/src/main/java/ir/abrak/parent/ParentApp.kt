package ir.abrak.parent

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import ir.abrak.core.ApiException
import ir.abrak.core.ChildDetail
import ir.abrak.core.Discovery
import ir.abrak.core.FamilyOverview
import ir.abrak.core.ParentApi
import ir.abrak.core.ServerConfig
import ir.abrak.core.ServerEvent
import ir.abrak.core.UpdateRelease
import ir.abrak.core.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

data class ParentState(
    val registered: Boolean = false,
    /** True right after the server rejected our token (parent removed, server reset). */
    val revoked: Boolean = false,
    val overview: FamilyOverview? = null,
    val loading: Boolean = false,
    val offline: Boolean = false,
    val update: UpdateRelease? = null,
)

/** Application singleton: wiring, the dashboard state and the live (SSE) connection. */
class ParentApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var store: ParentStore
    lateinit var discovery: Discovery
    lateinit var updater: Updater

    private val _state = MutableStateFlow(ParentState())
    val state: StateFlow<ParentState> = _state

    private val _events = MutableSharedFlow<ServerEvent>(extraBufferCapacity = 32)

    /** Hints from the server ("status", "request", "alert"); screens reload what they show. */
    val events: SharedFlow<ServerEvent> = _events

    private val _details = MutableStateFlow<Map<String, ChildDetail>>(emptyMap())

    /** Last loaded detail (rules, installed apps, today's usage) per child. */
    val details: StateFlow<Map<String, ChildDetail>> = _details

    suspend fun loadChild(id: String): ChildDetail {
        val d = call { it.child(id) }
        _details.update { it + (id to d) }
        return d
    }

    /** True while the activity is visible; the background worker stays quiet then. */
    @Volatile
    var foreground = false
        private set
    private var live: Job? = null
    private val rediscover = Mutex()

    override fun onCreate() {
        super.onCreate()
        store = ParentStore(this)
        discovery = Discovery(this)
        updater = Updater(this, versionCode()) { discovery.current }
        Notifier.createChannels(this)
        _state.value = ParentState(registered = store.registered)
        if (store.registered) CheckWorker.schedule(this)
    }

    /**
     * Runs one API call. A rejected token signs the app out; a network
     * failure re-runs discovery in the background (the server may have moved)
     * so the next attempt can succeed. Calls are never retried here because
     * some of them (adjust, approve) are not idempotent.
     */
    suspend fun <T> call(block: suspend (ParentApi) -> T): T {
        val server = discovery.current ?: discovery.resolve()
        try {
            return block(ParentApi(server, store.token))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.code == 401 && store.registered) signedOut()
            throw e
        } catch (e: Exception) {
            if (rediscover.tryLock()) {
                scope.launch {
                    try {
                        runCatching { discovery.resolve() }
                    } finally {
                        rediscover.unlock()
                    }
                }
            }
            throw e
        }
    }

    suspend fun register(setupCode: String, name: String, familyName: String, manual: ServerConfig?) {
        if (manual != null) discovery.setManual(manual)
        val server = manual ?: discovery.resolve()
        val r = ParentApi(server, null).register(setupCode, name, familyName)
        store.saveRegistration(r, name)
        _state.value = ParentState(registered = true)
        CheckWorker.schedule(this)
        if (store.instant) LiveService.start(this)
        refresh()
    }

    /** Reloads the dashboard. Returns false when the server couldn't be reached. */
    suspend fun refresh(): Boolean {
        if (!store.registered) return false
        _state.update { it.copy(loading = true) }
        return try {
            val o = call { it.family() }
            // What is on screen doesn't need a notification later.
            if (foreground) store.seenRequests = o.pendingRequests.map { it.id }.toSet()
            _state.update { it.copy(overview = o, loading = false, offline = false) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "refresh: ${e.message}")
            _state.update { it.copy(loading = false, offline = e !is ApiException) }
            false
        }
    }

    private fun signedOut() {
        Log.w(TAG, "token rejected by the server")
        store.clear()
        CheckWorker.cancel(this)
        LiveService.stop(this)
        _details.value = emptyMap()
        _state.value = ParentState(registered = false, revoked = true)
    }

    /** True while [LiveService] keeps the connection open in the background. */
    @Volatile
    var liveService = false

    /** Child whose chat is on screen; no notification for its messages. */
    @Volatile
    var openChat: String? = null

    private var refresher: Job? = null
    private var notifyJob: Job? = null

    fun onForeground() {
        foreground = true
        if (store.registered && store.instant) LiveService.start(this)
        ensureLive()
        if (refresher?.isActive != true) {
            refresher = scope.launch {
                launch { runCatching { checkUpdate(force = false) } }
                // Safety net in case an event is missed.
                while (isActive) {
                    refresh()
                    delay(60_000)
                }
            }
        }
    }

    fun onBackground() {
        foreground = false
        refresher?.cancel()
        refresher = null
        stopLiveIfIdle()
    }

    /** Opens the server's event stream unless it is already open. */
    fun ensureLive() {
        if (live?.isActive == true) return
        live = scope.launch {
            var backoff = 2_000L
            while (isActive) {
                if (!store.registered) {
                    delay(2_000)
                    continue
                }
                try {
                    val server = discovery.current ?: discovery.resolve()
                    // Anything that happened while we were disconnected.
                    notifySoon()
                    ParentApi(server, store.token).parentEvents().collect { ev ->
                        backoff = 2_000L
                        if (ev.type == "call" || ev.type == "call_signal") {
                            onCallEvent(ev)
                            return@collect
                        }
                        _events.tryEmit(ev)
                        // "is typing…" only matters to an open chat.
                        if (ev.type == "typing") return@collect
                        if (ev.type != "hello") notifySoon()
                        if (foreground) {
                            refresh()
                            if (ev.childId.isNotEmpty()) {
                                try {
                                    loadChild(ev.childId)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Log.w(TAG, "child ${ev.childId}: ${e.message}")
                                }
                            }
                        }
                    }
                    backoff = 2_000L // clean end of stream: reconnect soon
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ApiException) {
                    if (e.code == 401 && store.registered) signedOut()
                } catch (e: Exception) {
                    Log.w(TAG, "events: ${e.message}")
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000L)
            }
        }
    }

    fun stopLiveIfIdle() {
        if (foreground || liveService) return
        live?.cancel()
        live = null
    }

    /** Several hints often arrive together; check once they settle. */
    private fun notifySoon() {
        notifyJob?.cancel()
        notifyJob = scope.launch {
            delay(1_500)
            try {
                Notifier.check(this@ParentApp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "notify: ${e.message}")
            }
        }
    }

    /** Looks for a newer کودک‌بان at most twice a day unless [force]d. */
    suspend fun checkUpdate(force: Boolean): UpdateRelease? {
        val now = System.currentTimeMillis()
        if (!force && now - store.lastUpdateCheck < 12 * 3600_000L) return _state.value.update
        val rel = updater.check()
        store.lastUpdateCheck = now
        _state.update { it.copy(update = rel) }
        return rel
    }

    fun versionCode(): Int = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionCode
    }.getOrDefault(0)

    fun versionName(): String = runCatching {
        packageManager.getPackageInfo(packageName, 0).versionName
    }.getOrNull() ?: ""

    // ---- voice calls (ir.abrak.core.Calls does the audio) ----

    val callSignaling = ir.abrak.core.CallSignaling { id, kind, data -> call { it.callSignal(id, kind, data) } }

    /** Calls a child's phone. Returns a short note when it can't start. */
    suspend fun startCall(childId: String, name: String): String? = placeCall(name) { it.startCall(childId) }

    /** Calls the other parent's کودک‌بان. */
    suspend fun callParent(parentId: String, name: String): String? = placeCall(name) { it.callParent(parentId) }

    private suspend fun placeCall(name: String, start: suspend (ParentApi) -> ir.abrak.core.StartedCall): String? {
        if (ir.abrak.core.Calls.active) return null
        val c = try {
            call { start(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ir.abrak.core.ApiException) {
            return when {
                e.code == 409 && e.message.orEmpty().contains("busy") -> "الان در تماس دیگری است"
                e.code == 409 -> "گوشی $name الان وصل نیست"
                e.code == 404 || e.code == 405 -> "سرور هنوز به‌روز نشده؛ اول سرور را به‌روز کنید"
                else -> "تماس برقرار نشد"
            }
        } catch (e: Exception) {
            return "اتصال به سرور برقرار نشد"
        }
        ir.abrak.core.Calls.outgoing(this, c.callId, name, c.iceServers, callSignaling)
        openCallScreen(ring = false)
        return null
    }

    private fun onCallEvent(ev: ir.abrak.core.ServerEvent) {
        when (ev.type) {
            "call" -> {
                val who = ev.name.ifBlank { "فرزندتان" }
                if (ir.abrak.core.Calls.incoming(this, ev.callId, who, ev.ice, callSignaling)) openCallScreen(ring = true)
            }
            "call_signal" -> {
                ir.abrak.core.Calls.onSignal(ev.callId, ev.kind, ev.data)
                if (!ir.abrak.core.Calls.active) cancelCallNotification()
            }
        }
    }

    /**
     * Shows the call page. A ringing call also gets a full-screen notification,
     * which is what wakes the phone and opens the page when the app is closed.
     */
    private fun openCallScreen(ring: Boolean) {
        val intent = Intent(this, ir.abrak.parent.ui.CallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (foreground || !ring) runCatching { startActivity(intent) }
        if (!ring) return
        val nm = getSystemService(android.app.NotificationManager::class.java) ?: return
        val full = android.app.PendingIntent.getActivity(
            this, 11, intent, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = androidx.core.app.NotificationCompat.Builder(this, Notifier.CH_CALLS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ir.abrak.core.Calls.state.value?.peer ?: "تماس")
            .setContentText("زنگ می‌زند…")
            .setContentIntent(full)
            .setFullScreenIntent(full, true)
            .setCategory(androidx.core.app.NotificationCompat.CATEGORY_CALL)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setTimeoutAfter(50_000)
            .build()
        runCatching { nm.notify(NOTIF_CALL, n) }
    }

    fun cancelCallNotification() {
        runCatching { getSystemService(android.app.NotificationManager::class.java)?.cancel(NOTIF_CALL) }
    }

    companion object {
        const val TAG = "Kodakban"
        fun get(c: Context): ParentApp = c.applicationContext as ParentApp
        private const val NOTIF_CALL = 9001
    }
}

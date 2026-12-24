package ir.abrak.kid

import ir.abrak.core.preview
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import ir.abrak.core.ApiException
import ir.abrak.core.ChatMessage
import ir.abrak.core.DeviceApi
import ir.abrak.core.Discovery
import ir.abrak.core.Heartbeat
import ir.abrak.core.Policy
import ir.abrak.core.Updater
import ir.abrak.kid.admin.Admin
import ir.abrak.kid.enforce.AppCatalog
import ir.abrak.kid.enforce.Decision
import ir.abrak.kid.enforce.Enforcer
import ir.abrak.kid.enforce.PolicyEngine
import ir.abrak.kid.enforce.UsageTracker
import ir.abrak.kid.enforce.isInstalled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class KidState(
    val paired: Boolean = false,
    val policy: Policy? = null,
    val decision: Decision? = null,
    val ownerMode: Boolean = false,
    val usageAccess: Boolean = false,
    val online: Boolean = false,
    val appLabels: Map<String, String> = emptyMap(),
    /** Minutes per app today (the TV home lists the top ones). */
    val todayApps: Map<String, Int> = emptyMap(),
)

/** Application singleton: wiring plus the evaluate → enforce → report cycle. */
class KidApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var store: KidStore
    lateinit var discovery: Discovery
    lateinit var admin: Admin
    lateinit var catalog: AppCatalog
    lateinit var tracker: UsageTracker
    lateinit var enforcer: Enforcer
    lateinit var updater: Updater

    /** Running on Android TV: big-screen pages, whole-screen locks. */
    val isTv: Boolean by lazy { detectTv() }

    private val _state = MutableStateFlow(KidState())
    val state: StateFlow<KidState> = _state
    private val cycle = Mutex()

    override fun onCreate() {
        super.onCreate()
        // The incoming-call notification goes as soon as it stops ringing
        // (answered, declined from the notification, or hung up by the caller).
        scope.launch {
            ir.abrak.core.Calls.state.collect { if (it?.phase != ir.abrak.core.CallPhase.RINGING_IN) cancelCallNotification() }
        }
        ir.abrak.core.Calls.showCallScreen = { openCallScreen() }
        store = KidStore(this)
        discovery = Discovery(this)
        admin = Admin(this)
        catalog = AppCatalog(this)
        tracker = UsageTracker(this)
        enforcer = Enforcer(this, store, admin)
        val versionCode = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionCode
        }.getOrDefault(0)
        updater = Updater(this, versionCode) { discovery.current }
        createChannels()
        _state.value = KidState(paired = store.paired, policy = store.policy, ownerMode = admin.isOwner)
        // Brings the guard back if the system killed ابرک (e.g. a TV's standby).
        ir.abrak.kid.service.WatchdogJob.schedule(this)
        if (store.paired) runCatching { ir.abrak.kid.service.GuardService.start(this) }
    }

    fun api(): DeviceApi? {
        val s = discovery.current ?: return null
        return DeviceApi(s, store.token)
    }

    val zone: ZoneId
        get() = runCatching { ZoneId.of(store.policy?.timezone ?: "Asia/Tehran") }.getOrDefault(ZoneId.of("Asia/Tehran"))

    fun today(): LocalDate = Instant.ofEpochMilli(store.trustedNow()).atZone(zone).toLocalDate()

    /** One enforcement cycle. Cheap; runs every 15 s while the screen is on. */
    suspend fun tick(): Decision? = cycle.withLock {
        val policy = store.policy
        // «باز کردن کامل» / «تماشای والدین» from کودک‌بان: system restrictions open too.
        // On a TV «تماشای والدین» only lifts the limits, not installing or VPN.
        admin.openedByParent = !isTv && policy != null && policy.freeUntil > store.trustedNow()
        admin.syncInstallWindow()
        admin.syncVpn(policy?.rules?.blockVpnApps ?: true)
        val owner = admin.isOwner
        val access = tracker.hasPermission()
        if (!store.paired || policy == null) {
            _state.value = _state.value.copy(paired = store.paired, ownerMode = owner, usageAccess = access)
            return null
        }
        val nowMs = store.trustedNow()
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val start = now.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        // Parents watching: their time is not the child's, and nothing is limited.
        if (policy.freeFrom > 0) store.noteFreeWindow(policy.freeFrom, policy.freeUntil)
        // Usage events carry the device's own clock, which on a TV in Iran is
        // often wrong (its time servers are blocked). "Today" and the parents'
        // windows are in server time, so turn them into device time first;
        // otherwise a clock running behind counts nothing until its own
        // midnight, and one running ahead counts yesterday too.
        val skew = nowMs - System.currentTimeMillis()
        val excluded = store.freeWindows().map { (it.first - skew)..(it.second - skew) }
        val free = policy.freeUntil > nowMs
        val usage = if (access) tracker.today(start - skew, System.currentTimeMillis(), excluded) else UsageTracker.Usage(emptyMap(), null)

        val apps = catalog.launchable()
        val launchable = apps.map { it.pkg }.toSet()
        val essentials = catalog.essentials()
        val unapproved = if (store.baseline.isEmpty()) emptySet() else launchable - store.baseline
        var d = PolicyEngine.evaluate(
            policy, now.toLocalDateTime(), usage.minutes, launchable, essentials, catalog.vpnApps(), unapproved,
            fullLockBypassed = store.fullLockBypass == policy.version,
        )

        // Never give minutes back within a day (reinstall, cleared stats).
        val used = store.recordUsed(d.date.toString(), d.usedMin)
        if (used > d.usedMin) {
            val remaining = (d.limitMin - used).coerceAtLeast(0)
            d = d.copy(usedMin = used, remainingMin = remaining)
            if (remaining == 0 && d.lockReason == null) {
                d = d.copy(lockReason = ir.abrak.kid.enforce.LockReason.TIME_UP, blocked = d.blocked + (launchable - essentials -
                    policy.rules.apps.filter { it.mode == ir.abrak.core.AppMode.ALWAYS }.map { it.pkg }.toSet()))
            }
        }
        // Fail closed: without usage access we can't count, so treat time as used up.
        // (A full lock doesn't need counting and keeps its own screen.)
        // On a TV the lock screen then has a button to the setting that turns
        // it back on, and the setting is allowed while the TV is pinned.
        if (!access && d.lockReason == null) {
            d = d.copy(lockReason = ir.abrak.kid.enforce.LockReason.TIME_UP, blocked = d.blocked + (launchable - essentials))
        }
        // The internet block leaves ابرک itself online, so close Shad's page too.
        if (isTv && d.internetBlocked) d = d.copy(blocked = d.blocked + AppCatalog.SHAD_WEB)
        if (free) {
            d = d.copy(lockReason = null, scheduleName = null, scheduleEnd = null, blocked = emptySet(), internetBlocked = false)
        }

        enforcer.apply(d, usage.foreground)
        reportNewThings(unapproved, catalog.vpnApps(), policy)
        lastUsage = usage
        _state.value = KidState(
            paired = true, policy = policy, decision = d, ownerMode = owner, usageAccess = access,
            online = _state.value.online, appLabels = apps.associate { it.pkg to it.label },
            // The home screen and ابرک don't count, so they aren't listed either.
            todayApps = usage.minutes.filterKeys { it !in essentials && it != packageName && it !in homeApps },
        )
        d
    }

    /** Plain-text state for the parent-mode diagnostics (photo it and send it). */
    fun diagnostics(): String {
        val f = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
        val sys = System.currentTimeMillis()
        val trusted = store.trustedNow()
        val skew = trusted - sys
        val start = Instant.ofEpochMilli(trusted).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val d = _state.value.decision
        return buildString {
            append("v${versionCode()} tv=$isTv owner=${admin.isOwner} access=${tracker.hasPermission()} svc=${ir.abrak.kid.service.GuardService.running}\n")
            append("sys ${f.format(sys)} tz=${java.util.TimeZone.getDefault().id}\n")
            append("srv ${f.format(trusted)} skew=${skew / 1000}s zone=$zone\n")
            append("from ${f.format(start - skew)}\n")
            append("free ${store.freeWindows().joinToString { "${f.format(it.first)}..${f.format(it.second)}" }}\n")
            append("used=${d?.usedMin} lock=${d?.lockReason} fg=${lastUsage?.foreground} apps=${lastUsage?.minutes}\n")
            append("tickErr=$lastTickError\n")
            append(tracker.debug(start - skew, sys))
        }
    }

    @Volatile var lastTickError: String? = null

    /** Home screens (Google TV's launcherx…), left out of the "today" list. */
    private val homeApps: Set<String> by lazy {
        @Suppress("DEPRECATION")
        runCatching {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .map { it.activityInfo.packageName }.toSet()
        }.getOrDefault(emptySet())
    }

    @Volatile
    private var lastUsage: UsageTracker.Usage? = null

    private fun reportNewThings(unapproved: Set<String>, vpn: Set<String>, policy: Policy) {
        val known = policy.rules.apps.map { it.pkg }.toSet()
        // Preinstalled VPN apps are still blocked by the policy, but they aren't news to the parent.
        val fresh = (unapproved.filter { it !in known } + vpn.filter { !catalog.isPreinstalled(it) })
            .filter { it !in store.reported }
        if (fresh.isEmpty()) return
        store.reported = store.reported + fresh
        for (pkg in fresh) {
            val type = if (pkg in vpn) "vpn_app_detected" else "app_installed"
            reportAlert(type, "${catalog.label(pkg)} ($pkg)")
        }
        scope.launch { reportApps() }
    }

    suspend fun reportApps() {
        runCatching { api()?.reportApps(catalog.launchable()) }.onFailure { Log.w(TAG, "report apps: ${it.message}") }
    }

    fun reportAlert(type: String, detail: String) {
        if (!store.paired) return
        scope.launch {
            runCatching { api()?.alert(type, detail) }.onFailure { Log.w(TAG, "alert $type: ${it.message}") }
        }
    }

    /** Fetch the policy if the server has a newer version. */
    suspend fun refreshPolicy(serverVersion: Long? = null) {
        val cur = store.policy?.version ?: 0
        if (serverVersion != null && serverVersion <= cur) return
        val api = api() ?: return
        try {
            val p = api.policy()
            store.policy = p
            store.syncTime(p.serverTime)
            tick()
        } catch (e: ApiException) {
            if (e.code == 401) unpaired()
            return
        } catch (e: Exception) {
            Log.w(TAG, "policy: ${e.message}")
            return
        }
        // Tell the server right away that the new rules are in force, so the
        // parent app stops showing "در راه" without waiting for the regular
        // heartbeat (up to 15 minutes while the screen is off).
        heartbeat()
    }

    /** Names the parent can show; the home screen and ابرک get friendly ones. */
    private fun labelsFor(pkgs: Collection<String>): Map<String, String> {
        val homes = catalog.homePackages() - packageName
        val tv = detectTv()
        return pkgs.filter { it.isNotBlank() }.associateWith {
            if (it == packageName) "ابرک" else catalog.friendlyLabel(it, homes, tv)
        }
    }

    private val updating = Mutex()

    /**
     * Looks for a newer ابرک and installs it (silently as device owner). Runs
     * every few hours, and at once when a parent presses "update" in کودک‌بان.
     */
    suspend fun updateNow() {
        if (!updating.tryLock()) return
        try {
            val rel = updater.check() ?: return
            val dl = updater.download(rel)
            Log.i("AbrakUpdate", "update ${rel.versionName}: ${dl.bytes} bytes (patch=${dl.viaPatch})")
            kotlinx.coroutines.withContext(Dispatchers.IO) { updater.install(dl.file) }
        } catch (e: Exception) {
            Log.w("AbrakUpdate", "update: ${e.message}")
        } finally {
            updating.unlock()
        }
    }

    // Applied since the last heartbeat that went through; told to the server
    // so it stops sending them (it keeps them until then).
    @Volatile private var pinApplied = false
    @Volatile private var uninstalled: Set<String> = emptySet()

    suspend fun heartbeat() {
        val api = api() ?: return
        val policy = store.policy ?: return
        val d = _state.value.decision
        val usage = lastUsage
        val battery = getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        try {
            val r = api.heartbeat(
                Heartbeat(
                    policyVersion = policy.version,
                    date = (d?.date ?: today()).toString(),
                    usedMin = d?.usedMin ?: 0,
                    apps = usage?.minutes?.filterKeys { it != packageName } ?: emptyMap(),
                    foreground = usage?.foreground ?: "",
                    battery = battery,
                    permissionsOk = tracker.hasPermission() && admin.isAdmin,
                    deviceTime = System.currentTimeMillis(),
                    appVersion = versionCode(),
                    mode = if (admin.isOwner) "full" else "light",
                    labels = labelsFor((usage?.minutes?.keys.orEmpty() - packageName) + listOfNotNull(usage?.foreground)),
                    pinApplied = pinApplied,
                    tv = isTv,
                    uninstalled = uninstalled.toList(),
                ),
            )
            pinApplied = false
            uninstalled = emptySet()
            store.syncTime(r.serverTime)
            // A TV's own clock too (no NTP in Iran). Phones keep theirs: they
            // get the time from the mobile network and may travel to other zones.
            if (isTv) admin.syncClock(r.serverTime, store.policy?.timezone ?: "Asia/Tehran")
            _state.value = _state.value.copy(online = true)
            if (r.policyVersion > policy.version) refreshPolicy(r.policyVersion)
            if (r.update) scope.launch { updateNow() }
            // A parent set a new parent-mode PIN from کودک‌بان (it was forgotten).
            if (r.newPin.length in 4..8 && r.newPin.all(Char::isDigit)) {
                store.setPin(r.newPin)
                pinApplied = true
            }
            // A parent removed apps from this phone in کودک‌بان.
            if (r.uninstall.isNotEmpty()) {
                r.uninstall.forEach { if (packageManager.isInstalled(it)) admin.uninstall(it) }
                uninstalled = uninstalled + r.uninstall
                scope.launch { kotlinx.coroutines.delay(5_000); reportApps() }
            }
        } catch (e: ApiException) {
            if (e.code == 401) unpaired()
        } catch (e: Exception) {
            _state.value = _state.value.copy(online = false)
            Log.w(TAG, "heartbeat: ${e.message}")
            // Maybe the server moved: re-run discovery for the next attempt.
            runCatching { discovery.resolve() }
        }
    }

    /** Parent removed this phone on the server: release the phone. */
    private suspend fun unpaired() {
        Log.w(TAG, "device was unpaired by the parent")
        enforcer.releaseAll()
        store.clearPairing()
        _state.value = KidState(paired = false, ownerMode = admin.isOwner)
    }

    suspend fun pair(code: String, pin: String) {
        val server = discovery.resolve()
        val r = DeviceApi(server, null).pair(code, "${Build.MANUFACTURER} ${Build.MODEL}", Build.VERSION.SDK_INT, if (admin.isOwner) "full" else "light")
        // Reset per-pairing state *before* the token makes the phone count as
        // paired: the guard service ticks in parallel and would otherwise report
        // the same apps once now and again after this reset.
        store.baseline = catalog.launchable().map { it.pkg }.toSet()
        store.reported = emptySet()
        store.setPin(pin)
        store.policy = r.policy
        store.syncTime(r.policy.serverTime)
        store.deviceId = r.deviceId
        store.token = r.token
        admin.applyHardening()
        reportApps()
        tick()
    }

    suspend fun requestTime(minutes: Int, reason: String) {
        api()?.requestTime(minutes, reason) ?: throw java.io.IOException("سرور در دسترس نیست")
        store.pendingRequestAt = System.currentTimeMillis()
    }

    // ---- chat with the parents ----

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages

    /** True while a chat screen is on top; new parent messages then need no notification. */
    @Volatile
    var chatVisible = false

    suspend fun loadMessages(notify: Boolean = false) {
        val api = api() ?: return
        val list = try {
            api.messages()
        } catch (e: ApiException) {
            if (e.code == 401) unpaired()
            return
        } catch (e: Exception) {
            Log.w(TAG, "messages: ${e.message}")
            return
        }
        _messages.value = list
        if (!notify) return
        val fresh = list.filter { it.from == "parent" && !it.read && it.id !in store.notifiedMessages }
        if (fresh.isEmpty()) return
        store.notifiedMessages = (store.notifiedMessages + fresh.map { it.id }).toList().takeLast(50).toSet()
        // Full lock shows nothing but its black screen: messages wait for later.
        val fullLock = _state.value.decision?.lockReason == ir.abrak.kid.enforce.LockReason.FULL
        if (!chatVisible && !fullLock) {
            notifyMessage(fresh.last())
            showPopup()
        }
    }

    /** Pops the message up over whatever is on screen (device owner may start activities from the background). */
    private fun showPopup() {
        runCatching {
            startActivity(
                Intent(this, ir.abrak.kid.ui.MessagePopupActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }.onFailure { Log.w(TAG, "message popup: ${it.message}") }
    }

    suspend fun sendMessage(text: String, replyTo: String? = null) {
        val api = api() ?: throw java.io.IOException("سرور در دسترس نیست")
        val m = api.sendMessage(text, replyTo)
        _messages.value = _messages.value + m
    }

    private fun chatApi() = api() ?: throw java.io.IOException("سرور در دسترس نیست")

    suspend fun sendFile(bytes: ByteArray, name: String, mime: String, caption: String, replyTo: String?) {
        val m = chatApi().sendFile(bytes, name, mime, caption, replyTo)
        _messages.value = _messages.value + m
    }

    suspend fun file(id: String): ByteArray = chatApi().file(id)

    suspend fun editMessage(id: String, text: String) {
        chatApi().editMessage(id, text)
        loadMessages()
    }

    suspend fun deleteMessage(id: String) {
        chatApi().deleteMessage(id)
        loadMessages()
    }

    suspend fun react(id: String, emoji: String) {
        chatApi().react(id, emoji)
        loadMessages()
    }

    /** "در حال نوشتن…" for the parents. */
    suspend fun typing() {
        runCatching { api()?.typing() }
    }

    /** A parent is typing (name), shown for a few seconds in the chat. */
    private val _typing = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    val typingEvents: kotlinx.coroutines.flow.SharedFlow<String> = _typing
    fun onTyping(name: String) {
        _typing.tryEmit(name)
    }

    // ---- voice calls (ir.abrak.core.Calls does the audio) ----

    val callSignaling = ir.abrak.core.CallSignaling { id, kind, data ->
        (api() ?: throw java.io.IOException("سرور در دسترس نیست")).callSignal(id, kind, data)
    }

    /** The child calls one parent in the app. Returns a short note when it can't start. */
    suspend fun callParent(parentId: String, name: String): String? {
        if (ir.abrak.core.Calls.active) return null
        admin.grantMic()
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return "ابرک اجازه‌ی میکروفون ندارد"
        }
        val api = api() ?: return "اینترنت وصل نیست"
        val c = try {
            api.startCall(parentId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: ir.abrak.core.ApiException) {
            return when (e.code) {
                409 -> "الان مشغوله، کمی بعد دوباره زنگ بزن"
                404 -> "سرور هنوز به‌روز نشده"
                else -> "تماس برقرار نشد"
            }
        } catch (e: Exception) {
            return "اینترنت وصل نیست"
        }
        ir.abrak.core.Calls.outgoing(this, c.callId, name, c.iceServers, callSignaling)
        openCallScreen()
        return null
    }

    /** "call" (a parent is calling) and "call_signal" events from the server. */
    fun onCallEvent(ev: ir.abrak.core.ServerEvent) {
        when (ev.type) {
            "call" -> {
                admin.grantMic()
                val who = ev.name.ifBlank { "بابا یا مامان" }
                if (ir.abrak.core.Calls.incoming(this, ev.callId, who, ev.ice, callSignaling)) openCallScreen()
            }
            "call_signal" -> ir.abrak.core.Calls.onSignal(ev.callId, ev.kind, ev.data)
        }
    }

    /** Puts the call page on screen, over anything (device owner), else via a full-screen notification. */
    fun openCallScreen() {
        val intent = Intent(this, ir.abrak.kid.ui.CallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val direct = runCatching { startActivity(intent) }.isSuccess
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (direct && ir.abrak.core.Calls.state.value?.outgoing == true) return
        val full = android.app.PendingIntent.getActivity(
            this, 9, intent, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = ir.abrak.ui.IncomingCall.notification(this, CH_ALERTS, R.drawable.ic_abrak, ir.abrak.core.Calls.state.value?.peer ?: "تماس", full)
        runCatching { nm.notify(NOTIF_CALL, n) }
    }

    fun cancelCallNotification() {
        runCatching { getSystemService(NotificationManager::class.java)?.cancel(NOTIF_CALL) }
    }

    private val locating = Mutex()

    /** A parent asked "where is it now?": answer with one fresh position, or why not. */
    suspend fun answerLocate() {
        if (!locating.tryLock()) return
        try {
            val api = api() ?: return
            admin.prepareLocation()
            val fine = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val coarse = checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!fine && !coarse) {
                runCatching { api.sendLocationError("permission") }
                return
            }
            val lm = getSystemService(android.location.LocationManager::class.java)
            val on = lm != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || lm.isLocationEnabled)
            if (!on) {
                runCatching { api.sendLocationError("off") }
                return
            }
            val fix = ir.abrak.kid.enforce.Locator.current(this)
            runCatching {
                if (fix == null) api.sendLocationError("nofix")
                else api.sendLocation(fix.latitude, fix.longitude, fix.accuracy.toDouble(), fix.provider.orEmpty(), fix.time)
            }
        } finally {
            locating.unlock()
        }
    }

    /** Sends a picture (already shrunk) with an optional caption. */
    suspend fun sendPhoto(jpeg: ByteArray, caption: String, replyTo: String? = null) {
        val api = api() ?: throw java.io.IOException("سرور در دسترس نیست")
        val m = api.sendPhoto(jpeg, caption, replyTo)
        _messages.value = _messages.value + m
    }

    suspend fun sendVoice(m4a: ByteArray, ms: Int, replyTo: String? = null) {
        val api = api() ?: throw java.io.IOException("سرور در دسترس نیست")
        val m = api.sendVoice(m4a, ms, replyTo)
        _messages.value = _messages.value + m
    }

    /** Downloads a voice message (for [ir.abrak.ui.ChatVoice]). */
    suspend fun voice(id: String): ByteArray =
        (api() ?: throw java.io.IOException("سرور در دسترس نیست")).voice(id)

    /** Downloads a chat picture (for [ir.abrak.ui.ChatPhoto]). */
    suspend fun photo(id: String): ByteArray =
        (api() ?: throw java.io.IOException("سرور در دسترس نیست")).photo(id)

    /** The child opened the chat: parent messages become "seen". */
    suspend fun markMessagesRead() {
        getSystemService(NotificationManager::class.java).cancel(NOTIF_MESSAGE)
        if (_messages.value.none { it.from == "parent" && !it.read }) return
        runCatching { api()?.readMessages() }
        loadMessages()
    }

    private fun notifyMessage(m: ChatMessage) {
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        val open = android.app.PendingIntent.getActivity(
            this, 2,
            Intent(this, ir.abrak.kid.ui.MainActivity::class.java).putExtra(ir.abrak.kid.ui.MainActivity.EXTRA_CHAT, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // Also the fallback when Android won't start the popup directly (screen off, locked).
        val popup = android.app.PendingIntent.getActivity(
            this, 4, Intent(this, ir.abrak.kid.ui.MessagePopupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = androidx.core.app.NotificationCompat.Builder(this, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_abrak)
            .setContentTitle(m.author.ifBlank { "بابا و مامان" })
            .setContentText(m.preview)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(m.preview))
            .setContentIntent(open)
            .setFullScreenIntent(popup, true)
            .setCategory(androidx.core.app.NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_MESSAGE, n)
    }

    fun versionCode(): Int = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionCode
    }.getOrDefault(0)

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_GUARD, getString(R.string.channel_guard), NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH))
    }

    companion object {
        const val TAG = "Abrak"
        const val CH_GUARD = "guard"
        const val CH_ALERTS = "alerts"
        private const val NOTIF_MESSAGE = 3
        private const val NOTIF_CALL = 4
        fun get(c: Context): KidApp = c.applicationContext as KidApp
    }
}

package ir.abrak.kid.service

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import ir.abrak.core.ApiException
import ir.abrak.core.Fa
import ir.abrak.kid.KidApp
import ir.abrak.kid.R
import ir.abrak.kid.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Always-running foreground service:
 *  - enforcement tick (15 s screen on / 60 s screen off)
 *  - live connection to the server (SSE) for instant parent changes
 *  - heartbeat (1 min screen on / 15 min screen off)
 *  - update check every 6 h
 */
class GuardService : LifecycleService() {
    private val app get() = KidApp.get(this)
    private var tickJob: Job? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED -> lifecycleScope.launch {
                    app.tick()
                    app.reportApps()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> lifecycleScope.launch { app.tick(); app.heartbeat() }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        startAsForeground()
        val screen = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val pkgs = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(this, receiver, screen, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(this, receiver, pkgs, ContextCompat.RECEIVER_EXPORTED)

        tickJob = lifecycleScope.launch { tickLoop() }
        lifecycleScope.launch { eventLoop() }
        lifecycleScope.launch { heartbeatLoop() }
        lifecycleScope.launch { suspendedDialogLoop() }
        lifecycleScope.launch { updateLoop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // Every startForegroundService() must be answered with startForeground(),
        // even when the service already runs, or Android kills ابرک ~10 s later.
        // The watchdog's restarts did exactly that: ابرک crashed every few
        // minutes and came back with nothing counted.
        startAsForeground()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        runCatching { unregisterReceiver(receiver) }
        super.onDestroy()
    }

    private val interactive get() = getSystemService(PowerManager::class.java).isInteractive

    private suspend fun tickLoop() {
        while (lifecycleScope.isActive) {
            val d = runCatching { app.tick() }.onFailure {
                Log.w(TAG, "tick: ${it.message}")
                app.lastTickError = "${it.javaClass.simpleName}: ${it.message}".take(120)
            }.getOrNull()
            d?.let { updateNotification(it.remainingMin, it.lockReason != null) }
            delay(if (interactive) 15_000 else 60_000)
        }
    }

    /**
     * Every second while the screen is on and something is blocked:
     * - phone: covers Android's "Can't open this app" dialog for a suspended app;
     * - TV (nothing is suspended there): covers a blocked app that came to the front.
     * Both get ابرک's Persian lock screen.
     */
    private suspend fun suspendedDialogLoop() {
        var covered = 0L
        while (lifecycleScope.isActive) {
            val enforcer = app.enforcer
            val tv = enforcer.tv
            val watch = interactive && if (tv) enforcer.last?.blocked.orEmpty().isNotEmpty()
            else app.admin.isOwner && app.store.suspendedByUs.isNotEmpty()
            if (watch && System.currentTimeMillis() - covered > 3_000) {
                if (tv) {
                    val fg = runCatching { app.tracker.recentForeground(2_500) }.getOrNull()
                    if (fg != null && fg in enforcer.last?.blocked.orEmpty()) {
                        covered = System.currentTimeMillis()
                        enforcer.coverBlocked(fg)
                    }
                } else if (runCatching { app.tracker.suspendedDialogShown(3_000) }.getOrDefault(false)) {
                    covered = System.currentTimeMillis()
                    enforcer.coverSuspendedDialog()
                }
            }
            delay(if (watch) 1_000 else 10_000)
        }
    }

    private suspend fun heartbeatLoop() {
        while (lifecycleScope.isActive) {
            if (app.store.paired) app.heartbeat()
            delay(if (interactive) 60_000 else 15 * 60_000)
        }
    }

    /** SSE with exponential backoff (5 s … 5 min). */
    private suspend fun eventLoop() {
        var backoff = 5_000L
        while (lifecycleScope.isActive) {
            if (!app.store.paired) { delay(10_000); continue }
            try {
                app.discovery.resolve()
                val api = app.api() ?: throw IllegalStateException("no server")
                // Anything sent while we were disconnected.
                lifecycleScope.launch { app.loadMessages(notify = true) }
                api.deviceEvents().collect { ev ->
                    backoff = 5_000L
                    when (ev.type) {
                        "policy" -> app.refreshPolicy(ev.version)
                        "message" -> app.loadMessages(notify = true)
                        "unpaired" -> app.refreshPolicy(Long.MAX_VALUE) // 401 → release
                        "update" -> app.scope.launch { app.updateNow() }
                        "locate" -> app.scope.launch { app.answerLocate() }
                        "typing" -> app.onTyping(ev.name)
                        // A new parent-mode PIN waits on the server: collect it now.
                        "pin", "uninstall" -> app.scope.launch { app.heartbeat() }
                        "call", "call_signal" -> app.onCallEvent(ev)
                    }
                }
            } catch (e: ApiException) {
                if (e.code == 401) app.refreshPolicy(Long.MAX_VALUE)
            } catch (e: Exception) {
                Log.w(TAG, "events: ${e.message}")
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(5 * 60_000L)
        }
    }

    private suspend fun updateLoop() {
        delay(60_000)
        while (lifecycleScope.isActive) {
            app.updateNow()
            delay(6 * 60 * 60_000L)
        }
    }

    private fun notification(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, KidApp.CH_GUARD)
            .setSmallIcon(R.drawable.ic_abrak)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    private fun startAsForeground() {
        lastText = "" // the next tick puts the remaining time back
        val n = notification("ابرک فعال است")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private var lastText = ""
    private fun updateNotification(remaining: Int, locked: Boolean) {
        val text = if (locked) "وقت امروز تمام شده" else "${Fa.duration(remaining)} مانده"
        if (text == lastText) return
        lastText = text
        getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, notification(text))
    }

    companion object {
        private const val TAG = "AbrakGuard"
        private const val NOTIF_ID = 1

        /** True while the service is alive in this process. */
        @Volatile var running = false
            private set

        fun start(c: Context) {
            if (running) return
            runCatching { ContextCompat.startForegroundService(c, Intent(c, GuardService::class.java)) }
                .onFailure { Log.w(TAG, "start: ${it.message}") }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        GuardService.start(context)
    }
}

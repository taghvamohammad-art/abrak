package ir.abrak.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground service for the length of a call, so Android keeps the
 * microphone when the call screen is left. Shows "in a call" with a tap back
 * to the call screen; stops by itself when the call ends.
 */
class CallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "تماس", NotificationManager.IMPORTANCE_LOW))
        val screen = intent?.getStringExtra(EXTRA_SCREEN)?.let { cls ->
            PendingIntent.getActivity(
                this, 7, Intent().setClassName(this, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val peer = Calls.state.value?.peer.orEmpty()
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(intent?.getIntExtra(EXTRA_ICON, android.R.drawable.sym_call_outgoing) ?: android.R.drawable.sym_call_outgoing)
            .setContentTitle(if (peer.isBlank()) "در حال تماس" else "در حال تماس با $peer")
            .setOngoing(true)
            .apply { if (screen != null) setContentIntent(screen) }
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(NOTIF, n)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        scope.launch {
            Calls.state.first { it == null || it.phase == CallPhase.ENDED }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "call"
        private const val NOTIF = 7301
        private const val EXTRA_SCREEN = "screen"
        private const val EXTRA_ICON = "icon"

        /** Call once the call is answered, from the visible call screen. */
        fun start(ctx: Context, screen: Class<*>, icon: Int) {
            runCatching {
                ctx.startForegroundService(
                    Intent(ctx, CallService::class.java).putExtra(EXTRA_SCREEN, screen.name).putExtra(EXTRA_ICON, icon),
                )
            }
        }
    }
}

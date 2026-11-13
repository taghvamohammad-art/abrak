package ir.abrak.parent

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import ir.abrak.parent.ui.MainActivity

/**
 * Keeps the server's event stream open while کودک‌بان is closed, so messages,
 * time requests and alerts notify within seconds instead of every 15 minutes.
 * No Google services: this is our own connection (see HANDOFF). The parent can
 * turn it off in settings; then the 15-minute WorkManager check remains.
 */
class LiveService : Service() {
    private val app get() = applicationContext as ParentApp

    override fun onCreate() {
        super.onCreate()
        // Android insists on a notification while the connection stays open in
        // the background. Tapping it opens this channel's settings so the parent
        // can switch it off; the service and instant messages keep working.
        val hide = PendingIntent.getActivity(this, 0, Notifier.hideLiveIntent(this), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, Notifier.CH_LIVE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("برای پنهان کردن این اعلان، رویش بزنید")
            .setContentText("و «نمایش اعلان» را خاموش کنید؛ پیام‌ها باز هم فوری می‌رسند.")
            .setContentIntent(hide)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
        app.liveService = true
        app.ensureLive()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!app.store.registered || !app.store.instant) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        app.liveService = false
        app.stopLiveIfIdle()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIF_ID = 7

        /** Only from the foreground (open app, boot): Android refuses it from the background. */
        fun start(c: Context) {
            runCatching { c.startForegroundService(Intent(c, LiveService::class.java)) }
                .onFailure { Log.w(ParentApp.TAG, "live service: ${it.message}") }
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, LiveService::class.java))
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as ParentApp
        if (app.store.registered && app.store.instant) LiveService.start(context)
    }
}

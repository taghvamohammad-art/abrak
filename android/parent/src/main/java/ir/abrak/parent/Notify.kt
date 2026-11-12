package ir.abrak.parent

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ir.abrak.core.ApiException
import ir.abrak.core.Fa
import ir.abrak.parent.ui.MainActivity
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

object Notifier {
    const val CH_REQUESTS = "requests"
    const val CH_ALERTS = "alerts"
    const val CH_MESSAGES = "messages"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_REQUESTS, ctx.getString(R.string.channel_requests), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, ctx.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_MESSAGES, ctx.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_HIGH))
    }

    fun allowed(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    fun show(ctx: Context, key: String, channel: String, title: String, text: String) {
        if (!allowed(ctx)) return
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(key.hashCode(), n)
    }
}

/**
 * Background check for new time requests and alerts while the app is closed.
 * WorkManager instead of FCM: no Google services are assumed (see HANDOFF).
 * Android runs periodic work at most every 15 minutes, and may delay it more
 * in battery saver; live updates come over SSE while the app is open.
 */
class CheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ParentApp
        if (!app.store.registered || app.foreground) return Result.success()
        return try {
            val o = app.call { it.family() }
            val names = o.children.associate { it.id to it.name }

            val seenReq = app.store.seenRequests
            for (q in o.pendingRequests.filter { it.id !in seenReq }) {
                val who = names[q.childId] ?: "فرزندتان"
                val reason = if (q.reason.isBlank()) "" else "\n«${q.reason}»"
                Notifier.show(app, q.id, Notifier.CH_REQUESTS, "$who وقت بیشتر می‌خواهد", "${Fa.duration(q.minutes)}$reason")
            }
            app.store.seenRequests = o.pendingRequests.map { it.id }.toSet()

            // New messages from children: one notification per child, newest text.
            val seenMsg = app.store.seenMessages
            val keep = HashSet<String>()
            for (c in o.children.filter { it.unreadMessages > 0 }) {
                val unread = app.call { it.messages(c.id) }.filter { it.from == "child" && !it.read }
                keep += unread.map { it.id }
                val fresh = unread.filter { it.id !in seenMsg }
                if (fresh.isEmpty()) continue
                val text = if (fresh.size == 1) fresh.last().text else "${fresh.last().text}\n(${Fa.num(fresh.size)} پیام تازه)"
                Notifier.show(app, "msg-" + c.id, Notifier.CH_MESSAGES, "پیام از ${c.name}", text)
            }
            app.store.seenMessages = keep

            if (o.unackedAlerts > 0) {
                val open = app.call { it.alerts() }.filter { !it.acked }
                val seen = app.store.seenAlerts
                val fresh = open.filter { it.id !in seen }
                for (a in fresh.take(MAX_ALERTS)) {
                    val who = names[a.childId]?.let { " · $it" } ?: ""
                    Notifier.show(app, a.id, Notifier.CH_ALERTS, Format.alertTitle(a.type) + who, a.detail.ifBlank { "برای جزئیات کودک‌بان را باز کنید." })
                }
                if (fresh.size > MAX_ALERTS) {
                    Notifier.show(app, "more-alerts", Notifier.CH_ALERTS, "هشدارهای بیشتر", "${Fa.num(fresh.size - MAX_ALERTS)} هشدار دیگر در کودک‌بان منتظر شماست.")
                }
                app.store.seenAlerts = open.map { it.id }.toSet()
            } else {
                app.store.seenAlerts = emptySet()
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            Log.w(ParentApp.TAG, "background check: ${e.message}")
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val NAME = "check"
        private const val MAX_ALERTS = 4

        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<CheckWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun cancel(ctx: Context) {
            WorkManager.getInstance(ctx).cancelUniqueWork(NAME)
        }
    }
}

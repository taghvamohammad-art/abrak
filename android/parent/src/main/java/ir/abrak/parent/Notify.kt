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
import ir.abrak.core.preview
import ir.abrak.parent.ui.MainActivity
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

object Notifier {
    const val EXTRA_CHAT = "chat_child"
    const val CH_LIVE = "live"
    private const val MAX_ALERTS = 4
    const val CH_REQUESTS = "requests"
    const val CH_ALERTS = "alerts"
    const val CH_MESSAGES = "messages"
    const val CH_CALLS = "calls"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_REQUESTS, ctx.getString(R.string.channel_requests), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, ctx.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_MESSAGES, ctx.getString(R.string.channel_messages), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_LIVE, ctx.getString(R.string.channel_live), NotificationManager.IMPORTANCE_MIN))
        // Silent: the call page plays the ringtone itself.
        nm.createNotificationChannel(
            NotificationChannel(CH_CALLS, "تماس‌ها", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) },
        )
    }

    fun allowed(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    fun show(ctx: Context, key: String, channel: String, title: String, text: String, chatChild: String? = null) {
        if (!allowed(ctx)) return
        val intent = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (chatChild != null) intent.putExtra(EXTRA_CHAT, chatChild)
        val open = PendingIntent.getActivity(
            ctx, key.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(if (channel == CH_MESSAGES) Notification.CATEGORY_MESSAGE else Notification.CATEGORY_REMINDER)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(key.hashCode(), n)
    }

    fun cancel(ctx: Context, key: String) {
        ctx.getSystemService(NotificationManager::class.java).cancel(key.hashCode())
    }

    /**
     * Notifies whatever is new since last time: time requests, messages from
     * children and alerts. Used by the live connection (on every server hint)
     * and by the 15-minute background check. While the app is open, requests
     * and alerts are already on screen, so only messages notify, and not for
     * the chat that is open.
     */
    private val QUIET_ALERTS = setOf("offline", "back_online")

    /** Settings page of the background-connection channel, to switch its notice off. */
    fun hideLiveIntent(ctx: Context): Intent =
        Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CH_LIVE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    suspend fun check(app: ParentApp) {
        val o = app.call { it.family() }
        val names = o.children.associate { it.id to it.name }
        val quiet = app.foreground

        val seenReq = app.store.seenRequests
        if (!quiet) {
            for (q in o.pendingRequests.filter { it.id !in seenReq }) {
                val who = names[q.childId] ?: "فرزندتان"
                val reason = if (q.reason.isBlank()) "" else "\n«${q.reason}»"
                show(app, q.id, CH_REQUESTS, "$who وقت بیشتر می‌خواهد", "${Fa.duration(q.minutes)}$reason")
            }
        }
        app.store.seenRequests = o.pendingRequests.map { it.id }.toSet()

        // One notification per child, with the newest text.
        val seenMsg = app.store.seenMessages
        val keep = HashSet<String>()
        for (c in o.children) {
            if (c.unreadMessages == 0) {
                cancel(app, "msg-" + c.id)
                continue
            }
            val unread = app.call { it.messages(c.id) }.filter { it.from == "child" && !it.read }
            keep += unread.map { it.id }
            val fresh = unread.filter { it.id !in seenMsg }
            if (fresh.isEmpty() || app.openChat == c.id) continue
            val text = if (unread.size == 1) unread.last().preview else "${unread.last().preview}\n(${Fa.num(unread.size)} پیام خوانده‌نشده)"
            show(app, "msg-" + c.id, CH_MESSAGES, "پیام از ${c.name}", text, chatChild = c.id)
        }
        // The parents' own chat: one notification, titled with who wrote last.
        if (o.parentsUnread == 0) {
            cancel(app, "msg-parents")
        } else {
            val unread = app.call { it.messages("parents") }.filter { it.parentId != o.me && !it.read }
            keep += unread.map { it.id }
            val fresh = unread.filter { it.id !in seenMsg }
            if (fresh.isNotEmpty() && app.openChat != "parents") {
                val text = if (unread.size == 1) unread.last().preview else "${unread.last().preview}\n(${Fa.num(unread.size)} پیام خوانده‌نشده)"
                show(app, "msg-parents", CH_MESSAGES, "پیام از ${unread.last().author.ifBlank { "والد دیگر" }}", text, chatChild = "parents")
            }
        }
        app.store.seenMessages = keep

        if (o.unackedAlerts > 0) {
            val open = app.call { it.alerts() }.filter { !it.acked }
            val seen = app.store.seenAlerts
            // A phone going quiet or coming back is not worth a notification.
            val fresh = open.filter { it.id !in seen && it.type !in QUIET_ALERTS }
            if (!quiet) {
                for (a in fresh.take(MAX_ALERTS)) {
                    val who = names[a.childId]?.let { " · $it" } ?: ""
                    show(app, a.id, CH_ALERTS, Format.alertTitle(a.type) + who, a.detail.ifBlank { "برای جزئیات کودک‌بان را باز کنید." })
                }
                if (fresh.size > MAX_ALERTS) {
                    show(app, "more-alerts", CH_ALERTS, "هشدارهای بیشتر", "${Fa.num(fresh.size - MAX_ALERTS)} هشدار دیگر در کودک‌بان منتظر شماست.")
                }
            }
            app.store.seenAlerts = open.map { it.id }.toSet()
        } else {
            app.store.seenAlerts = emptySet()
        }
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
        // The live connection already notifies instantly; nothing to poll for.
        if (!app.store.registered || app.liveService) return Result.success()
        return try {
            Notifier.check(app)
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

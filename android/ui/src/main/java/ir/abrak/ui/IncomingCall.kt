package ir.abrak.ui

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import ir.abrak.core.CallActionReceiver

/**
 * The incoming-call notification of both apps, like the phone's own: it opens
 * the call screen full-screen, and has «رد تماس», «بی‌صدا» and «جواب» buttons
 * for when the call screen isn't in front.
 */
object IncomingCall {
    fun notification(ctx: Context, channel: String, smallIcon: Int, peer: String, callScreen: PendingIntent): Notification =
        NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(smallIcon)
            .setContentTitle(peer)
            .setContentText("زنگ می‌زند…")
            .setContentIntent(callScreen)
            .setFullScreenIntent(callScreen, true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setTimeoutAfter(50_000)
            .addAction(R.drawable.call_end, "رد تماس", CallActionReceiver.pending(ctx, CallActionReceiver.ACTION_DECLINE, 31))
            .addAction(R.drawable.call_mic_off, "بی‌صدا", CallActionReceiver.pending(ctx, CallActionReceiver.ACTION_SILENCE, 32))
            .addAction(R.drawable.call_phone, "جواب", callScreen)
            .build()
}

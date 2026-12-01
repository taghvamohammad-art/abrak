package ir.abrak.core

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The buttons of the incoming-call notification: decline, or just silence the ring. */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_DECLINE -> Calls.decline()
            ACTION_SILENCE -> Calls.silenceRinging()
        }
    }

    companion object {
        const val ACTION_DECLINE = "ir.abrak.call.DECLINE"
        const val ACTION_SILENCE = "ir.abrak.call.SILENCE"

        fun pending(c: Context, action: String, request: Int): PendingIntent = PendingIntent.getBroadcast(
            c, request, Intent(c, CallActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

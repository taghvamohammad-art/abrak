package ir.abrak.core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log

/*
 * While an in-app call rings, it is also told to Android as a "self-managed"
 * call. Then Android treats it like a phone call: the volume or power button
 * silences the ring from anywhere (Connection.onSilence, Android 11+), and a
 * headset or watch can answer or decline it. Only the ringing goes through
 * Telecom; once answered or ended the system call is closed, and the audio
 * stays with [Calls] exactly as before. Where Telecom is missing (a TV) or
 * refuses, nothing changes: the call rings as it always did.
 */
object CallTelecom {
    private const val TAG = "abrak-telecom"
    private const val ACCOUNT_ID = "abrak"

    internal var connection: RingConnection? = null

    private fun handle(c: Context) = PhoneAccountHandle(ComponentName(c, AbrakConnectionService::class.java), ACCOUNT_ID)

    private fun telecom(c: Context): TelecomManager? {
        if (!c.packageManager.hasSystemFeature(PackageManager.FEATURE_TELECOM)) return null
        return c.getSystemService(TelecomManager::class.java)
    }

    /** Tells Android an in-app call is ringing, from [peer]. */
    fun ringing(c: Context, peer: String) {
        val tm = telecom(c) ?: return
        runCatching {
            val h = handle(c)
            tm.registerPhoneAccount(
                PhoneAccount.builder(h, "ابرک").setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED).build(),
            )
            tm.addNewIncomingCall(h, Bundle().apply { putString("peer", peer) })
        }.onFailure { Log.w(TAG, "incoming: ${it.message}") }
    }

    /** It stopped ringing (answered, declined, missed, hung up): close the system call. */
    fun stop(cause: Int = DisconnectCause.LOCAL) {
        val conn = connection ?: return
        connection = null
        runCatching {
            conn.setDisconnected(DisconnectCause(cause))
            conn.destroy()
        }
    }
}

/** The ringing call as Android sees it. */
internal class RingConnection(peer: String) : Connection() {
    init {
        connectionProperties = PROPERTY_SELF_MANAGED
        audioModeIsVoip = true
        setCallerDisplayName(peer, TelecomManager.PRESENTATION_ALLOWED)
        setAddress(Uri.fromParts("abrak", peer, null), TelecomManager.PRESENTATION_ALLOWED)
        setRinging()
    }

    // Volume or power button while it rings (Android 11+).
    override fun onSilence() = Calls.silenceRinging()

    override fun onAnswer() {
        CallTelecom.stop()
        Calls.accept()
        Calls.showCallScreen?.invoke()
    }

    override fun onAnswer(videoState: Int) = onAnswer()

    override fun onReject() {
        CallTelecom.stop(DisconnectCause.REJECTED)
        Calls.decline()
    }

    override fun onDisconnect() {
        CallTelecom.stop()
        if (Calls.state.value?.phase == CallPhase.RINGING_IN) Calls.decline()
    }

    override fun onAbort() = onDisconnect()

    // Our own notification is the incoming-call UI.
    override fun onShowIncomingCallUi() {}
}

class AbrakConnectionService : ConnectionService() {
    override fun onCreateIncomingConnection(account: PhoneAccountHandle?, request: ConnectionRequest?): Connection {
        val peer = request?.extras?.getString("peer").orEmpty()
        // The call may have stopped ringing while Telecom was setting up.
        if (Calls.state.value?.phase != CallPhase.RINGING_IN) {
            return Connection.createFailedConnection(DisconnectCause(DisconnectCause.CANCELED))
        }
        return RingConnection(peer).also { CallTelecom.connection = it }
    }

    override fun onCreateIncomingConnectionFailed(account: PhoneAccountHandle?, request: ConnectionRequest?) {
        Log.w("abrak-telecom", "Telecom refused the incoming call; ringing on our own")
    }
}

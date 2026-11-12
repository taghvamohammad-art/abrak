package ir.abrak.kid.enforce

import android.content.Context
import android.content.Intent
import android.util.Log
import ir.abrak.kid.KidStore
import ir.abrak.kid.admin.Admin
import ir.abrak.kid.ui.LockActivity

/**
 * Applies a [Decision] to the phone.
 * Full mode: suspends exactly the blocked packages (and un-suspends what we
 * suspended before), and the system then refuses to open them.
 * Both modes: shows ابرک's lock screen when a blocked app is in front.
 */
class Enforcer(context: Context, private val store: KidStore, private val admin: Admin) {
    private val ctx = context.applicationContext
    private var internetOff: Boolean? = null
    private var lastLockShown = 0L

    fun apply(d: Decision, foreground: String?) {
        if (admin.isOwner) {
            val before = store.suspendedByUs
            val toSuspend = d.blocked - before
            val toRelease = before - d.blocked
            val failed = admin.setSuspended(toSuspend, true).toSet()
            admin.setSuspended(toRelease, false)
            store.suspendedByUs = (before - toRelease) + (toSuspend - failed)
        }
        applyInternet(d.internetBlocked)

        if (foreground != null && foreground in d.blocked) showLock(d)
    }

    private fun applyInternet(blocked: Boolean) {
        if (internetOff == blocked) return
        internetOff = blocked
        val svc = Intent(ctx, BlackholeVpnService::class.java)
        if (blocked) {
            admin.setVpnLockdown(true)
            // Already authorised as the always-on VPN when we're device owner;
            // in light mode MainActivity asks for VPN consent first.
            if (android.net.VpnService.prepare(ctx) == null) ctx.startService(svc)
            else Log.w(TAG, "VPN not authorised; cannot block internet in light mode yet")
        } else {
            admin.setVpnLockdown(false)
            ctx.startService(svc.setAction(BlackholeVpnService.ACTION_STOP))
        }
    }

    private fun showLock(d: Decision) {
        val now = System.currentTimeMillis()
        if (now - lastLockShown < 5_000) return
        lastLockShown = now
        runCatching {
            ctx.startActivity(
                Intent(ctx, LockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra(LockActivity.EXTRA_REASON, d.lockReason?.name ?: "APP"),
            )
        }.onFailure { Log.w(TAG, "lock screen: ${it.message}") }
    }

    /** Undo everything (unpaired, or parent PIN "release"). */
    fun releaseAll() {
        admin.setSuspended(store.suspendedByUs, false)
        store.suspendedByUs = emptySet()
        internetOff = null
        applyInternet(false)
    }

    companion object {
        private const val TAG = "AbrakEnforcer"
    }
}

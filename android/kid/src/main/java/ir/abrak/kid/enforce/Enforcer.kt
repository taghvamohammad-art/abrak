package ir.abrak.kid.enforce

import ir.abrak.kid.detectTv
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.util.Log
import ir.abrak.kid.KidStore
import ir.abrak.kid.admin.Admin
import ir.abrak.kid.ui.KioskActivity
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
    private var lastKioskShown = 0L
    private var kiosk: Boolean? = null
    val tv = ctx.detectTv()

    /** The last decision applied, to word the lock screen over the system dialog. */
    @Volatile var last: Decision? = null
        private set

    fun apply(d: Decision, foreground: String?) {
        last = d
        // On a TV, Google TV's own home screen shows an English "Can't open
        // this app" for suspended apps, which ابرک can't cover. So a TV
        // doesn't suspend: GuardService watches the screen every second and
        // ابرک's Persian lock screen comes up over a blocked app instead.
        if (admin.isOwner && tv) {
            if (store.suspendedByUs.isNotEmpty()) {
                admin.setSuspended(store.suspendedByUs, false)
                store.suspendedByUs = emptySet()
            }
        } else if (admin.isOwner) {
            val before = store.suspendedByUs
            val toSuspend = d.blocked - before
            val toRelease = before - d.blocked
            val failed = admin.setSuspended(toSuspend, true).toSet()
            admin.setSuspended(toRelease, false)
            store.suspendedByUs = (before - toRelease) + (toSuspend - failed)
        }
        applyInternet(d.internetBlocked)

        val full = d.lockReason.pins(tv)
        if (kiosk != full) {
            kiosk = full
            admin.setKiosk(full)
        }
        if (full) showKiosk(foreground)
        else if (foreground != null && foreground in d.blocked) showLock(d)
    }

    /**
     * Keeps the kiosk screen in front. When the phone is already pinned only
     * allowed packages (ابرک, the in-call screen) can be on screen, so there is
     * nothing to do; otherwise (just switched on, or light mode) bring it back.
     */
    private fun showKiosk(foreground: String?) {
        val am = ctx.getSystemService(ActivityManager::class.java)
        if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) return
        if (foreground in Admin.CALL_PACKAGES) return
        // Our own home screen is not pinned; move to the (same-looking) kiosk
        // so it gets pinned. Without device owner it cannot pin anyway.
        if (foreground == ctx.packageName && !admin.canPin) return
        val now = System.currentTimeMillis()
        if (now - lastKioskShown < 3_000) return
        lastKioskShown = now
        runCatching {
            ctx.startActivity(Intent(ctx, KioskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }.onFailure { Log.w(TAG, "kiosk screen: ${it.message}") }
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

    /**
     * The child tapped an app we suspended: Android shows its own English
     * "Can't open this app — contact your IT admin". Cover it with ابرک's
     * lock screen, which says why in Persian.
     */
    /** A TV: a blocked app just came to the front — cover it now. */
    fun coverBlocked(pkg: String) {
        val d = last ?: return
        if (pkg !in d.blocked || kiosk == true) return
        lastLockShown = 0L
        showLock(d)
    }

    fun coverSuspendedDialog() {
        val d = last ?: return
        lastLockShown = 0L
        showLock(d)
    }

    /** Undo everything (unpaired, or parent PIN "release"). */
    fun releaseAll() {
        admin.setSuspended(store.suspendedByUs, false)
        store.suspendedByUs = emptySet()
        internetOff = null
        applyInternet(false)
        kiosk = null
        admin.setKiosk(false)
    }

    companion object {
        private const val TAG = "AbrakEnforcer"
    }
}

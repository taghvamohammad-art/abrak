package ir.abrak.kid.admin

import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.util.Log
import ir.abrak.kid.KidApp

class AbrakAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        Admin(context).applyHardening()
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        Admin(context).applyHardening()
        context.startActivity(
            Intent(context, ir.abrak.kid.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        KidApp.get(context).reportAlert("admin_disable_attempt", "تلاش برای غیرفعال کردن مدیر دستگاه")
        return "با غیرفعال کردن این گزینه، پدر و مادرت باخبر می‌شوند."
    }
}

/** QR provisioning on Android 10+: we only support a fully managed device. */
class GetProvisioningModeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val result = Intent().putExtra(
            DevicePolicyManager.EXTRA_PROVISIONING_MODE,
            DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE,
        )
        setResult(RESULT_OK, result)
        finish()
    }
}

class PolicyComplianceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Admin(this).applyHardening()
        setResult(RESULT_OK)
        finish()
    }
}

/**
 * Everything that needs device-owner rights. In light mode (no owner) the
 * methods are no-ops and [isOwner] is false; the enforcer then falls back
 * to showing the lock screen.
 */
class Admin(context: Context) {
    private val ctx = context.applicationContext
    private val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
    val component = ComponentName(ctx, AbrakAdminReceiver::class.java)

    val isOwner: Boolean get() = dpm.isDeviceOwnerApp(ctx.packageName)
    val isAdmin: Boolean get() = dpm.isAdminActive(component)

    /**
     * Closes the common ways around the rules:
     * factory reset, safe mode, extra users or work profiles (Samsung Secure
     * Folder, Xiaomi Second Space), clock changes, sideloading, and removing
     * or force-stopping this app.
     */
    fun applyHardening() {
        if (!isOwner) return
        val restrictions = listOf(
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_ADD_MANAGED_PROFILE,
            UserManager.DISALLOW_CONFIG_DATE_TIME,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
            UserManager.DISALLOW_CONFIG_VPN,
            UserManager.DISALLOW_APPS_CONTROL,
        )
        for (r in restrictions) runCatching { dpm.addUserRestriction(component, r) }
            .onFailure { Log.w(TAG, "restriction $r: ${it.message}") }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { dpm.setAutoTimeEnabled(component, true) }
            runCatching { dpm.setAutoTimeZoneEnabled(component, true) }
        }
        runCatching { dpm.setUninstallBlocked(component, ctx.packageName, true) }
        // Developer options give `adb` and "stop app": lock them unless the parent
        // turned on maintenance mode on the phone (PIN-protected).
        val maintenance = KidApp.get(ctx).store.maintenance
        runCatching {
            if (maintenance) dpm.clearUserRestriction(component, UserManager.DISALLOW_DEBUGGING_FEATURES)
            else dpm.addUserRestriction(component, UserManager.DISALLOW_DEBUGGING_FEATURES)
        }
    }

    /** Suspends exactly [pkgs] among the packages we manage; returns the ones that failed. */
    fun setSuspended(pkgs: Collection<String>, suspended: Boolean): List<String> {
        if (!isOwner || pkgs.isEmpty()) return emptyList()
        return try {
            dpm.setPackagesSuspended(component, pkgs.toTypedArray(), suspended).toList()
        } catch (e: Exception) {
            Log.w(TAG, "setPackagesSuspended: ${e.message}")
            pkgs.toList()
        }
    }

    /** Turns our blackhole VPN into always-on + lockdown (or clears it). */
    fun setVpnLockdown(on: Boolean) {
        if (!isOwner) return
        runCatching {
            if (on) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    dpm.setAlwaysOnVpnPackage(component, ctx.packageName, true, setOf(ctx.packageName))
                } else {
                    dpm.setAlwaysOnVpnPackage(component, ctx.packageName, true)
                }
            } else if (dpm.getAlwaysOnVpnPackage(component) == ctx.packageName) dpm.setAlwaysOnVpnPackage(component, null, false)
        }.onFailure { Log.w(TAG, "always-on VPN: ${it.message}") }
    }

    /** Parent-PIN protected: removes every restriction and gives up ownership. */
    fun release(suspendedByUs: Collection<String>) {
        if (!isOwner) {
            if (isAdmin) dpm.removeActiveAdmin(component)
            return
        }
        setSuspended(suspendedByUs, false)
        setVpnLockdown(false)
        val all = listOf(
            UserManager.DISALLOW_FACTORY_RESET, UserManager.DISALLOW_SAFE_BOOT, UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_ADD_MANAGED_PROFILE, UserManager.DISALLOW_CONFIG_DATE_TIME,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, UserManager.DISALLOW_CONFIG_VPN,
            UserManager.DISALLOW_APPS_CONTROL, UserManager.DISALLOW_DEBUGGING_FEATURES,
        )
        for (r in all) runCatching { dpm.clearUserRestriction(component, r) }
        runCatching { dpm.setUninstallBlocked(component, ctx.packageName, false) }
        @Suppress("DEPRECATION")
        runCatching { dpm.clearDeviceOwnerApp(ctx.packageName) }
    }

    fun lockNow() = runCatching { if (isAdmin) dpm.lockNow() }

    companion object {
        private const val TAG = "AbrakAdmin"

        /** The command for ADB setup, shown in the setup screen. */
        const val ADB_COMMAND = "adb shell dpm set-device-owner ir.abrak.kid/.admin.AbrakAdminReceiver"
    }
}

package ir.abrak.kid.admin

import android.Manifest
import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.telecom.TelecomManager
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
        )
        installWindow = null
        syncInstallWindow()
        vpnBlocked = null
        syncVpn(KidApp.get(ctx).store.policy?.rules?.blockVpnApps ?: true)
        for (r in restrictions) runCatching { dpm.addUserRestriction(component, r) }
            .onFailure { Log.w(TAG, "restriction $r: ${it.message}") }
        // A TV's clock is set from the server instead (see syncClock).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !KidApp.get(ctx).isTv) {
            runCatching { dpm.setAutoTimeEnabled(component, true) }
            runCatching { dpm.setAutoTimeZoneEnabled(component, true) }
        }
        runCatching { dpm.setUninstallBlocked(component, ctx.packageName, true) }
        // Shown by Android's own "disabled by admin" screens ("Learn more").
        runCatching {
            dpm.setShortSupportMessage(component, "این برنامه را ابرک فعلاً بسته است. اگر لازمش داری، از بابا یا مامان وقت بخواه.")
            dpm.setLongSupportMessage(component, "ابرک این برنامه را طبق تنظیمات بابا و مامان بسته است: یا وقت امروز تمام شده، یا الان زمان استراحت است، یا این برنامه مجاز نیست. ابرک را باز کن تا ببینی چرا، یا از آن‌جا وقت بیشتر بخواه.")
        }
        // Developer options give `adb` and "stop app": lock them unless the parent
        // turned on maintenance mode on the phone (PIN-protected).
        val maintenance = KidApp.get(ctx).store.maintenance
        runCatching {
            if (maintenance) dpm.clearUserRestriction(component, UserManager.DISALLOW_DEBUGGING_FEATURES)
            else dpm.addUserRestriction(component, UserManager.DISALLOW_DEBUGGING_FEATURES)
        }
    }

    /**
     * Readies "where is it now?": grants the location permissions and, from
     * Android 11, switches location on if the child turned it off.
     */
    fun prepareLocation() {
        if (!isOwner) return
        // Android tells the user each time an admin grants location access
        // ("your IT admin can access your location"), so grant only what is
        // missing: the notice then shows once, not on every request.
        for (p in listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )) {
            if (ctx.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED) continue
            runCatching { dpm.setPermissionGrantState(component, ctx.packageName, p, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val lm = ctx.getSystemService(android.location.LocationManager::class.java)
            if (lm?.isLocationEnabled == false) runCatching { dpm.setLocationEnabled(component, true) }
        }
    }

    /** Lets in-app calls use the microphone without asking the child. */
    fun grantMic(): Boolean {
        if (!isOwner) return false
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) return true
        return runCatching {
            dpm.setPermissionGrantState(
                component, ctx.packageName, Manifest.permission.RECORD_AUDIO,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
            )
        }.getOrDefault(false)
    }

    /** Lets the chat camera work without asking the child; false when not device owner. */
    fun grantCamera(): Boolean {
        if (!isOwner) return false
        return runCatching {
            dpm.setPermissionGrantState(
                component, ctx.packageName, Manifest.permission.CAMERA,
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
            )
        }.getOrDefault(false)
    }

    private var installWindow: Boolean? = null

    /**
     * APK files (from Telegram, a browser, a file manager) can't be installed,
     * except while the parent opened a short window with the PIN on the phone.
     * Called every tick, so the window closes on time by itself. New apps still
     * stay closed until the parent approves them in کودک‌بان.
     */
    /**
     * Sets the device's clock (and time zone) from the server when it is off
     * by more than a minute. TVs in Iran can't reach Google's time servers, so
     * their clock drifts or resets to a date years back after a power cut.
     * Device owner only; "automatic time" is switched off so Android doesn't
     * undo it (it couldn't reach the time servers anyway).
     */
    private var lastClockSet = 0L

    fun syncClock(serverMs: Long, zoneId: String) {
        if (!isOwner || android.os.Build.VERSION.SDK_INT < 28 || serverMs <= 0) return
        runCatching {
            if (java.util.TimeZone.getDefault().id != zoneId) dpm.setTimeZone(component, zoneId)
        }.onFailure { Log.w(TAG, "time zone: ${it.message}") }
        if (kotlin.math.abs(System.currentTimeMillis() - serverMs) < 60_000) return
        // At most once an hour: if something else (the TV's own broadcast
        // time) keeps putting the clock back, setting it every minute would
        // make the clock jump back and forth, and Android shifts its usage
        // history on every jump.
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastClockSet != 0L && now - lastClockSet < 3_600_000L) return
        lastClockSet = now
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 30) dpm.setAutoTimeEnabled(component, false)
            else dpm.setGlobalSetting(component, android.provider.Settings.Global.AUTO_TIME, "0")
            if (android.os.Build.VERSION.SDK_INT >= 30) dpm.setAutoTimeZoneEnabled(component, false)
            else dpm.setGlobalSetting(component, android.provider.Settings.Global.AUTO_TIME_ZONE, "0")
            if (!dpm.setTime(component, serverMs)) Log.w(TAG, "setTime refused")
        }.onFailure { Log.w(TAG, "clock: ${it.message}") }
    }

    /**
     * Removes [pkg] from the phone without asking (device owner), when a parent
     * chose «حذف از گوشی» in کودک‌بان. Never ابرک itself.
     */
    fun uninstall(pkg: String) {
        if (!isOwner || pkg == ctx.packageName) return
        runCatching {
            dpm.setUninstallBlocked(component, pkg, false)
            dpm.setPackagesSuspended(component, arrayOf(pkg), false)
            val pi = android.app.PendingIntent.getBroadcast(
                ctx, pkg.hashCode(), android.content.Intent(ctx, ir.abrak.core.InstallResultReceiver::class.java),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            ctx.packageManager.packageInstaller.uninstall(pkg, pi.intentSender)
        }.onFailure { Log.w(TAG, "uninstall $pkg: ${it.message}") }
    }

    /** Set while a parent has the phone fully open from کودک‌بان («باز کردن کامل»). */
    @Volatile var openedByParent = false

    fun syncInstallWindow() {
        if (!isOwner) return
        val open = openedByParent || System.currentTimeMillis() < KidApp.get(ctx).store.installUntil
        if (installWindow == open) return
        installWindow = open
        // The same PIN-opened window lets the parent install an APK and also
        // uninstall apps (or clear their data) from Settings.
        for (r in listOf(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, UserManager.DISALLOW_APPS_CONTROL)) runCatching {
            if (open) dpm.clearUserRestriction(component, r)
            else dpm.addUserRestriction(component, r)
        }.onFailure { Log.w(TAG, "install window: ${it.message}") }
    }

    private var vpnBlocked: Boolean? = null

    /**
     * "VPN apps blocked" (on by default) also stops any other VPN from
     * starting (DISALLOW_CONFIG_VPN). Turned off — say, for a TV where the
     * parents use a VPN — other VPNs may run. ابرک's own "internet off" VPN
     * is always-on from the device owner and starts either way.
     * Called every tick with the current rule.
     */
    fun syncVpn(blockRule: Boolean) {
        val block = blockRule && !openedByParent
        if (!isOwner || vpnBlocked == block) return
        vpnBlocked = block
        runCatching {
            if (block) dpm.addUserRestriction(component, UserManager.DISALLOW_CONFIG_VPN)
            else dpm.clearUserRestriction(component, UserManager.DISALLOW_CONFIG_VPN)
        }.onFailure { Log.w(TAG, "vpn restriction: ${it.message}") }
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
        setKiosk(false)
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

    /**
     * Full lock: pins the phone to ابرک (lock task mode) and makes its kiosk
     * screen the home app, so a reboot comes back to it. Packages that draw
     * the in-call screen are allowed too, so calls to the parents (and incoming
     * calls) work; nothing can launch them except a call.
     */
    fun setKiosk(on: Boolean) {
        if (!isOwner) return
        val home = ComponentName(ctx, KIOSK_HOME)
        runCatching {
            if (on) {
                val dialer = runCatching { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()
                // A TV's settings stay reachable from the lock screen when ابرک
                // has lost usage access and needs it back.
                val settings = if (KidApp.get(ctx).isTv) settingsPackages() else emptyList()
                val pkgs = (CALL_PACKAGES + listOfNotNull(dialer)).filter { installed(it) } + settings + ctx.packageName
                dpm.setLockTaskPackages(component, pkgs.distinct().toTypedArray())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    // Power menu (restart, emergency call) and the phone's own lock screen stay.
                    dpm.setLockTaskFeatures(
                        component,
                        DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD,
                    )
                }
                // No phone on a TV: this may refuse there, which must not stop the rest.
                runCatching {
                    dpm.setPermissionGrantState(
                        component, ctx.packageName, Manifest.permission.CALL_PHONE,
                        DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED,
                    )
                }
                ctx.packageManager.setComponentEnabledSetting(home, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                val filter = IntentFilter(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addCategory(Intent.CATEGORY_DEFAULT)
                }
                dpm.addPersistentPreferredActivity(component, filter, home)
            } else {
                dpm.clearPackagePersistentPreferredActivities(component, ctx.packageName)
                ctx.packageManager.setComponentEnabledSetting(home, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                // An empty list also ends lock task mode if it is running.
                dpm.setLockTaskPackages(component, arrayOf())
            }
        }.onFailure { Log.w(TAG, "kiosk $on: ${it.message}") }
    }

    @Suppress("DEPRECATION")
    private fun settingsPackages(): List<String> = listOf(
        android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS, android.provider.Settings.ACTION_SETTINGS,
    ).mapNotNull { a ->
        runCatching { ctx.packageManager.resolveActivity(Intent(a), 0)?.activityInfo?.packageName }.getOrNull()
    }.filter { it != "android" }.distinct()

    /** True when ابرک may pin itself without asking (device owner allow-list). */
    val canPin: Boolean get() = isOwner && dpm.isLockTaskPermitted(ctx.packageName)

    private fun installed(pkg: String) = runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    companion object {
        private const val TAG = "AbrakAdmin"

        /** The command for ADB setup, shown in the setup screen. */
        const val ADB_COMMAND = "adb shell dpm set-device-owner ir.abrak.kid/.admin.AbrakAdminReceiver"

        /** Manifest activity-alias that makes the kiosk screen the home app during a full lock. */
        const val KIOSK_HOME = "ir.abrak.kid.ui.KioskHome"

        /** Telecom and the in-call screens of common phones (AOSP, Google, Samsung). */
        val CALL_PACKAGES = listOf(
            "com.android.server.telecom", "com.android.incallui", "com.android.dialer",
            "com.google.android.dialer", "com.samsung.android.incallui", "com.samsung.android.dialer",
        )
    }
}

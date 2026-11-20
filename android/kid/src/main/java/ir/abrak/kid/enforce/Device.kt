package ir.abrak.kid.enforce

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Process
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import ir.abrak.core.InstalledApp

/** What is installed and which packages must never be blocked. */
class AppCatalog(context: Context) {
    private val ctx = context.applicationContext
    private val pm = ctx.packageManager

    fun launchable(): List<InstalledApp> {
        // Phones list apps under LAUNCHER, TVs under LEANBACK_LAUNCHER (some apps have both).
        @Suppress("DEPRECATION")
        val found = listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER).flatMap {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0)
        }
        return found
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != ctx.packageName }
            .map {
                InstalledApp(
                    pkg = it.packageName,
                    label = pm.getApplicationLabel(it).toString(),
                    system = it.flags and ApplicationInfo.FLAG_SYSTEM != 0 && it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0,
                )
            }
            .sortedBy { it.label }
    }

    /**
     * Never suspended or counted: this app, launchers, keyboards, the default
     * phone and SMS apps, contacts, Settings and emergency info. Blocking these would
     * either break the phone or block emergency calls.
     */
    fun essentials(): Set<String> {
        val s = HashSet<String>()
        s += ctx.packageName
        // A launcher or keyboard that is also an ordinary app in the drawer
        // (the Google app ships "voice typing", for one) must not ride along
        // as essential, or its whole app goes uncounted and unblocked.
        val inDrawer = launchable().map { it.pkg }.toSet()
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.filter { it !in inDrawer }.forEach { s += it }
        val defaultIme = runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')
        }.getOrNull()
        ctx.getSystemService(InputMethodManager::class.java)?.enabledInputMethodList
            ?.map { it.packageName }?.filter { it == defaultIme || it !in inDrawer }?.forEach { s += it }
        runCatching { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage }.getOrNull()?.let { s += it }
        runCatching { Telephony.Sms.getDefaultSmsPackage(ctx) }.getOrNull()?.let { s += it }
        s += listOf(
            "com.android.settings", "com.android.phone", "com.android.server.telecom",
            "com.android.emergency", "com.google.android.dialer", "com.samsung.android.dialer",
            "com.android.dialer", "com.android.systemui", "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            // TV: its settings and the setup screens.
            "com.android.tv.settings", "com.google.android.tungsten.setupwraith",
            // Contacts: saving or looking up a number is part of using the phone.
            "com.samsung.android.app.contacts", "com.android.contacts", "com.google.android.contacts",
        )
        return s
    }

    /** Every app that can act as the home screen. */
    fun homePackages(): Set<String> {
        @Suppress("DEPRECATION")
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()
    }

    /** Apps that offer a VpnService (ways around the internet filter). */
    fun vpnApps(): Set<String> {
        @Suppress("DEPRECATION")
        return pm.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE), 0)
            .map { it.serviceInfo.packageName }
            .filter { it != ctx.packageName }
            .toSet()
    }

    /** Preinstalled by the phone maker (e.g. Samsung "Secure Wi-Fi"), not something the child added. */
    fun isPreinstalled(pkg: String): Boolean = runCatching {
        @Suppress("DEPRECATION")
        pm.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_SYSTEM != 0
    }.getOrDefault(false)

    fun label(pkg: String): String = runCatching {
        @Suppress("DEPRECATION")
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
}

/** Foreground time per app since local midnight, from UsageStatsManager. */
class UsageTracker(context: Context) {
    private val ctx = context.applicationContext
    private val usm = ctx.getSystemService(UsageStatsManager::class.java)

    data class Usage(val minutes: Map<String, Int>, val foreground: String?)

    fun hasPermission(): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun settingsIntent(): Intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Whether the system's "Can't open this app" dialog for a suspended app
     * came up in the last [windowMs] (it runs in package "android").
     */
    fun suspendedDialogShown(windowMs: Long): Boolean {
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(now - windowMs, now) }.getOrNull() ?: return false
        val e = UsageEvents.Event()
        var last: UsageEvents.Event? = null
        var lastPkg = ""
        var lastCls = ""
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == RESUMED) { lastPkg = e.packageName.orEmpty(); lastCls = e.className.orEmpty(); last = e }
        }
        return last != null && lastPkg == "android" && lastCls.contains("Suspended", ignoreCase = true)
    }

    fun today(startOfDayMs: Long, nowMs: Long): Usage {
        val totals = HashMap<String, Long>()
        var current: String? = null
        var since = 0L
        val events = usm.queryEvents(startOfDayMs, nowMs)
        val e = UsageEvents.Event()
        fun close(at: Long) {
            current?.let { totals[it] = (totals[it] ?: 0L) + (at - since).coerceAtLeast(0) }
            current = null
        }
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                RESUMED -> {
                    if (current != e.packageName) {
                        close(e.timeStamp)
                        current = e.packageName
                        since = e.timeStamp
                    }
                }
                PAUSED -> if (e.packageName == current) close(e.timeStamp)
                SCREEN_OFF, SHUTDOWN -> close(e.timeStamp)
            }
        }
        val fg = current
        close(nowMs)
        // Round to whole minutes; 30 s of use counts as a minute so short
        // repeated peeks can't add up for free.
        return Usage(totals.mapValues { ((it.value + 30_000) / 60_000).toInt() }.filterValues { it > 0 }, fg)
    }

    companion object {
        // Numeric values so they work on API 26 (names arrived in API 29/28).
        const val RESUMED = 1 // ACTIVITY_RESUMED / MOVE_TO_FOREGROUND
        const val PAUSED = 2 // ACTIVITY_PAUSED / MOVE_TO_BACKGROUND
        const val SCREEN_OFF = 16 // SCREEN_NON_INTERACTIVE
        const val SHUTDOWN = 26 // DEVICE_SHUTDOWN
    }
}

fun PackageManager.isInstalled(pkg: String): Boolean = runCatching {
    @Suppress("DEPRECATION")
    getPackageInfo(pkg, 0); true
}.getOrDefault(false)

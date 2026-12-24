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
            .plus(if (ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) listOf(InstalledApp(SHAD_WEB, SHAD_LABEL, false)) else emptyList())
            .sortedBy { it.label }
    }

    /**
     * On a TV: apps made for phones only (no TV icon), which the TV's home
     * screen doesn't list. Ones that came with the TV are left out.
     */
    fun phoneOnly(): List<InstalledApp> {
        @Suppress("DEPRECATION")
        val onTvHome = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.toSet()
        return launchable().filter { it.pkg !in onTvHome && it.pkg != SHAD_WEB && !isPreinstalled(it.pkg) }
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

    /**
     * Every app that can act as the home screen. Settings' "FallbackHome"
     * (negative priority, only shown while booting) is not one.
     */
    fun homePackages(): Set<String> {
        @Suppress("DEPRECATION")
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .filter { it.priority >= 0 }
            .map { it.activityInfo.packageName }.toSet()
    }

    /** Screensavers ("Ambient mode" on a TV): on screen, but nobody is using it. */
    fun screensavers(): Set<String> {
        @Suppress("DEPRECATION")
        return pm.queryIntentServices(Intent("android.service.dreams.DreamService"), 0)
            .map { it.serviceInfo.packageName }.toSet() + KNOWN_SCREENSAVERS
    }

    /**
     * A name a parent understands. System pieces of a TV (or phone) get a
     * Persian name that says what they are; everything else its own label.
     */
    fun friendlyLabel(pkg: String, homes: Set<String>, tv: Boolean): String {
        FRIENDLY[pkg]?.let { return it }
        val label = label(pkg)
        if (pkg in homes) {
            val where = if (tv) "صفحه‌ی اصلی تلویزیون" else "صفحه‌ی اصلی گوشی"
            // Several launchers: say which one.
            return if (homes.size > 1 && label != pkg) "$where ($label)" else where
        }
        if (pkg in screensavers()) return "محافظ صفحه ($label)"
        return label
    }

    companion object {
        /**
         * Shad's web page inside ابرک (ShadActivity, TV only). It gets a name
         * of its own so it is counted, limited and approved like any app,
         * while the rest of ابرک stays free.
         */
        const val SHAD_WEB = "ir.abrak.shadweb"
        const val SHAD_LABEL = "شاد (داخل ابرک)"

        val KNOWN_SCREENSAVERS = setOf(
            "com.google.android.apps.tv.dreamx",
            "com.google.android.backdrop",
            "com.android.dreams.basic",
            "com.android.dreams.phototable",
        )

        private val FRIENDLY = mapOf(
            SHAD_WEB to SHAD_LABEL,
            "com.google.android.apps.tv.launcherx" to "صفحه‌ی اصلی تلویزیون (Google TV)",
            "com.google.android.tvlauncher" to "صفحه‌ی اصلی تلویزیون (Android TV)",
            "com.google.android.leanbacklauncher" to "صفحه‌ی اصلی تلویزیون",
            "com.google.android.apps.tv.dreamx" to "محافظ صفحه (Ambient)",
            "com.google.android.backdrop" to "محافظ صفحه (Backdrop)",
            "com.android.tv.settings" to "تنظیمات تلویزیون",
            "com.android.settings" to "تنظیمات",
            "com.google.android.tv" to "کانال‌های زنده (Live Channels)",
            "com.android.tv" to "تلویزیون زنده (آنتن و ورودی‌ها)",
            "com.mediatek.wwtv.tvcenter" to "آنتن و ورودی‌های HDMI",
            "com.mediatek.tvinput" to "آنتن و ورودی‌های HDMI",
            "com.tcl.tvinput" to "آنتن و ورودی‌های HDMI",
            "com.xiaomi.mitv.tvplayer" to "آنتن و ورودی‌های HDMI",
            "com.google.android.katniss" to "دستیار گوگل (جستجوی صوتی)",
            "com.google.android.apps.tv.launcherx.search" to "جستجوی گوگل",
            "com.google.android.youtube.tv" to "یوتیوب",
            "com.google.android.youtube.tvkids" to "یوتیوب کودکان",
            "com.android.vending" to "گوگل پلی",
        )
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

    fun label(pkg: String): String = if (pkg == SHAD_WEB) SHAD_LABEL else runCatching {
        @Suppress("DEPRECATION")
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
}

/** Foreground time per app since local midnight, from UsageStatsManager. */
class UsageTracker(context: Context) {
    private val ctx = context.applicationContext
    private val usm = ctx.getSystemService(UsageStatsManager::class.java)

    /**
     * Screensaver time is not use: the TV is just sitting idle. Only the
     * screensaver itself counts as idle — not every package that happens to
     * offer one (System UI does, and its panels come up while a film plays).
     */
    private fun idle(e: UsageEvents.Event): Boolean =
        e.packageName in AppCatalog.KNOWN_SCREENSAVERS || e.className == "android.service.dreams.DreamActivity"

    /** Who this event belongs to: the package, or Shad's page inside ابرک. */
    private fun owner(e: UsageEvents.Event): String =
        if (e.packageName == ctx.packageName && e.className == ir.abrak.kid.ui.ShadActivity::class.java.name) AppCatalog.SHAD_WEB
        else e.packageName

    data class Usage(val minutes: Map<String, Int>, val foreground: String?)

    /** What the usage history holds since [fromMs], for the parent-mode diagnostics. */
    fun debug(fromMs: Long, nowMs: Long): String {
        val f = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
        val sb = StringBuilder()
        val counts = HashMap<Int, Int>()
        val last = ArrayDeque<String>()
        runCatching {
            val events = eventsBetween(fromMs, nowMs)
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                counts[e.eventType] = (counts[e.eventType] ?: 0) + 1
                if (e.eventType in setOf(RESUMED, PAUSED, SCREEN_OFF, 15, SHUTDOWN, 27)) {
                    last.addLast("${f.format(e.timeStamp)} t${e.eventType} ${e.packageName.takeLast(28)}")
                    if (last.size > 8) last.removeFirst()
                }
            }
        }.onFailure { sb.append("events error: ${it.message}\n") }
        sb.append("events: ").append(counts.toSortedMap().entries.joinToString(" ") { "t${it.key}=${it.value}" }).append('\n')
        last.forEach { sb.append(it).append('\n') }
        runCatching {
            val stats = usm.queryAndAggregateUsageStats(fromMs, nowMs)
            val top = stats.values.filter { it.totalTimeInForeground > 0 }.sortedByDescending { it.totalTimeInForeground }.take(4)
            sb.append("stats: ").append(top.joinToString(" ") { "${it.packageName.takeLast(20)}=${it.totalTimeInForeground / 60_000}m" }).append('\n')
        }.onFailure { sb.append("stats error: ${it.message}\n") }
        // Where the history is at all, in case it sits at the wrong dates
        // (the clock was far off and then set right).
        val g = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
        val day = 86_400_000L
        for ((name, a, b) in listOf(Triple("past30d", nowMs - 30 * day, nowMs), Triple("future10y", nowMs, nowMs + 3650 * day), Triple("all", 0L, nowMs + 3650 * day))) runCatching {
            val ev = usm.queryEvents(a, b)
            val e = UsageEvents.Event()
            var n = 0; var min = Long.MAX_VALUE; var max = 0L; var lastPkg = ""
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e); n++
                min = minOf(min, e.timeStamp); if (e.timeStamp >= max) { max = e.timeStamp; lastPkg = e.packageName }
            }
            sb.append("$name n=$n").append(if (n > 0) " ${g.format(min)} .. ${g.format(max)} ${lastPkg.takeLast(20)}" else "").append('\n')
        }.onFailure { sb.append("$name error: ${it.message}\n") }
        runCatching {
            for (iv in listOf(UsageStatsManager.INTERVAL_DAILY, UsageStatsManager.INTERVAL_YEARLY)) {
                val l = usm.queryUsageStats(iv, 0L, nowMs + 3650 * day)
                val begins = l.map { it.firstTimeStamp }.distinct().sorted()
                sb.append("buckets$iv n=${l.size}").append(if (begins.isNotEmpty()) " ${g.format(begins.first())} .. ${g.format(begins.last())} last=${g.format(l.maxOf { it.lastTimeStamp })}" else "").append('\n')
            }
        }.onFailure { sb.append("buckets error: ${it.message}\n") }
        return sb.toString()
    }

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
        val events = runCatching { eventsBetween(now - windowMs, now) }.getOrNull() ?: return false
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

    /**
     * Usage events between [fromMs] and [toMs]. Asks Android up to years
     * ahead: if the clock was ever set into the future (a TV's wrong date,
     * then put right), Android keeps writing today's events into a file
     * dated in that future, and a query ending "now" skips that file and
     * finds nothing, so nothing was counted. Events after [toMs] are left out.
     */
    private fun eventsBetween(fromMs: Long, toMs: Long): UsageEvents {
        val ev = usm.queryEvents(fromMs, toMs + AHEAD_MS)
        return ev
    }

    /** [excluded]: device-clock ranges whose use isn't counted (parents watching). */
    /** The app that came to the front in the last [windowMs], if any. */
    fun recentForeground(windowMs: Long): String? {
        val now = System.currentTimeMillis()
        val events = runCatching { eventsBetween(now - windowMs, now) }.getOrNull() ?: return null
        val e = UsageEvents.Event()
        var pkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == RESUMED) pkg = owner(e)
        }
        return pkg
    }

    fun today(startOfDayMs: Long, nowMs: Long, excluded: List<LongRange> = emptyList()): Usage {
        val totals = HashMap<String, Long>()
        var current: String? = null
        var since = 0L
        val events = eventsBetween(startOfDayMs, nowMs)
        val e = UsageEvents.Event()
        fun close(at: Long) {
            current?.let {
                var span = (at - since).coerceAtLeast(0)
                for (x in excluded) {
                    val overlap = minOf(at, x.last) - maxOf(since, x.first)
                    if (overlap > 0) span -= overlap
                }
                totals[it] = (totals[it] ?: 0L) + span.coerceAtLeast(0)
            }
            current = null
        }
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.timeStamp > nowMs) break
            when (e.eventType) {
                RESUMED -> if (idle(e)) close(e.timeStamp) else {
                    if (current != owner(e)) {
                        close(e.timeStamp)
                        current = owner(e)
                        since = e.timeStamp
                    }
                }
                PAUSED -> if (owner(e) == current) close(e.timeStamp)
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
        /** How far ahead [eventsBetween] asks; see eventsBetween. */
        private const val AHEAD_MS = 10L * 365 * 86_400_000L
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

package ir.abrak.kid.enforce

import ir.abrak.core.AppMode
import ir.abrak.core.Policy
import ir.abrak.core.Schedule
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * FULL: the phone is pinned to ابرک (only chat and calls to the parents).
 * SLEEP: a "sleep" schedule is on; pinned the same way, with the sleepy
 * screen and no chat, until the schedule ends.
 */
enum class LockReason { FULL, SLEEP, LOCKED, SCHEDULE, TIME_UP }

/** Lock reasons that pin the phone to ابرک's kiosk screen. */
val LockReason?.pinsPhone: Boolean get() = this == LockReason.FULL || this == LockReason.SLEEP

/**
 * Whether this lock takes over the whole screen. On a TV the time running
 * out and the parent's lock do too: there is no phone to keep usable, and
 * live TV and HDMI inputs must stop as well. Schedules still only block apps.
 */
fun LockReason?.pins(tv: Boolean): Boolean =
    pinsPhone || (tv && (this == LockReason.TIME_UP || this == LockReason.LOCKED))

data class Decision(
    val date: LocalDate,
    val limitMin: Int,
    val usedMin: Int,
    val remainingMin: Int,
    val lockReason: LockReason?,
    val scheduleName: String?,
    /** "HH:MM" the active schedule ends, for "see you at 7". */
    val scheduleEnd: String? = null,
    /** Packages that must not open right now. */
    val blocked: Set<String>,
    /** Remaining minutes for apps with their own limit. */
    val perAppRemaining: Map<String, Int>,
    val internetBlocked: Boolean,
    /** Next time something changes on its own (schedule edge), for timers. */
    val minutesUntilScheduleChange: Int?,
)

/**
 * Pure rule evaluation, no Android APIs, so it is unit-tested on the JVM.
 *
 * - `always` apps and [essentials] (launcher, phone, keyboard, this app) never
 *   count and never block.
 * - `block` apps always block; apps installed after pairing that the parent
 *   hasn't ruled on block when approve_new_apps is on; VPN apps block when
 *   block_vpn_apps is on.
 * - `limit` apps block when their own minutes run out.
 * - When locked, inside a schedule window, or out of daily minutes, every
 *   launchable app except the above exceptions blocks.
 */
object PolicyEngine {

    fun evaluate(
        policy: Policy,
        now: LocalDateTime,
        usageMin: Map<String, Int>,
        launchable: Set<String>,
        essentials: Set<String>,
        vpnApps: Set<String>,
        unapproved: Set<String>,
        /** The parent unlocked a full lock on the phone with the PIN, for this policy version only. */
        fullLockBypassed: Boolean = false,
    ): Decision {
        val rules = policy.rules
        val today = now.toLocalDate()
        val modes = rules.apps.associate { it.pkg to it }
        val exempt = essentials + rules.apps.filter { it.mode == AppMode.ALWAYS }.map { it.pkg }

        val extra = if (policy.date == today.toString()) policy.todayExtraMin else 0
        val limit = (rules.dailyLimitMin + extra).coerceIn(0, 24 * 60)
        val used = usageMin.filterKeys { it !in exempt }.values.sum()
        val remaining = (limit - used).coerceAtLeast(0)

        val windows = rules.schedules.filter { inWindow(it, now) }
        val active = windows.firstOrNull { it.kind == "sleep" } ?: windows.firstOrNull()
        val full = rules.fullLock && !fullLockBypassed
        // Bedtime closes everything, messengers and "always" apps included.
        val sleeping = active?.kind == "sleep" && !fullLockBypassed
        val reason = when {
            full -> LockReason.FULL
            sleeping -> LockReason.SLEEP
            rules.locked -> LockReason.LOCKED
            active != null -> LockReason.SCHEDULE
            remaining <= 0 -> LockReason.TIME_UP
            else -> null
        }

        val blocked = HashSet<String>()
        val perApp = HashMap<String, Int>()
        for (r in rules.apps) {
            when (r.mode) {
                AppMode.BLOCK -> blocked += r.pkg
                AppMode.LIMIT -> {
                    val left = (r.limitMin - (usageMin[r.pkg] ?: 0)).coerceAtLeast(0)
                    perApp[r.pkg] = left
                    if (left <= 0) blocked += r.pkg
                }
            }
        }
        if (rules.approveNewApps) blocked += unapproved.filter { it !in modes }
        if (rules.blockVpnApps) blocked += vpnApps.filter { modes[it]?.mode != AppMode.ALWAYS }
        if (reason != null) blocked += launchable
        // Under a full lock even "always" apps close; only essentials (launcher,
        // keyboard, dialer…) stay unsuspended so the phone itself keeps working.
        blocked -= if (full || sleeping) essentials else exempt

        return Decision(
            date = today, limitMin = limit, usedMin = used, remainingMin = remaining,
            lockReason = reason, scheduleName = active?.name, scheduleEnd = active?.end, blocked = blocked,
            perAppRemaining = perApp, internetBlocked = rules.internetBlocked,
            minutesUntilScheduleChange = minutesToNextEdge(rules.schedules, now),
        )
    }

    /** Go weekday numbering: 0 = Sunday ... 6 = Saturday. */
    private fun goWeekday(d: LocalDate): Int = d.dayOfWeek.value % 7

    private fun appliesOn(s: Schedule, d: LocalDate) = s.days.isEmpty() || goWeekday(d) in s.days

    fun inWindow(s: Schedule, now: LocalDateTime): Boolean {
        val start = parse(s.start) ?: return false
        val end = parse(s.end) ?: return false
        val t = now.toLocalTime()
        val d = now.toLocalDate()
        return when {
            start == end -> false
            start < end -> appliesOn(s, d) && t >= start && t < end
            // Crosses midnight: the evening part belongs to today's day, the
            // morning part to yesterday's.
            else -> (appliesOn(s, d) && t >= start) || (appliesOn(s, d.minusDays(1)) && t < end)
        }
    }

    private fun minutesToNextEdge(schedules: List<Schedule>, now: LocalDateTime): Int? {
        val t = now.toLocalTime()
        return schedules.flatMap { listOfNotNull(parse(it.start), parse(it.end)) }
            .map { edge ->
                val diff = java.time.Duration.between(t, edge).toMinutes().toInt()
                if (diff <= 0) diff + 24 * 60 else diff
            }.minOrNull()
    }

    private fun parse(s: String): LocalTime? = runCatching { LocalTime.parse(s) }.getOrNull()
}

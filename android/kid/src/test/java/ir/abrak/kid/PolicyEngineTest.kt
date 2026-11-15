package ir.abrak.kid

import ir.abrak.core.AppMode
import ir.abrak.core.AppRule
import ir.abrak.core.Policy
import ir.abrak.core.Rules
import ir.abrak.core.Schedule
import ir.abrak.kid.enforce.LockReason
import ir.abrak.kid.enforce.PolicyEngine
import ir.abrak.kid.enforce.pins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class PolicyEngineTest {
    private val yt = "com.google.android.youtube"
    private val game = "com.example.game"
    private val school = "ir.medu.shad"
    private val launcher = "com.sec.android.app.launcher"
    private val launchable = setOf(yt, game, school, launcher)

    private fun policy(rules: Rules, date: String = "2026-11-12", extra: Int = 0) =
        Policy(version = 1, date = date, todayExtraMin = extra, rules = rules)

    private fun eval(p: Policy, at: String, usage: Map<String, Int> = emptyMap()) = PolicyEngine.evaluate(
        p, LocalDateTime.parse(at), usage, launchable, essentials = setOf(launcher),
        vpnApps = emptySet(), unapproved = emptySet(),
    )

    @Test
    fun remainingAndExtraOnlyToday() {
        val p = policy(Rules(dailyLimitMin = 60), extra = 30)
        val d = eval(p, "2026-11-12T10:00", mapOf(yt to 50))
        assertEquals(90, d.limitMin)
        assertEquals(40, d.remainingMin)
        assertNull(d.lockReason)
        // Next day the extra no longer applies.
        val n = eval(p, "2026-11-13T10:00", mapOf(yt to 50))
        assertEquals(60, n.limitMin)
    }

    @Test
    fun timeUpBlocksAllButExemptions() {
        val p = policy(Rules(dailyLimitMin = 30, apps = listOf(AppRule(school, mode = AppMode.ALWAYS))))
        val d = eval(p, "2026-11-12T10:00", mapOf(yt to 25, game to 10, school to 120))
        assertEquals(LockReason.TIME_UP, d.lockReason)
        assertEquals(35, d.usedMin) // school app not counted
        assertEquals(setOf(yt, game), d.blocked)
    }

    @Test
    fun perAppLimit() {
        val p = policy(Rules(dailyLimitMin = 300, apps = listOf(AppRule(yt, mode = AppMode.LIMIT, limitMin = 20))))
        val d = eval(p, "2026-11-12T10:00", mapOf(yt to 20))
        assertNull(d.lockReason)
        assertEquals(setOf(yt), d.blocked)
        assertEquals(0, d.perAppRemaining[yt])
    }

    @Test
    fun sleepWindowCrossesMidnight() {
        val sleep = Schedule(name = "خواب", kind = "sleep", start = "22:00", end = "07:00")
        val p = policy(Rules(dailyLimitMin = 300, schedules = listOf(sleep)), date = "2026-11-13")
        assertEquals(LockReason.SLEEP, eval(p, "2026-11-12T23:30").lockReason)
        assertEquals(LockReason.SLEEP, eval(p, "2026-11-13T06:59").lockReason)
        assertNull(eval(p, "2026-11-13T07:00").lockReason)
        assertNull(eval(p, "2026-11-13T21:59").lockReason)
    }

    @Test
    fun scheduleDaysUseGoWeekday() {
        // 2026-11-12 is a Thursday (Go weekday 4); school only Sat(6)..Wed(3).
        val schoolTime = Schedule(name = "مدرسه", kind = "school", days = listOf(6, 0, 1, 2, 3), start = "07:30", end = "13:00")
        val p = policy(Rules(schedules = listOf(schoolTime)))
        assertNull(eval(p, "2026-11-12T09:00").lockReason)
        assertEquals(LockReason.SCHEDULE, eval(p, "2026-11-14T09:00").lockReason) // Saturday
    }

    @Test
    fun lockedOverridesEverything() {
        val p = policy(Rules(dailyLimitMin = 600, locked = true))
        val d = eval(p, "2026-11-12T10:00")
        assertEquals(LockReason.LOCKED, d.lockReason)
        assertFalse(launcher in d.blocked)
        assertTrue(yt in d.blocked)
    }

    @Test
    fun unapprovedAndVpnApps() {
        val vpn = "com.example.vpn"
        val p = policy(Rules(dailyLimitMin = 600))
        val d = PolicyEngine.evaluate(p, LocalDateTime.parse("2026-11-12T10:00"), emptyMap(), launchable + vpn,
            setOf(launcher), vpnApps = setOf(vpn), unapproved = setOf(game))
        assertEquals(setOf(vpn, game), d.blocked)
    }

    @Test
    fun fullLockBlocksEvenAlwaysApps() {
        val rules = Rules(
            dailyLimitMin = 600, fullLock = true,
            apps = listOf(AppRule(pkg = school, mode = AppMode.ALWAYS)),
        )
        val d = eval(policy(rules), "2026-11-12T10:00")
        assertEquals(LockReason.FULL, d.lockReason)
        assertTrue(school in d.blocked)
        assertTrue(yt in d.blocked)
        assertFalse(launcher in d.blocked) // essentials keep the phone working
    }

    @Test
    fun fullLockWinsOverOrdinaryLockAndCanBeBypassedWithPin() {
        val p = policy(Rules(dailyLimitMin = 600, fullLock = true, locked = true))
        assertEquals(LockReason.FULL, eval(p, "2026-11-12T10:00").lockReason)
        val bypassed = PolicyEngine.evaluate(
            p, LocalDateTime.parse("2026-11-12T10:00"), emptyMap(), launchable, essentials = setOf(launcher),
            vpnApps = emptySet(), unapproved = emptySet(), fullLockBypassed = true,
        )
        // The ordinary lock still applies once the full lock is lifted on the phone.
        assertEquals(LockReason.LOCKED, bypassed.lockReason)
    }

    @Test
    fun bedtimeIsAFullLock() {
        val rules = Rules(
            dailyLimitMin = 600,
            schedules = listOf(
                Schedule(name = "مدرسه", kind = "school", start = "21:00", end = "23:00"),
                Schedule(name = "خواب", kind = "sleep", start = "22:00", end = "07:00"),
            ),
            apps = listOf(AppRule(pkg = school, mode = AppMode.ALWAYS)),
        )
        // Overlapping windows: sleep wins, and even "always" apps close.
        val night = eval(policy(rules), "2026-11-12T22:30")
        assertEquals(LockReason.SLEEP, night.lockReason)
        assertEquals("07:00", night.scheduleEnd)
        assertTrue(school in night.blocked)
        assertFalse(launcher in night.blocked)
        // After midnight, still the same night.
        assertEquals(LockReason.SLEEP, eval(policy(rules), "2026-11-13T06:59").lockReason)
        // Other schedules keep the ordinary lock with "always" apps open.
        val evening = eval(policy(rules), "2026-11-12T21:30")
        assertEquals(LockReason.SCHEDULE, evening.lockReason)
        assertFalse(school in evening.blocked)
        // Morning: free again.
        assertNull(eval(policy(rules), "2026-11-13T07:00").lockReason)
    }

    @Test
    fun `a TV covers the whole screen for time up and the parent's lock`() {
        // Phone: only the full lock and bedtime pin the screen.
        assertFalse(LockReason.TIME_UP.pins(tv = false))
        assertFalse(LockReason.LOCKED.pins(tv = false))
        assertTrue(LockReason.SLEEP.pins(tv = false))
        assertTrue(LockReason.FULL.pins(tv = false))
        // TV: also time up and the plain lock; schedules and single apps still don't.
        assertTrue(LockReason.TIME_UP.pins(tv = true))
        assertTrue(LockReason.LOCKED.pins(tv = true))
        assertTrue(LockReason.SLEEP.pins(tv = true))
        assertFalse(LockReason.SCHEDULE.pins(tv = true))
        assertFalse((null as LockReason?).pins(tv = true))
    }
}

package ir.abrak.parent

import ir.abrak.core.ApiException
import ir.abrak.core.AppMode
import ir.abrak.core.Fa
import ir.abrak.core.Schedule
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

/** Text helpers for کودک‌بان. Pure Kotlin so it can be unit-tested on the JVM. */
object Format {
    /** Week in Persian order (Saturday first) with the server's numbering (0 = Sunday). */
    val weekDays: List<Pair<Int, String>> = listOf(6 to "ش", 0 to "ی", 1 to "د", 2 to "س", 3 to "چ", 4 to "پ", 5 to "ج")

    private val hhmm = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

    /** Server timestamps are RFC 3339; Go's zero time means "never". */
    fun parseTime(s: String): Instant? {
        if (s.isBlank()) return null
        val t = runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull() ?: return null
        return t.takeIf { it.epochSecond > 0 }
    }

    fun ago(s: String, now: Instant = Instant.now()): String {
        val t = parseTime(s) ?: return "نامشخص"
        val sec = Duration.between(t, now).seconds.coerceAtLeast(0)
        return when {
            sec < 60 -> "همین الان"
            sec < 3600 -> "${Fa.num((sec / 60).toInt())} دقیقه پیش"
            sec < 86400 -> "${Fa.num((sec / 3600).toInt())} ساعت پیش"
            else -> "${Fa.num((sec / 86400).toInt())} روز پیش"
        }
    }

    /** Whole minutes until [s]; 0 if it has passed or can't be read. */
    fun minutesUntil(s: String, now: Instant = Instant.now()): Int {
        val t = parseTime(s) ?: return 0
        return ((Duration.between(now, t).seconds + 59) / 60).toInt().coerceAtLeast(0)
    }

    fun validTime(s: String): Boolean = hhmm.matches(s)

    private val phoneRe = Regex("^\\+?[0-9]{3,15}$")

    /** "۰۹۱۲ ۱۲۳-۴۵۶۷" -> "09121234567"; null if it isn't a phone number the server accepts. */
    fun phone(input: String): String? {
        val p = Fa.toLatinDigits(input).filter { it.isDigit() || it == '+' }
        return p.takeIf { phoneRe.matches(it) }
    }

    /** HH:MM in the phone's time zone for a server timestamp. */
    fun clock(s: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String? {
        val t = parseTime(s)?.atZone(zone) ?: return null
        return Fa.digits(String.format(java.util.Locale.ROOT, "%02d:%02d", t.hour, t.minute))
    }

    /** "7", "30" -> "07:30"; null when out of range. */
    fun time(hour: String, minute: String): String? {
        val h = Fa.toLatinDigits(hour).toIntOrNull() ?: return null
        val m = Fa.toLatinDigits(minute).ifBlank { "0" }.toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        // Locale.ROOT: a Persian system locale would print Persian digits, which the server rejects.
        return String.format(java.util.Locale.ROOT, "%02d:%02d", h, m)
    }

    fun days(days: List<Int>): String =
        if (days.isEmpty() || days.toSet().size == 7) "هر روز"
        else weekDays.filter { it.first in days }.joinToString(" ") { it.second }

    fun scheduleKind(kind: String): String = when (kind) {
        "sleep" -> "خواب"
        "school" -> "مدرسه"
        else -> "دلخواه"
    }

    fun scheduleLine(s: Schedule): String {
        val overnight = if (s.end < s.start) " (تا فردا)" else ""
        return "${Fa.digits(s.start)} تا ${Fa.digits(s.end)}$overnight · ${days(s.days)}"
    }

    /** Wording from the approved mockup. */
    fun mode(mode: String): String = when (mode) {
        AppMode.ALWAYS -> "همیشه مجاز"
        AppMode.BLOCK -> "مسدود"
        AppMode.LIMIT -> "با سقف"
        else -> "مجاز"
    }

    fun greeting(hour: Int): String = when (hour) {
        in 5..10 -> "صبح بخیر"
        in 11..15 -> "ظهر بخیر"
        in 16..19 -> "عصر بخیر"
        else -> "شب بخیر"
    }

    /** Minutes since midnight for a valid "HH:MM". */
    fun minuteOfDay(hhmm: String): Int = hhmm.substring(0, 2).toInt() * 60 + hhmm.substring(3, 5).toInt()

    /**
     * Parts of one day (minute ranges) covered by [schedules] on [weekday]
     * (0 = Sunday). A window that crosses midnight is drawn as two parts.
     */
    fun dayParts(schedules: List<Schedule>, weekday: Int): List<Triple<Int, Int, String>> = buildList {
        for (s in schedules) {
            if (!validTime(s.start) || !validTime(s.end)) continue
            if (s.days.isNotEmpty() && weekday !in s.days) continue
            val a = minuteOfDay(s.start)
            val b = minuteOfDay(s.end)
            if (b > a) add(Triple(a, b, s.kind)) else {
                add(Triple(a, 1440, s.kind))
                if (b > 0) add(Triple(0, b, s.kind))
            }
        }
    }

    fun modeHelp(mode: String): String = when (mode) {
        AppMode.ALWAYS -> "همیشه باز می‌شود و از وقت روزانه کم نمی‌کند (مثل تلفن و اپ‌های درسی)."
        AppMode.BLOCK -> "هیچ‌وقت باز نمی‌شود."
        AppMode.LIMIT -> "سقف جدای خودش را دارد و از وقت روزانه هم کم می‌کند."
        else -> "باز می‌شود و از وقت روزانه کم می‌کند."
    }

    fun alertTitle(type: String): String = when (type) {
        "offline" -> "گوشی در دسترس نیست"
        "back_online" -> "گوشی دوباره وصل شد"
        "clock_changed" -> "ساعت گوشی دست‌کاری شده"
        "permissions_revoked" -> "دسترسی‌های ابرک غیرفعال شده"
        "vpn_app_detected" -> "اپ VPN پیدا شد"
        "app_installed" -> "اپ جدید نصب شد"
        "safe_mode" -> "گوشی در حالت ایمن بالا آمده"
        "second_space_detected" -> "فضای دوم یا کاربر دوم پیدا شد"
        "admin_disable_attempt" -> "تلاش برای غیرفعال کردن ابرک"
        "tamper" -> "تلاش برای دور زدن ابرک"
        else -> "هشدار"
    }

    /** Alerts that mean the phone may be unprotected right now. */
    fun alertSerious(type: String): Boolean = type !in setOf("back_online", "app_installed")

    fun deviceMode(mode: String): String = if (mode == "full") "حالت کامل" else "حالت سبک"

    /** Age from a Gregorian birth year; null when unknown or implausible. */
    fun age(birthYear: Int, today: LocalDate = LocalDate.now()): Int? =
        if (birthYear <= 0) null else (today.year - birthYear).takeIf { it in 0..25 }

    /** The Jalali year a parent typed (e.g. 1394) -> stored Gregorian year; 0 = not given. */
    fun birthYearFromInput(text: String, today: LocalDate = LocalDate.now()): Int? {
        val t = Fa.toLatinDigits(text).trim()
        if (t.isEmpty()) return 0
        val jy = t.toIntOrNull() ?: return null
        val gy = Fa.gregorianFromJalaliYear(jy)
        return gy.takeIf { today.year - it in 0..25 }
    }

    fun birthYearToInput(birthYear: Int): String =
        if (birthYear <= 0) "" else Fa.num(birthYear - 621)

    /** "2026-11-12" -> "پنجشنبه ۲۱ آبان" */
    fun day(date: String): String =
        runCatching { Fa.dateTitle(LocalDate.parse(date)) }.getOrDefault(Fa.digits(date))

    fun error(e: Throwable): String = when {
        e is ApiException && e.code == 401 -> "دسترسی این گوشی به سرور لغو شده است"
        e is ApiException && e.code == 404 -> "پیدا نشد؛ شاید قبلاً حذف شده باشد"
        e is ApiException && e.code == 400 -> "سرور این مقدار را نپذیرفت"
        e is ApiException -> "خطای سرور (${Fa.num(e.code)})"
        else -> "اتصال به سرور برقرار نشد. اینترنت را بررسی کنید."
    }
}

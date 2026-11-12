package ir.abrak.core

/** Persian formatting helpers used by both apps' UI. */
object Fa {
    private const val DIGITS = "۰۱۲۳۴۵۶۷۸۹"

    fun digits(s: String): String = buildString(s.length) {
        for (c in s) append(if (c in '0'..'9') DIGITS[c - '0'] else c)
    }

    fun num(n: Int): String = digits(n.toString())

    /** 105 -> "۱:۴۵" */
    fun clock(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        return digits("%d:%02d".format(m / 60, m % 60))
    }

    /** 105 -> "۱ ساعت و ۴۵ دقیقه" */
    fun duration(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> "${num(r)} دقیقه"
            r == 0 -> "${num(h)} ساعت"
            else -> "${num(h)} ساعت و ${num(r)} دقیقه"
        }
    }

    private val months = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
    private val weekdays = listOf("دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه", "شنبه", "یکشنبه") // ISO Monday first

    /** Gregorian → Jalali (algorithm from jalaali-js, valid 1600–3177). */
    fun toJalali(gy: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 + gd + gdm[gm - 1]
        var jy = -1595 + 33 * (days / 12053)
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm = if (days < 186) 1 + days / 31 else 7 + (days - 186) / 30
        val jd = 1 + if (days < 186) days % 31 else (days - 186) % 30
        return Triple(jy, jm, jd)
    }

    /** "پنجشنبه ۲۲ آبان" */
    fun dateTitle(d: java.time.LocalDate): String {
        val (_, m, day) = toJalali(d.year, d.monthValue, d.dayOfMonth)
        return "${weekdays[d.dayOfWeek.value - 1]} ${num(day)} ${months[m - 1]}"
    }

    /** Jalali year for a Gregorian year (approximate, for ages). */
    fun gregorianFromJalaliYear(jy: Int): Int = jy + 621

    /** Accepts Persian/Arabic digits typed on a Persian keyboard. */
    fun toLatinDigits(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                else -> c
            },
        )
    }
}

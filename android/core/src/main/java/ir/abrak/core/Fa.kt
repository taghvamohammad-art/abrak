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

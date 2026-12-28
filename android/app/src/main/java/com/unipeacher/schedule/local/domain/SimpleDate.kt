package com.unipeacher.schedule.local.domain

import java.util.Calendar
import java.util.TimeZone

/**
 * Pure Kotlin calendar date utility (proleptic Gregorian YYYY-MM-DD).
 *
 * Uses Howard Hinnant's exact civil <-> epoch-day integer arithmetic so it is
 * 100% timezone-safe, DST-proof, and works on Android minSdk 24+ without
 * requiring java.time core library desugaring.
 */
data class SimpleDate(
    val year: Int,
    val month: Int, // 1..12
    val day: Int    // 1..31
) : Comparable<SimpleDate> {

    val epochDay: Long by lazy { toEpochDay(year, month, day) }

    /** Weekday matching Python date.weekday(): 0 = Monday .. 6 = Sunday. */
    val weekday: Int
        get() = (((epochDay + 3L) % 7L + 7L) % 7L).toInt()

    val iso: String
        get() = format(year, month, day)

    val yearMonth: String
        get() = "%04d-%02d".format(year, month)

    fun addDays(days: Int): SimpleDate = fromEpochDay(epochDay + days.toLong())

    fun addDays(days: Long): SimpleDate = fromEpochDay(epochDay + days)

    fun daysUntil(other: SimpleDate): Long = other.epochDay - epochDay

    fun isoWeekMonday(): SimpleDate = addDays(-weekday)

    fun withDayClamped(targetDay: Int): SimpleDate =
        SimpleDate(year, month, minOf(targetDay, daysInMonth(year, month)))

    override fun compareTo(other: SimpleDate): Int {
        var c = year.compareTo(other.year)
        if (c != 0) return c
        c = month.compareTo(other.month)
        if (c != 0) return c
        return day.compareTo(other.day)
    }

    override fun toString(): String = iso

    companion object {
        private val ISO_DATE_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")
        private val TIME_REGEX = Regex("""^\d{2}:\d{2}$""")
        private val STRICT_TIME_REGEX = Regex("""^(?:[01]\d|2[0-3]):[0-5]\d$""")
        private val YEAR_MONTH_REGEX = Regex("""^\d{4}-(0[1-9]|1[0-2])$""")

        /**
         * Parses a 'YYYY-MM-DD' string into a SimpleDate, or returns null if invalid.
         * Matches Python special_days.parse_ymd (accepts trailing characters after first 10).
         */
        fun parseLenient(raw: String?): SimpleDate? {
            if (raw == null) return null
            val trimmed = raw.trim()
            if (trimmed.length < 10) return null
            val parts = trimmed.substring(0, 10).split('-')
            if (parts.size != 3) return null
            val y = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            val d = parts[2].toIntOrNull() ?: return null
            return ofOrNull(y, m, d)
        }

        /** Strict 'YYYY-MM-DD' parser matching app.py DATE_RE + date.fromisoformat. */
        fun parse(raw: String?): SimpleDate? {
            if (raw == null) return null
            val s = raw.trim()
            if (!ISO_DATE_REGEX.matches(s)) return null
            val y = s.substring(0, 4).toIntOrNull() ?: return null
            val m = s.substring(5, 7).toIntOrNull() ?: return null
            val d = s.substring(8, 10).toIntOrNull() ?: return null
            return ofOrNull(y, m, d)
        }

        fun of(year: Int, month: Int, day: Int): SimpleDate {
            require(isValidDate(year, month, day)) { "Invalid date: $year-$month-$day" }
            return SimpleDate(year, month, day)
        }

        fun ofOrNull(year: Int, month: Int, day: Int): SimpleDate? =
            if (isValidDate(year, month, day)) SimpleDate(year, month, day) else null

        fun isValidDate(year: Int, month: Int, day: Int): Boolean {
            if (year < 1 || year > 9999) return false
            if (month < 1 || month > 12) return false
            return day in 1..daysInMonth(year, month)
        }

        fun isLeapYear(year: Int): Boolean =
            (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

        fun daysInMonth(year: Int, month: Int): Int = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (isLeapYear(year)) 29 else 28
            else -> throw IllegalArgumentException("Invalid month: $month")
        }

        /** Clamp (year, month, day) to the last day of that month (e.g. Feb 29 -> Feb 28 in non-leap year). */
        fun clamp(year: Int, month: Int, day: Int): SimpleDate {
            val clampedDay = minOf(maxOf(day, 1), daysInMonth(year, month))
            return SimpleDate(year, month, clampedDay)
        }

        fun format(year: Int, month: Int, day: Int): String =
            "%04d-%02d-%02d".format(year, month, day)

        fun format(date: SimpleDate): String = date.iso

        fun addDays(date: SimpleDate, days: Int): SimpleDate = date.addDays(days)

        fun daysBetween(start: SimpleDate, end: SimpleDate): Long = end.epochDay - start.epochDay

        fun weekday(date: SimpleDate): Int = date.weekday

        fun isoWeekMonday(date: SimpleDate): SimpleDate = date.isoWeekMonday()

        fun compare(a: SimpleDate, b: SimpleDate): Int = a.compareTo(b)

        fun toEpochDay(year: Int, month: Int, day: Int): Long {
            val y = year.toLong()
            val m = month.toLong()
            val d = day.toLong()
            val yAdj = y - if (m <= 2L) 1L else 0L
            val era = (if (yAdj >= 0L) yAdj else yAdj - 399L) / 400L
            val yoe = yAdj - era * 400L
            val mp = m + if (m > 2L) -3L else 9L
            val doy = (153L * mp + 2L) / 5L + d - 1L
            val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
            return era * 146097L + doe - 719468L
        }

        fun fromEpochDay(epochDay: Long): SimpleDate {
            val z = epochDay + 719468L
            val era = (if (z >= 0L) z else z - 146096L) / 146097L
            val doe = z - era * 146097L
            val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
            val y = yoe + era * 400L
            val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
            val mp = (5L * doy + 2L) / 153L
            val d = (doy - (153L * mp + 2L) / 5L + 1L).toInt()
            val m = (mp + if (mp < 10L) 3L else -9L).toInt()
            val year = (y + if (m <= 2) 1L else 0L).toInt()
            return SimpleDate(year, m, d)
        }

        fun todayInZone(zoneId: String = "Asia/Shanghai"): SimpleDate {
            val cal = Calendar.getInstance(TimeZone.getTimeZone(zoneId))
            return SimpleDate(
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH)
            )
        }

        fun nowDateTimeInZone(zoneId: String = "Asia/Shanghai"): String {
            val cal = Calendar.getInstance(TimeZone.getTimeZone(zoneId))
            return "%04d-%02d-%02d %02d:%02d:%02d".format(
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH) + 1,
                cal.get(Calendar.DAY_OF_MONTH),
                cal.get(Calendar.HOUR_OF_DAY),
                cal.get(Calendar.MINUTE),
                cal.get(Calendar.SECOND)
            )
        }

        fun nowHourInZone(zoneId: String = "Asia/Shanghai"): Int {
            val cal = Calendar.getInstance(TimeZone.getTimeZone(zoneId))
            return cal.get(Calendar.HOUR_OF_DAY)
        }

        /** Matches Python app.py t2m("HH:MM") -> minutes from midnight. */
        fun parseHHMM(time: String): Int {
            val parts = time.split(':')
            return parts[0].toInt() * 60 + parts[1].toInt()
        }

        fun parseHHMMOrNull(time: String?): Int? {
            if (time == null) return null
            val s = time.trim()
            if (!TIME_REGEX.matches(s)) return null
            val h = s.substring(0, 2).toIntOrNull() ?: return null
            val m = s.substring(3, 5).toIntOrNull() ?: return null
            return h * 60 + m
        }

        fun isValidHHMM(time: String?): Boolean =
            time != null && STRICT_TIME_REGEX.matches(time.trim())

        fun matchesTimePattern(time: String?): Boolean =
            time != null && TIME_REGEX.matches(time)

        /** Matches Python app.py m2t(minutes) -> "HH:MM". */
        fun formatHHMM(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)

        /** Matches Python app.py valid_month("YYYY-MM"). */
        fun isValidYearMonth(ym: String?): Boolean =
            ym != null && YEAR_MONTH_REGEX.matches(ym)

        /** Returns (firstDay, lastDay) for 'YYYY-MM'. */
        fun monthBounds(ym: String): Pair<SimpleDate, SimpleDate> {
            val y = ym.substring(0, 4).toInt()
            val m = ym.substring(5, 7).toInt()
            val first = SimpleDate(y, m, 1)
            val last = SimpleDate(y, m, daysInMonth(y, m))
            return first to last
        }

        /** Shifts 'YYYY-MM' by delta months. Matches app.py _shift_month. */
        fun shiftMonth(ym: String, delta: Int): String {
            val y = ym.substring(0, 4).toInt()
            val m = ym.substring(5, 7).toInt()
            val idx = y * 12 + (m - 1) + delta
            val ny = Math.floorDiv(idx, 12)
            val nm = Math.floorMod(idx, 12) + 1
            return "%04d-%02d".format(ny, nm)
        }

        /**
         * Exact port of Python app.py `week_num(week1_str, d)`.
         * Returns 1-based teaching week number, or null if week1 is blank/invalid or before week 1.
         */
        fun weekNumberFor(date: SimpleDate, week1Str: String?): Int? {
            if (week1Str.isNullOrEmpty()) return null
            val w1 = parse(week1Str) ?: return null
            val delta = daysBetween(w1, date.isoWeekMonday())
            if (delta < 0L) return null
            return (delta / 7L).toInt() + 1
        }
    }
}

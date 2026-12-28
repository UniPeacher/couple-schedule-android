package com.unipeacher.schedule.local.domain

/**
 * Exact port of Python app.py week_spec and weekdays parsing/formatting helpers.
 */
object WeekSpecParser {

    /**
     * One parsed week range.
     * @param lo start week (inclusive, lo <= hi)
     * @param hi end week (inclusive)
     * @param parity 0 = every week, 1 = odd week (单), 2 = even week (双)
     */
    data class WeekRange(val lo: Int, val hi: Int, val parity: Int)

    private val RANGE_REGEX = Regex("""^(\d+)(?:-(\d+))?$""")
    private val WEEKDAY_SHORT_NAMES = arrayOf("一", "二", "三", "四", "五", "六", "日")
    private val WORKDAYS = setOf(0, 1, 2, 3, 4)
    private val WEEKEND = setOf(5, 6)

    /**
     * Exact port of `parse_week_spec(spec)` from app.py.
     * Examples: "2-17", "2-16双", "1-15单", "1-4,9-12", "1-4,6-10双".
     * Normalizes Chinese commas (，), Chinese/en-dash/em-dash ranges (–/—/～/~), removes "周" and whitespace.
     * Returns null when empty or unparseable.
     */
    fun parseWeekSpec(spec: String?): List<WeekRange>? {
        if (spec == null) return null
        val normalized = spec
            .replace("，", ",")
            .replace("–", "-")
            .replace("—", "-")
            .replace("～", "-")
            .replace("~", "-")
            .replace("周", "")
            .replace(" ", "")
            .replace("\t", "")
            .replace("\n", "")
            .replace("\r", "")
        val parts = mutableListOf<WeekRange>()
        for (item in normalized.split(',')) {
            if (item.isEmpty()) continue
            var raw = item
            val parity = when {
                raw.endsWith("单") -> {
                    raw = raw.dropLast(1)
                    1
                }
                raw.endsWith("双") -> {
                    raw = raw.dropLast(1)
                    2
                }
                else -> 0
            }
            val match = RANGE_REGEX.matchEntire(raw) ?: return null
            var lo = match.groupValues[1].toIntOrNull() ?: return null
            var hi = match.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: lo
            if (lo > hi) {
                val tmp = lo
                lo = hi
                hi = tmp
            }
            parts.add(WeekRange(lo, hi, parity))
        }
        return if (parts.isEmpty()) null else parts
    }

    /** Matches Python app.py `spec_matches(parts, n)`. */
    fun specMatches(parts: List<WeekRange>, weekNumber: Int): Boolean {
        for (r in parts) {
            if (weekNumber in r.lo..r.hi) {
                when (r.parity) {
                    0 -> return true
                    1 -> if (weekNumber % 2 == 1) return true
                    2 -> if (weekNumber % 2 == 0) return true
                }
            }
        }
        return false
    }

    /**
     * Exact port of `parse_weekdays(spec)` from app.py.
     * Empty/blank string returns null (meaning every day matches).
     * Invalid token returns emptySet() (meaning no day matches).
     */
    fun parseWeekdays(spec: String?): Set<Int>? {
        val s = (spec ?: "").trim()
        if (s.isEmpty()) return null
        val out = linkedSetOf<Int>()
        for (raw in s.split(',')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val n = part.toIntOrNull() ?: return emptySet()
            if (n in 0..6) {
                out.add(n)
            }
        }
        return out
    }

    /** Convenience helper accepting a DomainEvent. */
    fun parseWeekdays(event: DomainEvent): Set<Int>? = parseWeekdays(event.weekdays)

    /**
     * Exact port of `normalize_weekdays(raw)` from app.py.
     * Accepts null, empty string, comma-separated string, or Collection of Int/String.
     * Returns Pair(errorMessageOrNull, normalizedString).
     */
    fun normalizeWeekdays(raw: Any?): Pair<String?, String> {
        if (raw == null || raw == "") return null to ""
        val items: List<Any?> = when (raw) {
            is Collection<*> -> raw.toList()
            is Array<*> -> raw.toList()
            is String -> raw.split(',').filter { it.trim().isNotEmpty() }
            else -> return "星期选择无效" to ""
        }
        if (items.isEmpty()) return "请至少选择一天" to ""
        val out = sortedSetOf<Int>()
        for (item in items) {
            if (item is Boolean || item == null) return "星期选择无效" to ""
            val n = when (item) {
                is Int -> item
                is Long -> item.toInt()
                is Double -> {
                    if (item % 1.0 != 0.0) return "星期选择无效" to ""
                    item.toInt()
                }
                is Float -> {
                    if (item % 1.0f != 0.0f) return "星期选择无效" to ""
                    item.toInt()
                }
                is Number -> item.toInt()
                is String -> item.trim().toIntOrNull() ?: return "星期选择无效" to ""
                else -> return "星期选择无效" to ""
            }
            if (n !in 0..6) return "星期选择无效" to ""
            out.add(n)
        }
        if (out.isEmpty()) return "请至少选择一天" to ""
        if (out.size == 7) return null to ""
        return null to out.joinToString(",")
    }

    /** Matches Python app.py `format_weekdays_cn(spec)`. */
    fun formatWeekdaysCn(spec: String?): String {
        val days = parseWeekdays(spec)
        if (days == null || days.size == 7) return "每天"
        if (days == WORKDAYS) return "工作日"
        if (days == WEEKEND) return "周末"
        return "每周" + days.sorted().joinToString("、") { WEEKDAY_SHORT_NAMES[it] }
    }
}

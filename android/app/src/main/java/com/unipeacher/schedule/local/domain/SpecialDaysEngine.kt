package com.unipeacher.schedule.local.domain

/**
 * Faithful pure-Kotlin port of `_ref_backend/special_days.py`.
 *
 * Includes embedded lunarInfo table (1900-2100 from solarlunar 3.1.0),
 * Hong Kong Observatory Qingming / Dongzhi tables (1900-2100),
 * Chinese numerals, milestones, solar/lunar festivals, calendar nodes,
 * next occurrence, and upcoming reminders.
 */
object SpecialDaysEngine {

    val DAY_MILESTONES: List<Int> = buildList {
        for (i in 0 until 10) add((i + 1) * 100)
        add(520)
        add(1314)
        for (i in 0 until 9) add((i + 2) * 1000)
    }

    data class SolarFestival(val month: Int, val day: Int, val label: String)
    data class LunarFestival(val lunarMonth: Int, val lunarDay: Int, val label: String)
    private data class CalendarFestival(val month: Int, val day: Int, val label: String, val romantic: Boolean)

    val SOLAR_FESTIVALS: List<SolarFestival> = listOf(
        SolarFestival(2, 14, "情人节"),
        SolarFestival(5, 20, "520")
    )

    val LUNAR_FESTIVALS: List<LunarFestival> = listOf(
        LunarFestival(1, 15, "元宵节"),
        LunarFestival(7, 7, "七夕")
    )

    private const val CN_DIGITS = "零一二三四五六七八九"

    private const val LUNAR_BASE_YEAR = 1900
    private val LUNAR_BASE_DAY = SimpleDate(1900, 1, 31)

    // Exact solarlunar 3.1.0 lunarInfo table covering lunar years 1900..2100 (201 entries)
    private val LUNAR_INFO = intArrayOf(
        19416, 19168, 42352, 21717, 53856, 55632, 91476, 22176, 39632, 21970,
        19168, 42422, 42192, 53840, 119381, 46400, 54944, 44450, 38320, 84343,
        18800, 42160, 46261, 27216, 27968, 109396, 11104, 38256, 21234, 18800,
        25958, 54432, 59984, 28309, 23248, 11104, 100067, 37600, 116951, 51536,
        54432, 120998, 46416, 22176, 107956, 9680, 37584, 53938, 43344, 46423,
        27808, 46416, 86869, 19872, 42416, 83315, 21168, 43432, 59728, 27296,
        44710, 43856, 19296, 43748, 42352, 21088, 62051, 55632, 23383, 22176,
        38608, 19925, 19152, 42192, 54484, 53840, 54616, 46400, 46752, 103846,
        38320, 18864, 43380, 42160, 45690, 27216, 27968, 44870, 43872, 38256,
        19189, 18800, 25776, 29859, 59984, 27480, 23232, 43872, 38613, 37600,
        51552, 55636, 54432, 55888, 30034, 22176, 43959, 9680, 37584, 51893,
        43344, 46240, 47780, 44368, 21977, 19360, 42416, 86390, 21168, 43312,
        31060, 27296, 44368, 23378, 19296, 42726, 42208, 53856, 60005, 54576,
        23200, 30371, 38608, 19195, 19152, 42192, 118966, 53840, 54560, 56645,
        46496, 22224, 21938, 18864, 42359, 42160, 43600, 111189, 27936, 44448,
        84835, 37744, 18936, 18800, 25776, 92326, 59984, 27424, 108228, 43744,
        37600, 53987, 51552, 54615, 54432, 55888, 23893, 22176, 42704, 21972,
        21200, 43448, 43344, 46240, 46758, 44368, 21920, 43940, 42416, 21168,
        45683, 26928, 29495, 27296, 44368, 84821, 19296, 42352, 21732, 53600,
        59752, 54560, 55968, 92838, 22224, 19168, 43476, 42192, 53584, 62034,
        54560
    )

    private val CALENDAR_MILESTONES = intArrayOf(99, 100, 520, 999, 1000, 1314)

    private val CALENDAR_SOLAR = listOf(
        CalendarFestival(1, 1, "元旦", false),
        CalendarFestival(2, 14, "情人节", true),
        CalendarFestival(3, 14, "白色情人节", true),
        CalendarFestival(5, 1, "劳动节", false),
        CalendarFestival(5, 20, "520", true),
        CalendarFestival(10, 1, "国庆节", false),
        CalendarFestival(12, 25, "圣诞节", true),
        CalendarFestival(12, 31, "跨年夜", false)
    )

    private val CALENDAR_LUNAR = listOf(
        CalendarFestival(1, 1, "春节", false),
        CalendarFestival(1, 15, "元宵节", false),
        CalendarFestival(5, 5, "端午节", false),
        CalendarFestival(7, 7, "七夕", true),
        CalendarFestival(8, 15, "中秋节", false)
    )

    // Solar terms from HKO / DATA.GOV.HK (1900..2100)
    private const val QINGMING_DAYS =
        "5" +
            "56655665566555655565556555655565556555655565555555555555555555555555555555545554555455545554555455545554555445544554455445544554455445544554445444544454445444544454445444544444444444444444444444444445"

    private const val DONGZHI_DAYS =
        "2" +
            "23322332233223322232223222322232223222322232223222322222222222222222222222222222222222212221222122212221222122212221222112211221122112211221122112211221122111211121112111211121112111211121111111111112"

    private val CALENDAR_PRIORITY = mapOf(
        "anniversary" to 0,
        "birthday" to 1,
        "countdown" to 1,
        "milestone" to 2,
        "romantic" to 3,
        "festival" to 4
    )

    data class NextOccurrence(
        val date: SimpleDate,
        val daysLeft: Int,
        val turns: Int?,
        val isToday: Boolean
    )

    /** 1-99 Chinese numerals; standalone 2 -> 「两」. */
    fun cnNum(n: Int): String {
        if (n == 2) return "两"
        if (n in 0..9) return CN_DIGITS[n].toString()
        if (n < 10 || n > 99) return n.toString()
        val tens = n / 10
        val ones = n % 10
        val head = if (tens == 1) "十" else CN_DIGITS[tens].toString() + "十"
        return head + if (ones != 0) CN_DIGITS[ones].toString() else ""
    }

    private fun info(lunarYear: Int): Int = LUNAR_INFO[lunarYear - LUNAR_BASE_YEAR]

    private fun leapMonth(lunarYear: Int): Int = info(lunarYear) and 0xF

    private fun lunarMonthDays(lunarYear: Int, lunarMonth: Int): Int {
        val v = info(lunarYear)
        return if (lunarMonth == 0) {
            if ((v and 0x10000) != 0) 30 else 29
        } else {
            if (((v shr (16 - lunarMonth)) and 0x1) != 0) 30 else 29
        }
    }

    private fun lunarYearDays(lunarYear: Int): Int {
        val v = info(lunarYear)
        var total = 348
        for (m in 1..12) {
            total += (v shr (16 - m)) and 0x1
        }
        if ((v and 0xF) != 0) {
            total += if ((v and 0x10000) != 0) 30 else 29
        }
        return total
    }

    fun lunarNewYear(lunarYear: Int): SimpleDate? {
        if (lunarYear < LUNAR_BASE_YEAR || lunarYear > LUNAR_BASE_YEAR + LUNAR_INFO.size - 1) {
            return null
        }
        var days = 0
        for (y in LUNAR_BASE_YEAR until lunarYear) {
            days += lunarYearDays(y)
        }
        return LUNAR_BASE_DAY.addDays(days)
    }

    fun lunarToSolar(
        lunarYear: Int,
        lunarMonth: Int,
        lunarDay: Int,
        isLeapMonth: Boolean = false
    ): SimpleDate? {
        if (lunarYear < LUNAR_BASE_YEAR || lunarYear > LUNAR_BASE_YEAR + LUNAR_INFO.size - 1) {
            return null
        }
        if (lunarMonth !in 1..12 || lunarDay !in 1..30) return null
        val leap = leapMonth(lunarYear)
        var offset = 0
        var found = false
        for (m in 1..12) {
            if (m == lunarMonth && !isLeapMonth) {
                found = true
                break
            }
            offset += lunarMonthDays(lunarYear, m)
            if (m == lunarMonth && isLeapMonth) {
                found = true
                break
            }
            if (leap == m) {
                offset += lunarMonthDays(lunarYear, 0)
            }
        }
        if (!found) return null
        if (isLeapMonth && leap != lunarMonth) return null
        val monthDays = lunarMonthDays(lunarYear, if (isLeapMonth) 0 else lunarMonth)
        if (lunarDay > monthDays) return null
        val ny = lunarNewYear(lunarYear) ?: return null
        return ny.addDays(offset + lunarDay - 1)
    }

    private fun festivalDatesInYear(year: Int): List<Triple<SimpleDate, String, String>> {
        val out = mutableListOf<Triple<SimpleDate, String, String>>()
        for (f in SOLAR_FESTIVALS) {
            out.add(Triple(SimpleDate(year, f.month, f.day), f.label, "festival"))
        }
        val ny = lunarNewYear(year)
        if (ny != null) {
            for (f in LUNAR_FESTIVALS) {
                val d = lunarToSolar(year, f.lunarMonth, f.lunarDay)
                if (d != null) {
                    out.add(Triple(d, f.label, "festival"))
                }
            }
            out.add(Triple(ny.addDays(-1), "除夕", "festival"))
        }
        return out
    }

    /** Exact port of `special_days_in_year(year, start_date)`. */
    fun specialDaysInYear(year: Int, startDate: String?): List<Map<String, Any>> {
        val start = SimpleDate.parseLenient(startDate) ?: return emptyList()
        val out = mutableListOf<Map<String, Any>>()
        for (n in DAY_MILESTONES) {
            val d = start.addDays(n - 1)
            if (d.year != year) continue
            val label = if (n == 1314) "1314 天 · 一生一世" else "$n 天纪念日"
            out.add(mapOf("date" to d.iso, "label" to label, "kind" to "milestone"))
        }
        val years = year - start.year
        if (years >= 1) {
            val d = SimpleDate.clamp(year, start.month, start.day)
            out.add(mapOf("date" to d.iso, "label" to "${cnNum(years)}周年", "kind" to "anniversary"))
        }
        for ((d, label, kind) in festivalDatesInYear(year)) {
            out.add(mapOf("date" to d.iso, "label" to label, "kind" to kind))
        }
        out.sortBy { it["date"] as String }
        return out
    }

    /**
     * Exact port of `calendar_nodes_in_month(ym, anniversaries)`.
     * Returns Map<YYYY-MM-DD, List<{label, kind, icon, detail}>>.
     */
    fun calendarNodesInMonth(
        ym: String,
        anniversaries: List<DomainAnniversary>
    ): Map<String, List<Map<String, Any>>> {
        val first = SimpleDate.parseLenient("$ym-01") ?: return emptyMap()
        val year = first.year
        val month = first.month
        val out = linkedMapOf<String, MutableList<Map<String, Any>>>()

        fun add(d: SimpleDate?, label: String, kind: String, icon: String, detail: String) {
            if (d != null && d.year == year && d.month == month) {
                out.getOrPut(d.iso) { mutableListOf() }.add(
                    mapOf(
                        "label" to label,
                        "kind" to kind,
                        "icon" to icon,
                        "detail" to detail
                    )
                )
            }
        }

        for (f in CALENDAR_SOLAR) {
            add(
                SimpleDate(year, f.month, f.day),
                f.label,
                if (f.romantic) "romantic" else "festival",
                if (f.romantic) "💕" else "✨",
                "每年 ${f.month} 月 ${f.day} 日"
            )
        }
        for (f in CALENDAR_LUNAR) {
            add(
                lunarToSolar(year, f.month, f.day),
                f.label,
                if (f.romantic) "romantic" else "festival",
                if (f.romantic) "💕" else "🏮",
                "农历 ${f.month} 月 ${f.day} 日"
            )
        }
        val ny = lunarNewYear(year)
        if (ny != null) {
            add(ny.addDays(-1), "除夕", "festival", "🏮", "农历一年的最后一天")
        }
        if (year in 1900..2100) {
            val i = year - 1900
            add(SimpleDate(year, 4, QINGMING_DAYS[i] - '0'), "清明", "festival", "🌿", "清明节气")
            add(SimpleDate(year, 12, 20 + (DONGZHI_DAYS[i] - '0')), "冬至", "festival", "❄️", "冬至节气")
        }

        val dated = anniversaries.map { it to SimpleDate.parseLenient(it.date) }
        val loves = dated
            .filter { (item, d) -> d != null && item.targetType == "love" }
            .sortedWith(compareBy({ it.second!! }, { it.first.id }))

        if (loves.isNotEmpty()) {
            val anchor = loves[0].second!!
            for (n in CALENDAR_MILESTONES) {
                val d = anchor.addDays(n - 1)
                val suffix = if (n == 1314) " · 一生一世" else ""
                add(d, "第${n}天", "milestone", "💗", "在一起的第 $n 天$suffix · 从 ${anchor.iso} 开始")
            }
        }

        for ((item, start) in dated) {
            if (start == null) continue
            val kind = item.targetType
            val title = item.title
            when (kind) {
                "love" -> {
                    val years = year - start.year
                    if (years > 0) {
                        add(
                            SimpleDate.clamp(year, start.month, start.day),
                            "${cnNum(years)}周年",
                            "anniversary",
                            "💖",
                            "$title · 在一起满 $years 年"
                        )
                    } else if (years == 0) {
                        add(
                            start,
                            title.ifEmpty { "在一起" },
                            "anniversary",
                            "💖",
                            "在一起的第 1 天"
                        )
                    }
                }
                "birthday" -> {
                    add(
                        SimpleDate.clamp(year, start.month, start.day),
                        title.ifEmpty { "生日" },
                        "birthday",
                        "🎂",
                        "每年的生日纪念"
                    )
                }
                else -> {
                    add(
                        start,
                        title.ifEmpty { "倒计时" },
                        "countdown",
                        "⏳",
                        "这一天的约定"
                    )
                }
            }
        }

        for (nodes in out.values) {
            nodes.sortBy { CALENDAR_PRIORITY[it["kind"] as String] ?: 99 }
        }
        return out
    }

    private fun yearsSpanned(base: SimpleDate, target: SimpleDate): Int {
        if (target < base) return 0
        var n = target.year - base.year
        if (target.month < base.month || (target.month == base.month && target.day < base.day)) {
            n -= 1
        }
        return n
    }

    /** Solar annual recurrence matching `next_occurrence(anchor, today, kind='solar')`. */
    fun nextOccurrenceSolar(anchor: String?, today: SimpleDate): NextOccurrence? {
        val a = SimpleDate.parseLenient(anchor) ?: return null
        for (year in intArrayOf(today.year, today.year + 1)) {
            val d = SimpleDate.clamp(year, a.month, a.day)
            if (d >= today) {
                return NextOccurrence(
                    date = d,
                    daysLeft = SimpleDate.daysBetween(today, d).toInt(),
                    turns = yearsSpanned(a, d),
                    isToday = d == today
                )
            }
        }
        return null
    }

    /** Lunar annual recurrence matching `next_occurrence((baseYear?, lmonth, lday), today, kind='lunar')`. */
    fun nextOccurrenceLunar(
        lunarMonth: Int,
        lunarDay: Int,
        today: SimpleDate,
        baseYear: Int? = null
    ): NextOccurrence? {
        if (lunarMonth !in 1..12 || lunarDay !in 1..30) return null
        for (year in (today.year - 1)..(today.year + 1)) {
            val d = lunarToSolar(year, lunarMonth, lunarDay) ?: continue
            if (d >= today) {
                val turns = if (baseYear != null) year - baseYear else null
                return NextOccurrence(
                    date = d,
                    daysLeft = SimpleDate.daysBetween(today, d).toInt(),
                    turns = turns,
                    isToday = d == today
                )
            }
        }
        return null
    }

    /**
     * Exact port of `upcoming(items, today, days=30)`.
     */
    fun upcoming(
        items: List<DomainAnniversary>,
        today: SimpleDate,
        days: Int = 30
    ): List<Map<String, Any?>> {
        val horizon = today.addDays(days)
        val out = mutableListOf<Map<String, Any?>>()

        for (it in items) {
            val title = it.title
            val ttype = it.targetType.ifEmpty { "love" }
            val aid = it.id
            when (ttype) {
                "countdown" -> {
                    val d = SimpleDate.parseLenient(it.date) ?: continue
                    if (d < today || d > horizon) continue
                    val left = SimpleDate.daysBetween(today, d).toInt()
                    val label = if (left == 0) "「$title」就是今天啦！" else "「$title」还有 $left 天"
                    out.add(
                        mapOf(
                            "id" to aid,
                            "title" to title,
                            "target_type" to ttype,
                            "date" to d.iso,
                            "days_left" to left,
                            "label" to label
                        )
                    )
                }
                "love" -> {
                    val s = SimpleDate.parseLenient(it.date) ?: continue
                    for (n in DAY_MILESTONES) {
                        val d = s.addDays(n - 1)
                        if (d < today || d > horizon) continue
                        val left = SimpleDate.daysBetween(today, d).toInt()
                        val what = if (n == 1314) "一生一世纪念日" else "在一起第 $n 天"
                        val label = if (left == 0) {
                            "今天是「$title」$what！"
                        } else {
                            "$left 天后$what（$title）"
                        }
                        out.add(
                            mapOf(
                                "id" to aid,
                                "title" to title,
                                "target_type" to ttype,
                                "date" to d.iso,
                                "days_left" to left,
                                "day_number" to n,
                                "label" to label
                            )
                        )
                    }
                }
                else -> {
                    // birthday: solar by default; repeat == "lunar" uses lunarMonth/lunarDay
                    val occ = if (it.repeat == "lunar") {
                        nextOccurrenceLunar(it.lunarMonth, it.lunarDay, today)
                    } else {
                        nextOccurrenceSolar(it.date, today)
                    }
                    if (occ == null || occ.date > horizon) continue
                    val turns = occ.turns
                    val hasBd = title.contains("生日")
                    val age = when {
                        turns != null && turns > 0 -> if (hasBd) "$turns 岁" else "$turns 岁生日"
                        hasBd -> ""
                        else -> "生日"
                    }
                    val quoted = "「$title」$age"
                    val label = if (occ.isToday) {
                        "今天是$quoted！🎉"
                    } else {
                        "${occ.daysLeft} 天后$quoted"
                    }
                    out.add(
                        mapOf(
                            "id" to aid,
                            "title" to title,
                            "target_type" to ttype,
                            "date" to occ.date.iso,
                            "days_left" to occ.daysLeft,
                            "turns" to turns,
                            "label" to label
                        )
                    )
                }
            }
        }
        out.sortWith(compareBy({ it["date"] as String }, { it["title"] as String }))
        return out
    }
}

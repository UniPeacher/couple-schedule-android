package com.unipeacher.schedule.local.domain

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Core domain models shared across schedule, month calendar, and summary engines.
 */
data class DomainEvent(
    val id: Long = 0L,
    val uid: String = "a",          // "a" | "b" | "both"
    val title: String = "",
    val location: String = "",
    val note: String = "",
    val repeat: String = "weekly",  // "weekly" | "once" | "daily" | "range"
    val weekday: Int? = null,       // 0 = Mon .. 6 = Sun
    val date: String = "",
    val endDate: String = "",
    val weekdays: String = "",      // comma-separated 0..6, "" = every day
    val tstart: String = "08:00",
    val tend: String = "09:00",
    val weekSpec: String = ""
)

data class DomainOverride(
    val id: Long = 0L,
    val eventId: Long = 0L,
    val origDate: String = "",
    val action: String = "edit",    // "edit" | "skip"
    val newDate: String? = null,
    val title: String? = null,
    val location: String? = null,
    val note: String? = null,
    val tstart: String? = null,
    val tend: String? = null,
    val created: String = ""
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "id" to id,
        "event_id" to eventId,
        "orig_date" to origDate,
        "action" to action,
        "new_date" to newDate,
        "title" to title,
        "location" to location,
        "note" to note,
        "tstart" to tstart,
        "tend" to tend,
        "created" to created
    )
}

data class DomainComment(
    val id: Long = 0L,
    val eventId: Long = 0L,
    val uid: String = "a",
    val text: String = "",
    val created: String = "",
    val date: String = "",
    val authorName: String? = null
)

data class DomainAnniversary(
    val id: Long = 0L,
    val title: String = "",
    val date: String = "",
    val targetType: String = "love", // "love" | "birthday" | "countdown"
    val repeat: String = "solar",    // "solar" | "lunar" (for upcoming reminders)
    val lunarMonth: Int = 0,
    val lunarDay: Int = 0
) {
    fun toMap(): Map<String, Any> = linkedMapOf(
        "id" to id,
        "title" to title,
        "date" to date,
        "target_type" to targetType
    )
}

data class UserProfile(
    val uid: String,
    val name: String,
    val week1: String = "",
    val wxUid: String = ""
)

data class DomainDiary(
    val id: Long = 0L,
    val date: String = "",
    val title: String = "",
    val location: String = "",
    val mood: String = "",
    val weather: String = "",
    val content: String = "",
    val category: String = "",
    val extraCategories: String = "[]",
    val authorUid: String = "a",
    val createdAt: String = "",
    val coverPhoto: String? = null,
    val photoCount: Int = 0
)

data class DomainWish(
    val id: Long = 0L,
    val title: String = "",
    val isDone: Int = 0,
    val doneAt: String = ""
)

data class ValidatedEventFields(
    val uid: String,
    val title: String,
    val location: String,
    val note: String,
    val repeat: String,
    val weekSpec: String,
    val tstart: String,
    val tend: String,
    val weekday: Int?,
    val date: String,
    val endDate: String,
    val weekdays: String
)

data class ValidatedOverrideFields(
    val action: String,
    val origDate: String,
    val newDate: String,
    val title: String,
    val location: String,
    val note: String,
    val tstart: String,
    val tend: String
)

data class DayExpansion(
    val occurrences: MutableList<MutableMap<String, Any?>>,
    val ghosts: MutableList<MutableMap<String, Any?>>
)

/**
 * Pure Kotlin port of schedule expansion, overrides, common free intervals (「俩汪贴贴」),
 * conflict detection, validation, and `/api/week`, `/api/month`, `/api/event/<id>` builders
 * from `_ref_backend/app.py`.
 */
object EventEngine {

    val OVERRIDE_ACTIONS = setOf("edit", "skip")
    val DIARY_CATEGORIES = listOf("daily", "travel", "food", "date", "memory", "other")
    const val DIARY_CATEGORY_LIMIT = 3

    private val WEEKDAY_NAMES = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val GSON = Gson()
    private val STRING_LIST_TYPE = object : TypeToken<List<String>>() {}.type

    fun eventToMap(ev: DomainEvent): Map<String, Any?> = linkedMapOf(
        "id" to ev.id,
        "uid" to ev.uid,
        "title" to ev.title,
        "location" to ev.location,
        "note" to ev.note,
        "repeat" to ev.repeat,
        "weekday" to ev.weekday,
        "date" to ev.date,
        "end_date" to ev.endDate,
        "weekdays" to ev.weekdays,
        "tstart" to ev.tstart,
        "tend" to ev.tend,
        "week_spec" to ev.weekSpec
    )

    /** Matches Python app.py `diary_categories(category, extras)`. */
    fun parseDiaryCategories(category: String, extraCategoriesJson: String?): List<String> {
        val extras: List<String> = try {
            if (extraCategoriesJson.isNullOrBlank()) emptyList()
            else GSON.fromJson<List<String>>(extraCategoriesJson, STRING_LIST_TYPE) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        val out = linkedSetOf<String>()
        if (category.isNotEmpty()) out.add(category)
        out.addAll(extras)
        return out.toList()
    }

    /** Matches Python app.py `diary_payload(row)` (including month cover_photo/photo_count fields). */
    fun diaryToMonthMap(d: DomainDiary): Map<String, Any?> = linkedMapOf(
        "id" to d.id,
        "date" to d.date,
        "title" to d.title,
        "location" to d.location,
        "mood" to d.mood,
        "weather" to d.weather,
        "content" to d.content,
        "category" to d.category,
        "categories" to parseDiaryCategories(d.category, d.extraCategories),
        "author_uid" to d.authorUid,
        "created_at" to d.createdAt,
        "cover_photo" to d.coverPhoto,
        "photo_count" to d.photoCount
    )

    /** Matches Python app.py `_format_event_when`. */
    fun formatEventWhen(
        repeat: String,
        weekday: Int?,
        evDate: String,
        endDate: String,
        weekdays: String,
        tstart: String,
        tend: String,
        weekSpec: String = ""
    ): String = when (repeat) {
        "weekly" -> {
            val suffix = if (weekSpec.isNotEmpty()) "（${weekSpec}周）" else ""
            val wd = if (weekday != null && weekday in 0..6) WEEKDAY_NAMES[weekday] else ""
            "每周$wd$suffix $tstart~$tend"
        }
        "daily" -> when {
            evDate.isNotEmpty() && endDate.isNotEmpty() -> "$evDate 至 $endDate 每天 $tstart~$tend"
            evDate.isNotEmpty() -> "$evDate 起每天 $tstart~$tend"
            endDate.isNotEmpty() -> "截至 $endDate 每天 $tstart~$tend"
            else -> "每天 $tstart~$tend"
        }
        "range" -> "$evDate 至 $endDate ${WeekSpecParser.formatWeekdaysCn(weekdays)} $tstart~$tend"
        else -> "$evDate $tstart~$tend"
    }

    /** Matches Python app.py `_range_has_match`. */
    fun rangeHasMatch(startIso: String, endIso: String, weekdays: String): Boolean {
        val allowed = WeekSpecParser.parseWeekdays(weekdays) ?: return true
        val start = SimpleDate.parse(startIso) ?: return false
        val stop = SimpleDate.parse(endIso) ?: return false
        if (SimpleDate.daysBetween(start, stop) >= 6L) return true
        var cur = start
        while (cur <= stop) {
            if (cur.weekday in allowed) return true
            cur = cur.addDays(1)
        }
        return false
    }

    /**
     * Exact port of `occurs_on(ev, d, week1)` from `_ref_backend/app.py`.
     * Supported repeat modes: `once`, `daily`, `range`, `weekly`.
     */
    fun occursOn(ev: DomainEvent, date: SimpleDate, week1: String?): Boolean {
        val dIso = date.iso
        return when (ev.repeat) {
            "once" -> ev.date == dIso
            "daily" -> {
                val start = ev.date.trim()
                val end = ev.endDate.trim()
                if (start.isNotEmpty() && dIso < start) return false
                if (end.isNotEmpty() && dIso > end) return false
                true
            }
            "range" -> {
                val start = ev.date.trim()
                val end = ev.endDate.trim()
                if (start.isEmpty() || end.isEmpty() || dIso < start || dIso > end) return false
                val allowed = WeekSpecParser.parseWeekdays(ev.weekdays)
                if (allowed != null && date.weekday !in allowed) return false
                true
            }
            else -> {
                // "weekly"
                if (ev.weekday == null || ev.weekday != date.weekday) return false
                val spec = ev.weekSpec.trim()
                if (spec.isEmpty()) return true
                val n = SimpleDate.weekNumberFor(date, week1) ?: return false
                val parts = WeekSpecParser.parseWeekSpec(spec) ?: return false
                WeekSpecParser.specMatches(parts, n)
            }
        }
    }

    /** Builds `{(event_id, orig_date) -> DomainOverride}` lookup map. */
    fun buildOverrideMap(overrides: List<DomainOverride>): Map<Pair<Long, String>, DomainOverride> {
        val map = HashMap<Pair<Long, String>, DomainOverride>(overrides.size * 2)
        for (ov in overrides) {
            map[ov.eventId to ov.origDate] = ov
        }
        return map
    }

    /** Exact port of `apply_override(ev, ov)` from `_ref_backend/app.py`. */
    fun applyOverride(ev: DomainEvent, ov: DomainOverride?): MutableMap<String, Any?> {
        val item = linkedMapOf<String, Any?>(
            "id" to ev.id,
            "uid" to ev.uid,
            "title" to ev.title,
            "location" to ev.location,
            "note" to ev.note,
            "tstart" to ev.tstart,
            "tend" to ev.tend,
            "week_spec" to ev.weekSpec,
            "repeat" to ev.repeat,
            "date" to ev.date,
            "end_date" to ev.endDate,
            "weekdays" to ev.weekdays
        )
        if (ov != null) {
            if (!ov.title.isNullOrEmpty()) item["title"] = ov.title
            if (!ov.location.isNullOrEmpty()) item["location"] = ov.location
            if (!ov.note.isNullOrEmpty()) item["note"] = ov.note
            if (!ov.tstart.isNullOrEmpty()) item["tstart"] = ov.tstart
            if (!ov.tend.isNullOrEmpty()) item["tend"] = ov.tend
            item["adjusted"] = true
            item["adjusted_orig_date"] = ov.origDate
            item["adjusted_moved"] = !ov.newDate.isNullOrEmpty()
        }
        return item
    }

    /**
     * Exact port of `day_occurrences(events, overrides, by_id, d, week1, uid_filter)`.
     * Returns real occurrences and cancelled/moved ghosts for a single day and user perspective.
     */
    fun expandEventsForDate(
        date: SimpleDate,
        events: List<DomainEvent>,
        overrides: List<DomainOverride>,
        week1: String?,
        uidFilter: Set<String> = setOf("a", "b", "both")
    ): DayExpansion = expandEventsForDate(
        date = date,
        events = events,
        overrideMap = buildOverrideMap(overrides),
        byId = events.associateBy { it.id },
        week1 = week1,
        uidFilter = uidFilter
    )

    fun expandEventsForDate(
        date: SimpleDate,
        events: List<DomainEvent>,
        overrideMap: Map<Pair<Long, String>, DomainOverride>,
        byId: Map<Long, DomainEvent>,
        week1: String?,
        uidFilter: Set<String>
    ): DayExpansion {
        val dIso = date.iso
        val out = mutableListOf<MutableMap<String, Any?>>()
        val ghosts = mutableListOf<MutableMap<String, Any?>>()

        for (ev in events) {
            if (ev.uid !in uidFilter) continue
            val ov = overrideMap[ev.id to dIso]
            if (ov != null && ov.action == "skip") {
                val ghost = applyOverride(ev, null)
                ghost["occ_status"] = "cancelled"
                ghost["occ_date"] = dIso
                ghosts.add(ghost)
                continue
            }
            if (!occursOn(ev, date, week1)) continue
            if (ov != null && !ov.newDate.isNullOrEmpty()) {
                val ghost = applyOverride(ev, null)
                ghost["occ_status"] = "moved"
                ghost["occ_date"] = dIso
                ghost["moved_to"] = ov.newDate
                ghosts.add(ghost)
                continue
            }
            val item = applyOverride(ev, ov)
            item["occ_status"] = if (ov != null) "adjusted" else "normal"
            item["occ_date"] = dIso
            out.add(item)
        }

        for ((key, ov) in overrideMap) {
            val (eid, origIso) = key
            if (ov.action != "edit" || ov.newDate != dIso) continue
            val ev = byId[eid] ?: continue
            if (ev.uid !in uidFilter) continue
            val orig = SimpleDate.parse(origIso) ?: continue
            if (!occursOn(ev, orig, week1)) continue
            val moved = applyOverride(ev, ov)
            moved["occ_status"] = "moved_in"
            moved["occ_date"] = dIso
            moved["moved_from"] = origIso
            out.add(moved)
        }
        return DayExpansion(out, ghosts)
    }

    /** Exact port of `find_override_for_date(event_id, shown_date, orig_date)`. */
    fun findOverrideForDate(
        eventOverrides: List<DomainOverride>,
        shownDate: String,
        origDate: String = ""
    ): DomainOverride? {
        if (shownDate.isEmpty() && origDate.isEmpty()) return null
        if (origDate.isNotEmpty()) {
            return eventOverrides.firstOrNull { it.origDate == origDate }
        }
        var fallback: DomainOverride? = null
        for (ov in eventOverrides) {
            if (ov.origDate == shownDate) return ov
            if (fallback == null && ov.newDate == shownDate) fallback = ov
        }
        return fallback
    }

    /** Exact port of `merge_ivs(ivs)` from `_ref_backend/app.py`. */
    fun mergeIntervals(intervals: List<List<Int>>): List<List<Int>> {
        if (intervals.isEmpty()) return emptyList()
        val sorted = intervals.sortedWith(compareBy({ it[0] }, { it[1] }))
        val out = mutableListOf<MutableList<Int>>()
        for (iv in sorted) {
            val s = iv[0]
            val e = iv[1]
            if (out.isNotEmpty() && s <= out.last()[1]) {
                out.last()[1] = maxOf(out.last()[1], e)
            } else {
                out.add(mutableListOf(s, e))
            }
        }
        return out
    }

    /**
     * Exact port of 「俩汪贴贴」 common free interval computation in `week_payload`.
     * Given merged or unmerged busy intervals (minutes from midnight), returns all gaps
     * within `[windowStartMin, windowEndMin)` whose duration is `>= minGapMin`.
     */
    fun computeFreeIntervals(
        busyIntervals: List<List<Int>>,
        windowStartMin: Int = 480,
        windowEndMin: Int = 1320,
        minGapMin: Int = 20
    ): List<List<Int>> {
        val merged = mergeIntervals(busyIntervals)
        val free = mutableListOf<List<Int>>()
        var cur = windowStartMin
        for (iv in merged) {
            val s = iv[0]
            val e = iv[1]
            if (s > cur) {
                val gapEnd = minOf(s, windowEndMin)
                if (gapEnd - cur >= minGapMin) {
                    free.add(listOf(cur, gapEnd))
                }
            }
            cur = maxOf(cur, e)
        }
        if (cur < windowEndMin && windowEndMin - cur >= minGapMin) {
            free.add(listOf(cur, windowEndMin))
        }
        return free
    }

    /** Exact port of `_validate_event_payload(d)` from `_ref_backend/app.py`. */
    fun validateEventPayload(body: Map<String, Any?>): Pair<String?, ValidatedEventFields?> {
        val uid = body["uid"] as? String ?: ""
        val title = (body["title"]?.toString() ?: "").trim()
        val location = (body["location"]?.toString() ?: "").trim().take(200)
        val note = (body["note"]?.toString() ?: "").trim().take(200)
        val repeat = body["repeat"] as? String ?: ""
        var weekSpec = (body["week_spec"]?.toString() ?: "").trim().take(60)
        val tstart = body["tstart"]?.toString() ?: ""
        val tend = body["tend"]?.toString() ?: ""
        var weekday: Int? = null
        var evDate = ""
        var endDate = ""
        var weekdays = ""

        if (uid !in setOf("a", "b", "both")) return "归属用户无效" to null
        if (title.isEmpty()) return "标题不能为空" to null
        if (!SimpleDate.matchesTimePattern(tstart) || !SimpleDate.matchesTimePattern(tend) ||
            SimpleDate.parseHHMM(tstart) >= SimpleDate.parseHHMM(tend)
        ) {
            return "时间无效（需 开始 < 结束）" to null
        }

        when (repeat) {
            "weekly" -> {
                val wdRaw = body["weekday"]
                weekday = when (wdRaw) {
                    is Int -> wdRaw
                    is Long -> wdRaw.toInt()
                    is Double -> if (wdRaw % 1.0 == 0.0) wdRaw.toInt() else return "缺少星期" to null
                    is String -> wdRaw.trim().toIntOrNull() ?: return "缺少星期" to null
                    else -> return "缺少星期" to null
                }
                if (weekday !in 0..6) return "星期无效" to null
                if (weekSpec.isNotEmpty() && WeekSpecParser.parseWeekSpec(weekSpec) == null) {
                    return "周次格式无法识别（示例：2-17、2-16双、1-4,9-12）" to null
                }
            }
            "once" -> {
                val parsed = SimpleDate.parse(body["date"]?.toString()) ?: return "日期无效" to null
                evDate = parsed.iso
                weekSpec = ""
            }
            "daily" -> {
                val rawStart = (body["date"]?.toString() ?: "").trim()
                val rawEnd = (body["end_date"]?.toString() ?: "").trim()
                if (rawStart.isNotEmpty()) {
                    evDate = SimpleDate.parse(rawStart)?.iso ?: return "开始日期无效" to null
                }
                if (rawEnd.isNotEmpty()) {
                    endDate = SimpleDate.parse(rawEnd)?.iso ?: return "结束日期无效" to null
                }
                if (evDate.isNotEmpty() && endDate.isNotEmpty() && evDate > endDate) {
                    return "结束日期不能早于开始日期" to null
                }
                weekSpec = ""
            }
            "range" -> {
                evDate = SimpleDate.parse(body["date"]?.toString())?.iso ?: return "开始日期无效" to null
                endDate = SimpleDate.parse(body["end_date"]?.toString())?.iso ?: return "结束日期无效" to null
                if (evDate > endDate) return "结束日期不能早于开始日期" to null
                val (wdErr, wdNorm) = WeekSpecParser.normalizeWeekdays(body["weekdays"])
                if (wdErr != null) return wdErr to null
                if (!rangeHasMatch(evDate, endDate, wdNorm)) {
                    return "所选日期范围内没有符合条件的日子" to null
                }
                weekdays = wdNorm
                weekSpec = ""
            }
            else -> return "类型无效" to null
        }

        return null to ValidatedEventFields(
            uid = uid,
            title = title,
            location = location,
            note = note,
            repeat = repeat,
            weekSpec = weekSpec,
            tstart = tstart,
            tend = tend,
            weekday = weekday,
            date = evDate,
            endDate = endDate,
            weekdays = weekdays
        )
    }

    /** Exact port of `validate_override_payload(ev, d)` from `_ref_backend/app.py`. */
    fun validateOverridePayload(
        ev: DomainEvent,
        body: Map<String, Any?>
    ): Pair<String?, ValidatedOverrideFields?> {
        val action = (body["action"]?.toString() ?: "edit").trim().ifEmpty { "edit" }
        if (action !in OVERRIDE_ACTIONS) return "调整类型无效" to null
        val origDate = (body["date"]?.toString() ?: "").trim()
        val orig = SimpleDate.parse(origDate) ?: return "日期无效" to null
        if (ev.repeat !in setOf("weekly", "daily", "range")) {
            return "单次日程直接编辑即可，不需要单独调整" to null
        }
        if (ev.repeat == "weekly") {
            if (ev.weekday == null || orig.weekday != ev.weekday) {
                return "这一天不是这节日程的日子" to null
            }
        } else if (!occursOn(ev, orig, "")) {
            return "这一天不在这条日程的重复范围内" to null
        }

        if (action == "skip") {
            return null to ValidatedOverrideFields(
                action = "skip",
                origDate = origDate,
                newDate = "",
                title = "",
                location = "",
                note = "",
                tstart = "",
                tend = ""
            )
        }

        val newDateRaw = (body["new_date"]?.toString() ?: "").trim().ifEmpty { origDate }
        if (SimpleDate.parse(newDateRaw) == null) return "新日期无效" to null
        val newDate = if (newDateRaw == origDate) "" else newDateRaw
        val title = (body["title"]?.toString() ?: "").trim().take(120).ifEmpty { ev.title }
        val location = (body["location"]?.toString() ?: "").trim().take(200)
        val note = (body["note"]?.toString() ?: "").trim().take(200)
        val tstart = (body["tstart"]?.toString() ?: "").trim().ifEmpty { ev.tstart }
        val tend = (body["tend"]?.toString() ?: "").trim().ifEmpty { ev.tend }
        if (!SimpleDate.matchesTimePattern(tstart) || !SimpleDate.matchesTimePattern(tend) ||
            SimpleDate.parseHHMM(tstart) >= SimpleDate.parseHHMM(tend)
        ) {
            return "时间无效（需 开始 < 结束）" to null
        }

        return null to ValidatedOverrideFields(
            action = action,
            origDate = origDate,
            newDate = newDate,
            title = title,
            location = location,
            note = note,
            tstart = tstart,
            tend = tend
        )
    }

    /**
     * Exact port of `week_payload(anchor_iso, uid)` from `_ref_backend/app.py`.
     * Produces the JSON-serializable map matching `GET /api/week`.
     */
    fun buildWeekResponse(
        anchorIso: String,
        currentUid: String?,
        users: Map<String, UserProfile>,
        events: List<DomainEvent>,
        overrides: List<DomainOverride>,
        anniversaries: List<DomainAnniversary>,
        globalCommentCounts: Map<Long, Int> = emptyMap(),
        dayCommentCounts: Map<String, Map<Long, Int>> = emptyMap(),
        meta: Map<String, String> = emptyMap(),
        unreadCount: Int = 0
    ): Map<String, Any?> {
        val anchor = SimpleDate.parse(anchorIso)
            ?: throw IllegalArgumentException("Invalid anchor date: $anchorIso")
        val mon = anchor.isoWeekMonday()
        val days = (0..6).map { mon.addDays(it) }
        val dayIsos = days.map { it.iso }
        val ovMap = buildOverrideMap(overrides)
        val byId = events.associateBy { it.id }

        var ws = SimpleDate.parseHHMMOrNull(meta["window_start"] ?: "08:00") ?: 480
        var we = SimpleDate.parseHHMMOrNull(meta["window_end"] ?: "22:00") ?: 1320
        if (ws >= we) {
            ws = 480
            we = 1320
        }
        val minGap = meta["min_gap"]?.toIntOrNull() ?: 20

        val outDays = mutableListOf<Map<String, Any?>>()
        for (i in days.indices) {
            val d = days[i]
            val dStr = dayIsos[i]
            val dm = dayCommentCounts[dStr]
            val per = linkedMapOf<String, Map<String, Any?>>()

            val aEvs = mutableListOf<MutableMap<String, Any?>>()
            val bEvs = mutableListOf<MutableMap<String, Any?>>()
            val aBusy = mutableListOf<List<Int>>()
            val bBusy = mutableListOf<List<Int>>()

            for (uId in listOf("a", "b")) {
                val uWeek1 = users[uId]?.week1 ?: ""
                val expansion = expandEventsForDate(
                    date = d,
                    events = events,
                    overrideMap = ovMap,
                    byId = byId,
                    week1 = uWeek1,
                    uidFilter = setOf(uId, "both")
                )
                val evList = if (uId == "a") aEvs else bEvs
                val rawBusy = mutableListOf<List<Int>>()
                for (ev in expansion.occurrences) {
                    val eid = (ev["id"] as Number).toLong()
                    ev["n_comments"] = (globalCommentCounts[eid] ?: 0) + (dm?.get(eid) ?: 0)
                    evList.add(ev)
                    rawBusy.add(
                        listOf(
                            SimpleDate.parseHHMM(ev["tstart"] as String),
                            SimpleDate.parseHHMM(ev["tend"] as String)
                        )
                    )
                }
                for (ghost in expansion.ghosts) {
                    ghost["n_comments"] = 0
                }
                evList.sortWith(compareBy({ it["tstart"] as String }, { it["tend"] as String }))
                val mergedBusy = mergeIntervals(rawBusy)
                if (uId == "a") aBusy.addAll(mergedBusy) else bBusy.addAll(mergedBusy)
                per[uId] = linkedMapOf(
                    "events" to evList,
                    "busy" to mergedBusy,
                    "adjusted" to expansion.ghosts
                )
            }

            val free = computeFreeIntervals(aBusy + bBusy, ws, we, minGap)

            val conflicts = mutableListOf<Map<String, String>>()
            for (ea in aEvs) {
                val eaId = (ea["id"] as Number).toLong()
                val eaStart = SimpleDate.parseHHMM(ea["tstart"] as String)
                val eaEnd = SimpleDate.parseHHMM(ea["tend"] as String)
                for (eb in bEvs) {
                    val ebId = (eb["id"] as Number).toLong()
                    if (eaId == ebId) continue
                    val s = maxOf(eaStart, SimpleDate.parseHHMM(eb["tstart"] as String))
                    val e = minOf(eaEnd, SimpleDate.parseHHMM(eb["tend"] as String))
                    if (s < e) {
                        conflicts.add(
                            linkedMapOf(
                                "a" to (ea["title"] as String),
                                "b" to (eb["title"] as String),
                                "s" to SimpleDate.formatHHMM(s),
                                "e" to SimpleDate.formatHHMM(e)
                            )
                        )
                    }
                }
            }

            outDays.add(
                linkedMapOf(
                    "date" to dStr,
                    "weekday" to d.weekday,
                    "users" to per,
                    "free" to free,
                    "conflicts" to conflicts
                )
            )
        }

        val usersOut = linkedMapOf<String, Map<String, Any?>>()
        val weeknumsOut = linkedMapOf<String, Int?>()
        for ((uId, u) in users) {
            usersOut[uId] = linkedMapOf(
                "name" to u.name,
                "week1" to u.week1,
                "wx_configured" to u.wxUid.isNotEmpty()
            )
            weeknumsOut[uId] = SimpleDate.weekNumberFor(mon, u.week1)
        }

        return linkedMapOf(
            "week_start" to dayIsos.first(),
            "week_end" to dayIsos.last(),
            "users" to usersOut,
            "weeknums" to weeknumsOut,
            "settings" to linkedMapOf(
                "window_start" to SimpleDate.formatHHMM(ws),
                "window_end" to SimpleDate.formatHHMM(we),
                "min_gap" to minGap,
                "llm_api_base" to (meta["llm_api_base"] ?: ""),
                "llm_key_configured" to if (currentUid == "a") !(meta["llm_api_key"].isNullOrEmpty()) else false,
                "llm_model" to (meta["llm_model"] ?: "deepseek-chat")
            ),
            "days" to outDays,
            "anniversaries" to anniversaries.map { it.toMap() },
            "unread_count" to unreadCount
        )
    }

    /**
     * Exact port of `_build_month_payload(ym, uid)` from `_ref_backend/app.py`.
     * Produces the JSON-serializable map matching `GET /api/month`.
     */
    fun buildMonthResponse(
        ym: String,
        users: Map<String, UserProfile>,
        diaries: List<DomainDiary>,
        anniversaries: List<DomainAnniversary>,
        unreadCount: Int = 0
    ): Map<String, Any?> {
        val byDate = linkedMapOf<String, MutableList<Map<String, Any?>>>()
        val sortedDiaries = diaries.sortedWith(compareBy({ it.date }, { it.id }))
        for (d in sortedDiaries) {
            byDate.getOrPut(d.date) { mutableListOf() }.add(diaryToMonthMap(d))
        }
        val usersOut = linkedMapOf<String, Map<String, Any?>>()
        for (u in listOf("a", "b")) {
            val profile = users[u] ?: continue
            usersOut[u] = linkedMapOf(
                "name" to profile.name,
                "wx_configured" to profile.wxUid.isNotEmpty()
            )
        }
        return linkedMapOf(
            "month" to ym,
            "diaries_by_date" to byDate,
            "total_count" to sortedDiaries.size,
            "anniversaries" to anniversaries.map { it.toMap() },
            "nodes_by_date" to SpecialDaysEngine.calendarNodesInMonth(ym, anniversaries),
            "users" to usersOut,
            "unread_count" to unreadCount
        )
    }

    /**
     * Exact port of `_build_event_detail(eid, req_date, orig_date)` from `_ref_backend/app.py`.
     * Produces the JSON-serializable map matching `GET /api/event/<id>`.
     */
    fun buildEventDetailResponse(
        ev: DomainEvent,
        users: Map<String, UserProfile>,
        comments: List<DomainComment>,
        eventOverrides: List<DomainOverride>,
        reqDate: String,
        origDate: String = ""
    ): Map<String, Any?> {
        val ownerName = if (ev.uid == "both") {
            "${users["a"]?.name ?: "a"} & ${users["b"]?.name ?: "b"}"
        } else {
            users[ev.uid]?.name ?: ev.uid
        }
        val ov = if (reqDate.isNotEmpty() || origDate.isNotEmpty()) {
            findOverrideForDate(eventOverrides, reqDate, origDate)
        } else null
        val occurrence = if (ov != null) {
            val occ = applyOverride(ev, ov)
            occ["occ_date"] = reqDate
            when {
                ov.action == "skip" -> occ["occ_status"] = "cancelled"
                ov.newDate.isNullOrEmpty() -> occ["occ_status"] = "adjusted"
                ov.newDate == reqDate -> {
                    occ["occ_status"] = "moved_in"
                    occ["moved_from"] = ov.origDate
                }
                else -> {
                    occ["occ_status"] = "moved"
                    occ["moved_to"] = ov.newDate
                }
            }
            occ
        } else null

        val cmtMaps = comments.sortedBy { it.id }.map { c ->
            linkedMapOf<String, Any?>(
                "id" to c.id,
                "uid" to c.uid,
                "text" to c.text,
                "created" to c.created,
                "date" to c.date,
                "name" to (c.authorName ?: users[c.uid]?.name)
            )
        }
        return linkedMapOf(
            "event" to eventToMap(ev),
            "owner" to linkedMapOf("uid" to ev.uid, "name" to ownerName),
            "comments" to cmtMaps,
            "filter_date" to reqDate,
            "override" to ov?.toMap(),
            "occurrence" to occurrence
        )
    }
}

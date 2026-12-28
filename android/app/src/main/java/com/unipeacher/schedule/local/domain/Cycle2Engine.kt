package com.unipeacher.schedule.local.domain

import kotlin.math.abs
import java.lang.Math.rint
import kotlin.math.sqrt

/**
 * Cycle v2 models matching `_ref_backend/cycle2.py` & `cycle2_collaboration.py`.
 */
data class CyclePeriod(
    val id: Long = 0L,
    val uid: String = "a",
    val startDate: String,
    val endDate: String? = null,
    val updatedAt: String = ""
) {
    fun toMap(source: CycleRecordSource? = null): MutableMap<String, Any?> {
        val m = linkedMapOf<String, Any?>(
            "id" to id,
            "uid" to uid,
            "start_date" to startDate,
            "end_date" to endDate,
            "updated_at" to updatedAt
        )
        if (source != null) {
            m["source"] = source.toMap()
        }
        return m
    }
}

data class CycleBbt(
    val date: String,
    val tempC: Double
) {
    fun toMap(): Map<String, Any> = linkedMapOf("date" to date, "temp_c" to tempC)
}

data class CycleDayNote(
    val uid: String = "a",
    val date: String,
    val flow: String = "",
    val pain: String = "",
    val symptoms: List<String> = emptyList(),
    val mood: String = "",
    val note: String = "",
    val activity: String = "",
    val relief: String = "",
    val medication: String = "",
    val effectiveness: String = "",
    val sex: String = "",
    val noteShared: Int = 0,
    val updatedAt: String = ""
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "uid" to uid,
        "date" to date,
        "flow" to flow,
        "pain" to pain,
        "symptoms" to symptoms,
        "mood" to mood,
        "note" to note,
        "activity" to activity,
        "relief" to relief,
        "medication" to medication,
        "effectiveness" to effectiveness,
        "sex" to sex,
        "note_shared" to noteShared,
        "updated_at" to updatedAt
    )
}

data class CycleSettings(
    val uid: String = "a",
    val typicalCycle: Int? = null,
    val typicalDuration: Int? = null,
    val predictionEnabled: Int = 1,
    val remindersEnabled: Int = 0,
    val reminderDays: Int = 2,
    val shareActual: Int = 0,
    val sharePrediction: Int = 0,
    val shareSince: String = "",
    val shareWith: String = ""
) {
    fun toSnapshotMap(): Map<String, Any?> = linkedMapOf(
        "typical_cycle" to typicalCycle,
        "typical_duration" to typicalDuration,
        "prediction_enabled" to predictionEnabled,
        "share_actual" to shareActual,
        "share_prediction" to sharePrediction,
        "share_since" to shareSince
    )

    fun toOwnSettingsMap(): Map<String, Any?> = linkedMapOf(
        "share_actual" to shareActual,
        "share_prediction" to sharePrediction,
        "share_since" to shareSince,
        "share_with" to shareWith
    )
}

data class CycleCollabConfig(
    val uid: String = "a",
    val shareDetails: Int = 0,
    val allowProxy: Int = 0,
    val allowNotifications: Int = 0,
    val allowNoticeDetails: Int = 0
) {
    fun toMap(): Map<String, Any> = linkedMapOf(
        "uid" to uid,
        "share_details" to shareDetails,
        "allow_proxy" to allowProxy,
        "allow_notifications" to allowNotifications,
        "allow_notice_details" to allowNoticeDetails
    )
}

data class CyclePreferences(
    val uid: String = "a",
    val role: String = "recorder",
    val enabled: Int = 0,
    val upcoming: Int = 1,
    val started: Int = 1,
    val discomfort: Int = 1,
    val pending: Int = 1,
    val pms: Int = 1,
    val advanceDays: Int = 2,
    val noticeDetails: Int = 0
) {
    fun isKindEnabled(kind: String): Boolean = when (kind) {
        "upcoming" -> upcoming != 0
        "started" -> started != 0
        "discomfort" -> discomfort != 0
        "pending" -> pending != 0
        "pms" -> pms != 0
        else -> false
    }

    fun toMap(): Map<String, Any> = linkedMapOf(
        "uid" to uid,
        "role" to role,
        "enabled" to enabled,
        "upcoming" to upcoming,
        "started" to started,
        "discomfort" to discomfort,
        "pending" to pending,
        "advance_days" to advanceDays,
        "notice_details" to noticeDetails,
        "pms" to pms
    )
}

data class CycleProposal(
    val id: Long = 0L,
    val uid: String,
    val authorUid: String,
    val periodId: Long? = null,
    val baseVersion: String = "",
    val startDate: String,
    val endDate: String? = null,
    val status: String = "pending",
    val createdAt: String = ""
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "id" to id,
        "uid" to uid,
        "author_uid" to authorUid,
        "period_id" to periodId,
        "base_version" to baseVersion,
        "start_date" to startDate,
        "end_date" to endDate,
        "status" to status,
        "created_at" to createdAt
    )
}

data class CycleRecordSource(
    val periodId: Long = 0L,
    val uid: String = "",
    val authorUid: String,
    val confirmedBy: String,
    val proposalId: Long? = null
) {
    fun toMap(): Map<String, Any?> = linkedMapOf(
        "author_uid" to authorUid,
        "confirmed_by" to confirmedBy,
        "proposal_id" to proposalId
    )
}

data class CycleCare(
    val uid: String,
    val recipient: String,
    val message: String,
    val expiresOn: String,
    val acknowledged: Int = 0
) {
    fun toMap(): Map<String, Any> = linkedMapOf(
        "uid" to uid,
        "recipient" to recipient,
        "message" to message,
        "expires_on" to expiresOn,
        "acknowledged" to acknowledged
    )
}

data class ProposalDiff(
    val isCreate: Boolean,
    val periodId: Long?,
    val startChanged: Boolean,
    val endChanged: Boolean,
    val oldStart: String?,
    val newStart: String,
    val oldEnd: String?,
    val newEnd: String?,
    val versionConflict: Boolean
)

data class ReminderTrigger(
    val ownerUid: String,
    val recipientUid: String,
    val kind: String,     // "upcoming" | "pms" | "pending" | "private_upcoming"
    val eventKey: String, // e.g. "upcoming:2026-10-01"
    val title: String,
    val content: String
)

/**
 * Faithful pure-Kotlin port of `_ref_backend/cycle_engine.py`, `cycle2.py`, and `cycle2_collaboration.py`.
 */
object Cycle2Engine {

    const val LUTEAL_DEFAULT = 14
    const val LUTEAL_MIN = 10
    const val LUTEAL_MAX = 16
    const val FERTILE_LEAD = 5

    val PHASES = listOf("menstrual", "follicular", "ovulation", "luteal")
    val PHASE_LABELS = mapOf(
        "menstrual" to "行经期",
        "follicular" to "卵泡期",
        "ovulation" to "排卵期",
        "luteal" to "黄体期"
    )
    const val DISCLAIMER = "预估与分期仅供参考，不用于避孕或诊断；未记录不代表月经推迟。"

    val FLOW = setOf("", "极少", "少", "中", "多", "很多")
    val PAIN = setOf("", "无", "轻", "中", "重")
    val ACTIVITY = setOf("", "几乎无影响", "轻度影响", "明显影响", "严重影响")
    val EFFECTIVENESS = setOf("", "有效", "部分有效", "无效")
    val SEX = setOf("无", "保护性行为", "无保护性行为")

    fun otherUid(uid: String): String = if (uid == "a") "b" else "a"

    /** Matches Python statistics.median() (average of middle two for even count). */
    fun median(values: List<Double>): Double {
        require(values.isNotEmpty()) { "median requires at least one data point" }
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid]
        else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    fun medianInt(values: List<Int>): Double = median(values.map { it.toDouble() })

    /** Matches Python 3 round() (round-half-to-even / banker's rounding). */
    private fun pyRound(value: Double): Int = rint(value).toInt()

    /** Sort records newest-first matching `ORDER BY start_date DESC, id DESC`. */
    fun sortPeriodsDesc(records: List<CyclePeriod>): List<CyclePeriod> =
        records.sortedWith(compareByDescending<CyclePeriod> { it.startDate }.thenByDescending { it.id })

    data class WeightedStatsResult(val length: Double, val spread: Double, val weight: Double)

    /**
     * Exact port of `weighted_stats(gaps, decay=0.8, outlier_band=7, absurd=(15, 60))`.
     */
    fun weightedStats(
        gaps: List<Int>,
        decay: Double = 0.8,
        outlierBand: Int = 7,
        absurdMin: Int = 15,
        absurdMax: Int = 60
    ): WeightedStatsResult? {
        if (gaps.isEmpty()) return null
        val med = medianInt(gaps)
        val pairs = ArrayList<Pair<Int, Double>>(gaps.size)
        for (i in gaps.indices) {
            val g = gaps[i]
            var w = Math.pow(decay, (gaps.size - 1 - i).toDouble())
            if (g !in absurdMin..absurdMax) {
                w *= 0.1
            } else if (abs(g - med) > outlierBand) {
                w *= 0.3
            }
            pairs.add(g to w)
        }
        val total = pairs.sumOf { it.second }
        if (total < 0.5) return null
        val mean = pairs.sumOf { it.first * it.second } / total
        val variance = pairs.sumOf { it.second * (it.first - mean) * (it.first - mean) } / total
        return WeightedStatsResult(length = mean, spread = sqrt(variance), weight = total)
    }

    /** Exact port of `predict(records, prefs, today, luteal_length=None)`. */
    fun predict(
        records: List<CyclePeriod>,
        prefs: CycleSettings,
        today: SimpleDate,
        lutealLength: Int? = null
    ): Map<String, Any?> {
        if (prefs.predictionEnabled == 0) {
            return linkedMapOf("available" to false, "reason" to "已关闭预估")
        }
        val sortedDesc = sortPeriodsDesc(records)
        val starts = sortedDesc.mapNotNull { SimpleDate.parse(it.startDate) }.sorted().takeLast(12)
        if (starts.isEmpty()) {
            return linkedMapOf(
                "available" to false,
                "reason" to "还没有经期记录。记下这次经期开始的日期，之后每次记录都会让预估更准。"
            )
        }
        val gaps = mutableListOf<Int>()
        for (i in 0 until starts.size - 1) {
            gaps.add(SimpleDate.daysBetween(starts[i], starts[i + 1]).toInt())
        }

        val length: Int
        val margin: Int
        val basis: String
        val confidence: String
        when {
            gaps.isNotEmpty() -> {
                val stats = weightedStats(gaps)
                    ?: return linkedMapOf(
                        "available" to false,
                        "reason" to "近期记录间隔差异较大或含异常间隔，暂不预估；继续记录后可恢复"
                    )
                length = pyRound(stats.length)
                if (gaps.size == 1) {
                    margin = 4
                    basis = "最近一次周期间隔（样本尚少）"
                    confidence = "low"
                } else {
                    margin = maxOf(2, minOf(7, pyRound(stats.spread / 1.5) + 2))
                    basis = "近期记录加权平均（${gaps.size} 个周期间隔）"
                    confidence = if (stats.weight >= 3.0 && gaps.size >= 4) "high" else "medium"
                }
            }
            prefs.typicalCycle != null -> {
                length = prefs.typicalCycle
                margin = 3
                basis = "你填写的典型周期（历史记录不足）"
                confidence = "low"
            }
            else -> {
                return linkedMapOf(
                    "available" to false,
                    "reason" to "目前只有 1 次经期记录，还看不出周期长度。再记录一次经期开始（可以直接用「补录历史」填之前的日期），就能算出预估。"
                )
            }
        }

        val target = starts.last().addDays(length)
        if (target.addDays(margin) < today) {
            return linkedMapOf(
                "available" to false,
                "expired" to true,
                "estimated_start" to target.iso,
                "reason" to "上次预估区间已过，周期信息待确认；未记录不代表推迟"
            )
        }

        val durations = sortedDesc.take(8).mapNotNull { r ->
            val e = r.endDate?.let { SimpleDate.parse(it) } ?: return@mapNotNull null
            val s = SimpleDate.parse(r.startDate) ?: return@mapNotNull null
            SimpleDate.daysBetween(s, e).toInt() + 1
        }
        val duration = if (durations.isNotEmpty()) {
            pyRound(medianInt(durations))
        } else {
            prefs.typicalDuration ?: 5
        }
        val luteal = lutealLength ?: LUTEAL_DEFAULT
        val ovulation = target.addDays(-luteal)
        return linkedMapOf(
            "available" to true,
            "algorithm" to "weighted-v2",
            "basis" to basis,
            "confidence" to confidence,
            "cycle_length" to length,
            "window" to margin,
            "estimated_start" to target.iso,
            "window_start" to target.addDays(-margin).iso,
            "window_end" to target.addDays(margin).iso,
            "estimated_duration" to duration,
            "ovulation_date" to ovulation.iso,
            "fertile_start" to ovulation.addDays(-FERTILE_LEAD).iso,
            "fertile_end" to ovulation.addDays(1).iso,
            "luteal_length" to luteal,
            "luteal_calibrated" to (lutealLength != null),
            "generated_on" to today.iso,
            "disclaimer" to DISCLAIMER
        )
    }

    /** Exact port of `bbt_shift(bbt, start, nxt)`. */
    fun bbtShift(bbt: List<CycleBbt>, startIso: String, nextIso: String): Map<String, Any>? {
        val start = SimpleDate.parse(startIso) ?: return null
        val nxt = SimpleDate.parse(nextIso) ?: return null
        val inside = bbt.mapNotNull { entry ->
            val d = SimpleDate.parse(entry.date) ?: return@mapNotNull null
            if (d > start && d < nxt) d to entry.tempC else null
        }.sortedBy { it.first }
        if (inside.size < 7) return null
        val first5 = inside.take(5).map { it.second }
        if (first5.size < 3) return null
        val baseline = median(first5)

        for (i in inside.indices) {
            val (day, temp) = inside[i]
            if (SimpleDate.daysBetween(start, day) < 6L) continue
            if (temp >= baseline + 0.3 && inside.size - i >= 3 &&
                inside[i + 1].second >= baseline + 0.25 &&
                inside[i + 2].second >= baseline + 0.25
            ) {
                val prev = inside.subList(0, i).lastOrNull { it.second < baseline + 0.3 }?.first
                val ovu = prev ?: day.addDays(-1)
                return linkedMapOf(
                    "shift_day" to day.iso,
                    "ovulation" to ovu.iso,
                    "luteal" to SimpleDate.daysBetween(ovu, nxt).toInt()
                )
            }
        }
        return null
    }

    /** Exact port of `luteal_from_bbt(records, bbt)`. */
    fun lutealFromBbt(records: List<CyclePeriod>, bbt: List<CycleBbt>): Int? {
        if (bbt.isEmpty()) return null
        val starts = records.mapNotNull { SimpleDate.parse(it.startDate) }.sorted()
        val values = mutableListOf<Int>()
        for (i in 0 until starts.size - 1) {
            val found = bbtShift(bbt, starts[i].iso, starts[i + 1].iso)
            val luteal = found?.get("luteal") as? Int
            if (luteal != null && luteal in LUTEAL_MIN..LUTEAL_MAX) {
                values.add(luteal)
            }
        }
        if (values.size < 2) return null
        return pyRound(medianInt(values))
    }

    data class CycleBounds(val start: SimpleDate, val nextStart: SimpleDate, val nextIsReal: Boolean)

    /** Exact port of `cycle_for(today, records, prediction)`. */
    fun cycleFor(
        today: SimpleDate,
        records: List<CyclePeriod>,
        prediction: Map<String, Any?>
    ): CycleBounds? {
        val starts = records.mapNotNull { SimpleDate.parse(it.startDate) }.sorted()
        val past = starts.filter { it <= today }
        if (past.isEmpty()) return null
        val start = past.last()
        val after = starts.firstOrNull { it > today }
        if (after != null) return CycleBounds(start, after, true)
        if (prediction["available"] == true) {
            val est = SimpleDate.parse(prediction["estimated_start"] as? String) ?: return null
            return CycleBounds(start, est, false)
        }
        return null
    }

    /** Exact port of `phase_of(today, records, prediction, bbt=None)`. */
    fun phaseOf(
        today: SimpleDate,
        records: List<CyclePeriod>,
        prediction: Map<String, Any?>
    ): Map<String, Any?>? {
        val bounds = cycleFor(today, records, prediction) ?: return null
        val (start, nxt, real) = bounds
        if (!real) {
            val ws = SimpleDate.parse(prediction["window_start"] as? String)
            if (ws != null && today >= ws) return null
        }
        val luteal = (prediction["luteal_length"] as? Int) ?: LUTEAL_DEFAULT
        val active = records.firstOrNull { SimpleDate.parse(it.startDate) == start }
        val duration = when {
            active != null && active.endDate.isNullOrEmpty() -> (prediction["estimated_duration"] as? Int) ?: 5
            active != null -> {
                val end = SimpleDate.parse(active.endDate)
                if (end != null) SimpleDate.daysBetween(start, end).toInt() + 1
                else (prediction["estimated_duration"] as? Int) ?: 5
            }
            else -> (prediction["estimated_duration"] as? Int) ?: 5
        }
        val ovu = nxt.addDays(-luteal)
        if (today > nxt.addDays(-1)) return null

        val phase: String
        val daysIn: Int
        when {
            today <= start.addDays(duration - 1) -> {
                phase = "menstrual"
                daysIn = SimpleDate.daysBetween(start, today).toInt() + 1
            }
            today < ovu -> {
                phase = "follicular"
                daysIn = SimpleDate.daysBetween(start.addDays(duration), today).toInt() + 1
            }
            today <= ovu.addDays(1) -> {
                phase = "ovulation"
                daysIn = SimpleDate.daysBetween(ovu, today).toInt() + 1
            }
            else -> {
                phase = "luteal"
                daysIn = SimpleDate.daysBetween(ovu.addDays(1), today).toInt() + 1
            }
        }
        return linkedMapOf(
            "phase" to phase,
            "label" to (PHASE_LABELS[phase] ?: phase),
            "day" to daysIn,
            "cycle_day" to SimpleDate.daysBetween(start, today).toInt() + 1,
            "period_start" to start.iso,
            "next_start" to nxt.iso,
            "ovulation" to ovu.iso,
            "duration_used" to duration
        )
    }

    /** Exact port of `month_phases(month_first, month_last, records, prediction, bbt=None)`. */
    fun monthPhases(
        monthFirst: SimpleDate,
        monthLast: SimpleDate,
        records: List<CyclePeriod>,
        prediction: Map<String, Any?>
    ): List<Map<String, Any?>> {
        val marks = mutableListOf<Map<String, Any?>>()
        var day = monthFirst
        while (day <= monthLast) {
            val p = phaseOf(day, records, prediction)
            if (p != null) {
                marks.add(
                    linkedMapOf(
                        "date" to day.iso,
                        "phase" to p["phase"],
                        "label" to p["label"],
                        "cycle_day" to p["cycle_day"]
                    )
                )
            }
            day = day.addDays(1)
        }
        return marks
    }

    private fun recordedDays(
        records: List<CyclePeriod>,
        monthFirst: SimpleDate,
        monthLast: SimpleDate,
        today: SimpleDate,
        estDuration: Int?
    ): Set<String> {
        val days = linkedSetOf<String>()
        for (r in records) {
            val start = SimpleDate.parse(r.startDate) ?: continue
            val stop = if (!r.endDate.isNullOrEmpty()) {
                SimpleDate.parse(r.endDate) ?: start
            } else {
                val tentative = start.addDays((estDuration ?: 5) - 1)
                if (tentative < today) tentative else today
            }
            var day = if (start > monthFirst) start else monthFirst
            val last = if (stop < monthLast) stop else monthLast
            while (day <= last) {
                days.add(day.iso)
                day = day.addDays(1)
            }
        }
        return days
    }

    private fun completedCycles(records: List<CyclePeriod>, today: SimpleDate): List<Pair<SimpleDate, SimpleDate>> {
        val starts = records.mapNotNull { SimpleDate.parse(it.startDate) }.sorted()
        val out = mutableListOf<Pair<SimpleDate, SimpleDate>>()
        for (i in 0 until starts.size - 1) {
            if (starts[i + 1] <= today) out.add(starts[i] to starts[i + 1])
        }
        return out
    }

    /** Exact port of `month_marks(month_first, month_last, records, prediction, today, luteal)`. */
    fun monthMarks(
        monthFirst: SimpleDate,
        monthLast: SimpleDate,
        records: List<CyclePeriod>,
        prediction: Map<String, Any?>,
        today: SimpleDate,
        luteal: Int? = null
    ): List<Map<String, String>> {
        val lutealDays = luteal ?: LUTEAL_DEFAULT
        val estDuration = if (prediction["available"] == true) prediction["estimated_duration"] as? Int else null
        val marks = mutableMapOf<String, String>()
        for (d in recordedDays(records, monthFirst, monthLast, today, estDuration)) {
            marks[d] = "period"
        }

        fun put(day: SimpleDate, kind: String) {
            val key = day.iso
            if (key !in marks && day >= monthFirst && day <= monthLast) {
                marks[key] = kind
            }
        }

        fun fillFertile(ovulation: SimpleDate) {
            for (offset in -FERTILE_LEAD..1) {
                put(ovulation.addDays(offset), if (offset == 0) "ovulation" else "fertile")
            }
        }

        for ((_, nextStart) in completedCycles(records, today)) {
            fillFertile(nextStart.addDays(-lutealDays))
        }

        if (prediction["available"] == true) {
            val estStart = SimpleDate.parse(prediction["estimated_start"] as? String)
            val margin = (prediction["window"] as? Int) ?: 3
            if (estStart != null) {
                val winStart = estStart.addDays(-margin)
                val winEnd = estStart.addDays(margin)
                var day = monthFirst
                while (day <= monthLast) {
                    if (day >= winStart && day <= winEnd) {
                        put(day, "predicted")
                    }
                    day = day.addDays(1)
                }
            }
            val ovu = SimpleDate.parse(prediction["ovulation_date"] as? String)
            if (ovu != null) {
                fillFertile(ovu)
            }
        }

        return marks.entries.sortedBy { it.key }.map { linkedMapOf("date" to it.key, "kind" to it.value) }
    }

    /** Exact port of `insights(records, prediction, bbt=None)`. */
    fun insights(
        records: List<CyclePeriod>,
        bbt: List<CycleBbt> = emptyList()
    ): Map<String, Any?> {
        val sortedDesc = sortPeriodsDesc(records)
        val starts = sortedDesc.mapNotNull { SimpleDate.parse(it.startDate) }.sorted().takeLast(12)
        val gaps = mutableListOf<Int>()
        for (i in 0 until starts.size - 1) {
            gaps.add(SimpleDate.daysBetween(starts[i], starts[i + 1]).toInt())
        }

        val items = mutableListOf<Map<String, String>>()
        if (gaps.size >= 3) {
            val spread = (gaps.maxOrNull() ?: 0) - (gaps.minOrNull() ?: 0)
            when {
                spread <= 4 -> items.add(
                    linkedMapOf(
                        "kind" to "regularity",
                        "level" to "good",
                        "text" to "近 ${gaps.size} 个周期间隔波动 $spread 天内，周期规律。"
                    )
                )
                spread <= 7 -> items.add(
                    linkedMapOf(
                        "kind" to "regularity",
                        "level" to "fair",
                        "text" to "近 ${gaps.size} 个周期间隔波动 $spread 天，属常见范围。"
                    )
                )
                else -> items.add(
                    linkedMapOf(
                        "kind" to "regularity",
                        "level" to "watch",
                        "text" to "近 ${gaps.size} 个周期间隔波动 $spread 天，波动偏大；如持续如此可咨询医生。"
                    )
                )
            }
        }

        val luteal = if (bbt.isNotEmpty()) lutealFromBbt(sortedDesc, bbt) else null
        if (luteal != null) {
            if (luteal < 11) {
                items.add(
                    linkedMapOf(
                        "kind" to "luteal",
                        "level" to "watch",
                        "text" to "基础体温提示黄体期约 $luteal 天，偏短；如有备孕或不适考虑咨询医生。"
                    )
                )
            } else {
                items.add(
                    linkedMapOf(
                        "kind" to "luteal",
                        "level" to "good",
                        "text" to "基础体温提示你的黄体期约 $luteal 天，预估已按此校准。"
                    )
                )
            }
        }

        val durations = sortedDesc.take(8).mapNotNull { r ->
            val e = r.endDate?.let { SimpleDate.parse(it) } ?: return@mapNotNull null
            val s = SimpleDate.parse(r.startDate) ?: return@mapNotNull null
            SimpleDate.daysBetween(s, e).toInt() + 1
        }
        if (durations.size >= 3) {
            val med = medianInt(durations)
            if (med >= 8.0) {
                items.add(
                    linkedMapOf(
                        "kind" to "duration",
                        "level" to "watch",
                        "text" to "经期中位数约 ${med.toInt()} 天，偏长；出血量大或持续如此建议咨询医生。"
                    )
                )
            } else if (med <= 2.0) {
                items.add(
                    linkedMapOf(
                        "kind" to "duration",
                        "level" to "watch",
                        "text" to "经期中位数约 ${med.toInt()} 天，偏短；如明显变化可咨询医生。"
                    )
                )
            }
        }

        return linkedMapOf(
            "items" to items,
            "luteal_calibrated" to luteal,
            "disclaimer" to "健康洞察基于你的记录做统计描述，不构成诊断。"
        )
    }

    /** Exact port of `cycle2_collaboration.state(records, today)`. */
    fun statusState(records: List<CyclePeriod>, today: SimpleDate): Map<String, Any?> {
        val latest = sortPeriodsDesc(records).firstOrNull()
            ?: return linkedMapOf("label" to "暂无已确认记录", "day" to null, "pending_end" to false)
        val start = SimpleDate.parse(latest.startDate)
            ?: return linkedMapOf("label" to "暂无已确认记录", "day" to null, "pending_end" to false)
        val end = latest.endDate
        val elapsed = SimpleDate.daysBetween(start, today).toInt() + 1
        if (end.isNullOrEmpty() && elapsed in 1..10) {
            return linkedMapOf(
                "label" to "本次第 $elapsed 天 · 结束尚未确认",
                "day" to elapsed,
                "pending_end" to true
            )
        }
        if (end.isNullOrEmpty()) {
            return linkedMapOf(
                "label" to "开始于 ${start.iso} · 结束待确认",
                "day" to null,
                "pending_end" to true
            )
        }
        return linkedMapOf(
            "label" to "最近一次 ${latest.startDate} ～ $end",
            "day" to null,
            "pending_end" to false
        )
    }

    /** Exact port of `cycle2_collaboration.owner_for(conn, uid)`. */
    fun ownerFor(uid: String, settingsByUid: Map<String, CycleSettings>): String {
        for (candidate in listOf(uid, otherUid(uid))) {
            if (!(settingsByUid[candidate]?.shareWith.isNullOrEmpty())) return candidate
        }
        return uid
    }

    /** Exact port of `cycle2_collaboration.proxy_allowed(conn, owner, author)`. */
    fun proxyAllowed(
        owner: String,
        author: String,
        ownerSettings: CycleSettings,
        ownerCollab: CycleCollabConfig
    ): Boolean = author == otherUid(owner) &&
        ownerSettings.shareWith == author &&
        ownerSettings.shareActual != 0 &&
        ownerCollab.allowProxy != 0

    /** Filter pending proposals visible to `uid`. */
    fun filterVisibleProposals(
        uid: String,
        allProposals: List<CycleProposal>,
        settingsByUid: Map<String, CycleSettings>,
        collabByUid: Map<String, CycleCollabConfig>
    ): List<CycleProposal> = allProposals
        .filter { it.status == "pending" && (it.uid == uid || it.authorUid == uid) }
        .filter { p ->
            if (uid == p.uid) true
            else proxyAllowed(
                p.uid,
                uid,
                settingsByUid[p.uid] ?: CycleSettings(p.uid),
                collabByUid[p.uid] ?: CycleCollabConfig(p.uid)
            )
        }
        .sortedByDescending { it.id }

    /**
     * Partner visibility / privacy filter matching `cycle2_collaboration.partner_view`.
     * Returns null unless an explicit sharing grant or active care message exists.
     */
    fun partnerView(
        viewerUid: String,
        today: SimpleDate,
        ownerSettings: CycleSettings,
        ownerCollab: CycleCollabConfig,
        ownerPeriods: List<CyclePeriod>,
        ownerBbt: List<CycleBbt>,
        ownerNotes: List<CycleDayNote>,
        care: CycleCare? = null
    ): Map<String, Any?>? {
        val owner = otherUid(viewerUid)
        val grant = ownerSettings.shareWith == viewerUid
        val validCare = care?.takeIf {
            it.expiresOn >= today.iso && (viewerUid == owner || viewerUid == it.recipient)
        }
        val hasGrantData = grant && (
            ownerSettings.shareActual != 0 ||
                ownerSettings.sharePrediction != 0 ||
                ownerCollab.shareDetails != 0
            )
        if (!hasGrantData && validCare == null) return null

        val canProxy = proxyAllowed(owner, viewerUid, ownerSettings, ownerCollab)
        val partner = linkedMapOf<String, Any?>(
            "uid" to owner,
            "care" to validCare?.toMap(),
            "can_proxy" to canProxy
        )
        val sortedPeriods = sortPeriodsDesc(ownerPeriods)

        if (grant && ownerSettings.shareActual != 0) {
            val since = ownerSettings.shareSince
            val shared = sortedPeriods
                .filter { (it.endDate ?: today.iso) >= since }
                .map { r ->
                    val clipped = r.startDate < since
                    linkedMapOf<String, Any?>(
                        "id" to r.id,
                        "start_date" to if (clipped) since else r.startDate,
                        "end_date" to r.endDate,
                        "start_clipped" to clipped
                    )
                }
            val unclippedPeriods = shared
                .filter { it["start_clipped"] == false }
                .map { m ->
                    CyclePeriod(
                        id = (m["id"] as Long),
                        uid = owner,
                        startDate = m["start_date"] as String,
                        endDate = m["end_date"] as String?
                    )
                }
            partner["periods"] = shared
            partner["status"] = statusState(unclippedPeriods, today)
            partner["editable_periods"] = if (canProxy) {
                unclippedPeriods.map { r ->
                    linkedMapOf("id" to r.id, "start_date" to r.startDate, "end_date" to r.endDate)
                }
            } else emptyList()

            val first = SimpleDate(today.year, today.month, 1)
            val last = SimpleDate(today.year, today.month, SimpleDate.daysInMonth(today.year, today.month))
            val pred = if (ownerSettings.sharePrediction != 0) {
                predict(sortedPeriods, ownerSettings, today)
            } else emptyMap()
            partner["month_marks"] = monthMarks(first, last, sortedPeriods, pred, today)
                .filter { m ->
                    val k = m["kind"]
                    k == "period" || k == "predicted" || ownerSettings.sharePrediction != 0
                }
        }

        if (grant && ownerSettings.sharePrediction != 0) {
            val luteal = lutealFromBbt(sortedPeriods, ownerBbt)
            val pred = predict(sortedPeriods, ownerSettings, today, luteal)
            val allowedPredKeys = listOf("available", "estimated_start", "window_start", "window_end", "expired", "reason")
            val filteredPred = linkedMapOf<String, Any?>()
            for (k in allowedPredKeys) {
                if (pred.containsKey(k)) filteredPred[k] = pred[k]
            }
            partner["prediction"] = filteredPred
            val ph = phaseOf(today, sortedPeriods, pred)
            partner["today"] = if (ph != null) {
                linkedMapOf(
                    "phase" to ph["phase"],
                    "label" to ph["label"],
                    "day" to ph["day"],
                    "cycle_day" to ph["cycle_day"]
                )
            } else null
        }

        if (grant && ownerCollab.shareDetails != 0) {
            val since = ownerSettings.shareSince
            val days = ownerNotes
                .filter { it.date >= since }
                .sortedByDescending { it.date }
                .map { d ->
                    val m = linkedMapOf<String, Any?>(
                        "uid" to d.uid,
                        "date" to d.date,
                        "flow" to d.flow,
                        "pain" to d.pain,
                        "symptoms" to d.symptoms,
                        "mood" to d.mood,
                        "activity" to d.activity,
                        "relief" to d.relief,
                        "medication" to d.medication,
                        "effectiveness" to d.effectiveness,
                        "sex" to d.sex,
                        "updated_at" to d.updatedAt
                    )
                    if (d.noteShared != 0) m["note"] = d.note
                    m
                }
            partner["days"] = days
        }
        return partner
    }

    /** Compute field-level diff of a proposal against an existing period record (or null if new). */
    fun diffProposal(proposal: CycleProposal, existing: CyclePeriod?): ProposalDiff {
        if (existing == null) {
            return ProposalDiff(
                isCreate = true,
                periodId = proposal.periodId,
                startChanged = true,
                endChanged = proposal.endDate != null,
                oldStart = null,
                newStart = proposal.startDate,
                oldEnd = null,
                newEnd = proposal.endDate,
                versionConflict = proposal.periodId != null
            )
        }
        val conflict = proposal.baseVersion.isNotEmpty() && proposal.baseVersion != existing.updatedAt
        return ProposalDiff(
            isCreate = false,
            periodId = existing.id,
            startChanged = existing.startDate != proposal.startDate,
            endChanged = existing.endDate != proposal.endDate,
            oldStart = existing.startDate,
            newStart = proposal.startDate,
            oldEnd = existing.endDate,
            newEnd = proposal.endDate,
            versionConflict = conflict
        )
    }

    /**
     * Pure helper to apply an accepted proposal onto the period list after checking overlap and validity.
     * Returns Pair(errorMessageOrNull, updatedPeriodListOrNull).
     */
    fun applyProposal(
        proposal: CycleProposal,
        existingPeriods: List<CyclePeriod>,
        today: SimpleDate,
        newIdProvider: () -> Long = { (existingPeriods.maxOfOrNull { it.id } ?: 0L) + 1L }
    ): Pair<String?, List<CyclePeriod>?> {
        val err = validatePeriodDates(proposal.startDate, proposal.endDate, today)
        if (err != null) return err to null
        val targetId = proposal.periodId
        val existing = if (targetId != null) existingPeriods.firstOrNull { it.id == targetId } else null
        if (targetId != null && existing == null) return "原记录不存在" to null
        if (existing != null && proposal.baseVersion.isNotEmpty() && proposal.baseVersion != existing.updatedAt) {
            return "原记录已被修改，代记已过期" to null
        }
        val newEndKey = proposal.endDate ?: "9999-12-31"
        val overlaps = existingPeriods.any { r ->
            if (targetId != null && r.id == targetId) return@any false
            val rEndKey = r.endDate ?: "9999-12-31"
            r.startDate <= newEndKey && rEndKey >= proposal.startDate
        }
        if (overlaps) return "与已有记录重叠" to null

        val updated = existingPeriods.toMutableList()
        if (existing == null) {
            updated.add(
                CyclePeriod(
                    id = newIdProvider(),
                    uid = proposal.uid,
                    startDate = proposal.startDate,
                    endDate = proposal.endDate,
                    updatedAt = today.iso
                )
            )
        } else {
            val idx = updated.indexOfFirst { it.id == existing.id }
            updated[idx] = existing.copy(
                startDate = proposal.startDate,
                endDate = proposal.endDate,
                updatedAt = today.iso
            )
        }
        return null to sortPeriodsDesc(updated)
    }

    /** Validation helper matching `cycle2.mutate('period', ...)` date checks. */
    fun validatePeriodDates(startIso: String?, endIso: String?, today: SimpleDate): String? {
        val start = SimpleDate.parse(startIso) ?: return "开始日期须为 YYYY-MM-DD"
        if (start > today) return "不能记录未来日期"
        if (!endIso.isNullOrEmpty()) {
            val end = SimpleDate.parse(endIso) ?: return "结束日期须为 YYYY-MM-DD"
            if (end > today) return "结束日期不能是未来"
            if (end < start) return "结束日期不能早于开始日期"
        }
        return null
    }

    /** Validation helper matching `cycle2.mutate('day', ...)`. */
    fun validateDayNote(note: CycleDayNote, today: SimpleDate): String? {
        val day = SimpleDate.parse(note.date) ?: return "日期须为 YYYY-MM-DD"
        if (day > today) return "不能记录未来日期"
        if (note.flow !in FLOW) return "经量取值无效"
        if (note.pain !in PAIN) return "疼痛取值无效"
        if (note.symptoms.size > 12 || note.symptoms.any { it.length > 12 }) return "症状须为至多 12 项短文本"
        if (note.mood.length > 20) return "心情须为不超过 20 字的文本"
        if (note.note.length > 500) return "备注须为不超过 500 字的文本"
        if (note.activity.isNotEmpty() && note.activity !in ACTIVITY) return "影响取值无效"
        if (note.relief.length > 50) return "缓解须为不超过 50 字的文本"
        if (note.medication.length > 50) return "用药须为不超过 50 字的文本"
        if (note.effectiveness.isNotEmpty() && note.effectiveness !in EFFECTIVENESS) return "效果取值无效"
        if (note.sex.isNotEmpty() && note.sex !in SEX) return "性行为取值无效"
        return null
    }

    /** Validation helper matching `cycle2.mutate('bbt', ...)`. */
    fun validateBbt(dateIso: String?, tempC: Double?, today: SimpleDate): String? {
        val day = SimpleDate.parse(dateIso) ?: return "日期须为 YYYY-MM-DD"
        if (day > today) return "不能记录未来日期"
        if (tempC == null || tempC.isNaN() || tempC < 35.0 || tempC > 38.5) {
            return "体温须为 35.0～38.5 之间的数字"
        }
        return null
    }

    /**
     * Exact port of `cycle2_collaboration.snapshot(conn, uid, month, today)` matching `GET /api/cycle2`.
     */
    fun buildCycle2Response(
        callerUid: String,
        month: String,
        today: SimpleDate,
        ownerUid: String,
        ownerPeriods: List<CyclePeriod>,
        ownerBbt: List<CycleBbt>,
        ownerNotes: List<CycleDayNote>,
        ownerSettings: CycleSettings,
        ownerCollab: CycleCollabConfig,
        callerSettings: CycleSettings,
        callerCollab: CycleCollabConfig,
        callerPreferences: CyclePreferences,
        proposals: List<CycleProposal> = emptyList(),
        sourcesByPeriodId: Map<Long, CycleRecordSource> = emptyMap()
    ): Map<String, Any?> {
        val (first, last) = if (SimpleDate.isValidYearMonth(month)) {
            SimpleDate.monthBounds(month)
        } else {
            throw IllegalArgumentException("月份须为 YYYY-MM")
        }
        val sortedPeriods = sortPeriodsDesc(ownerPeriods)
        val sortedBbt = ownerBbt.sortedBy { it.date }
        val sortedNotes = ownerNotes.sortedByDescending { it.date }
        val luteal = lutealFromBbt(sortedPeriods, sortedBbt)
        val prediction = predict(sortedPeriods, ownerSettings, today, luteal)
        val phase = phaseOf(today, sortedPeriods, prediction)
        val calendar = monthPhases(first, last, sortedPeriods, prediction)
        val marks = monthMarks(first, last, sortedPeriods, prediction, today, luteal)
        val activePeriod = sortedPeriods.firstOrNull()?.takeIf { it.endDate.isNullOrEmpty() }

        val periodsOut = sortedPeriods.map { r ->
            val src = sourcesByPeriodId[r.id]
                ?: CycleRecordSource(r.id, ownerUid, ownerUid, ownerUid, null)
            r.toMap(src)
        }

        return linkedMapOf(
            "ok" to true,
            "uid" to ownerUid,
            "month" to month,
            "today" to phase,
            "prediction" to prediction,
            "calendar" to calendar,
            "month_marks" to marks,
            "periods" to periodsOut,
            "notes" to sortedNotes.map { it.toMap() },
            "bbt" to sortedBbt.map { it.toMap() },
            "insights" to insights(sortedPeriods, sortedBbt),
            "active" to activePeriod?.toMap(),
            "settings" to ownerSettings.toSnapshotMap(),
            "disclaimer" to DISCLAIMER,
            "collaboration" to ownerCollab.toMap(),
            "preferences" to callerPreferences.toMap(),
            "proposals" to proposals.map { it.toMap() },
            "status" to statusState(sortedPeriods, today),
            "shared_record" to ownerSettings.shareWith.isNotEmpty(),
            "own_settings" to callerSettings.toOwnSettingsMap(),
            "own_collaboration" to callerCollab.toMap(),
            "partner" to null,
            "shared" to (ownerUid != callerUid),
            "owner_name" to "共同记录"
        )
    }

    /**
     * Exact port of reminder evaluation logic from `cycle2_collaboration.reminder_pass`.
     * Caller handles hour >= 9 gating and deduplication against stored notice keys.
     */
    fun evaluateReminders(
        today: SimpleDate,
        hourOfDay: Int,
        settingsByUid: Map<String, CycleSettings>,
        collabByUid: Map<String, CycleCollabConfig>,
        preferencesByUid: Map<String, CyclePreferences>,
        periodsByUid: Map<String, List<CyclePeriod>>,
        bbtByUid: Map<String, List<CycleBbt>>
    ): List<ReminderTrigger> {
        if (hourOfDay < 9) return emptyList()
        val triggers = mutableListOf<ReminderTrigger>()

        for (owner in listOf("a", "b")) {
            if (ownerFor(owner, settingsByUid) != owner) continue
            val records = sortPeriodsDesc(periodsByUid[owner].orEmpty())
            if (records.isEmpty()) continue
            val ownerSettings = settingsByUid[owner] ?: CycleSettings(owner)
            val ownerCollab = collabByUid[owner] ?: CycleCollabConfig(owner)
            val temps = bbtByUid[owner].orEmpty()
            val pred = predict(records, ownerSettings, today, lutealFromBbt(records, temps))
            val key = records[0].startDate

            for (recipient in listOf(owner, otherUid(owner))) {
                val pref = preferencesByUid[recipient] ?: CyclePreferences(recipient)
                if (!(pref.enabled != 0 || (recipient == owner && ownerSettings.remindersEnabled != 0))) {
                    continue
                }
                if (recipient == owner && ownerSettings.remindersEnabled != 0 && pref.enabled == 0) {
                    if (pred["available"] == true) {
                        val ws = SimpleDate.parse(pred["window_start"] as String) ?: continue
                        val we = SimpleDate.parse(pred["window_end"] as String) ?: continue
                        val due = ws.addDays(-ownerSettings.reminderDays)
                        if (today in due..we) {
                            triggers.add(
                                ReminderTrigger(
                                    ownerUid = owner,
                                    recipientUid = owner,
                                    kind = "private_upcoming",
                                    eventKey = "upcoming:$key",
                                    title = "私人提醒",
                                    content = "你有一条私人提醒，请打开个人记录查看。"
                                )
                            )
                        }
                    }
                    continue
                }

                fun addIfAllowed(kind: String, detail: String) {
                    if (pref.enabled == 0 || !pref.isKindEnabled(kind)) return
                    if (recipient != owner) {
                        if (ownerSettings.shareSince.isNotEmpty() && ownerSettings.shareSince > today.iso) return
                        if (ownerSettings.shareWith != recipient || ownerCollab.allowNotifications == 0) return
                        if (kind in setOf("upcoming", "pms", "pending") && ownerSettings.sharePrediction == 0) return
                        if (kind == "started" && ownerSettings.shareActual == 0) return
                        if (kind == "discomfort" && ownerCollab.shareDetails == 0) return
                    }
                    val detailed = kind != "pending" && pref.noticeDetails != 0 &&
                        (recipient == owner || ownerCollab.allowNoticeDetails != 0)
                    val title = if (detailed) "周期状态更新" else "私人状态提醒"
                    val content = when {
                        detailed -> detail
                        kind == "pending" -> "周期信息待确认；未记录不代表推迟。"
                        kind == "pms" -> "对方可能临近经前期，打开后查看可提供的照顾。"
                        else -> "身体记录有更新，打开后查看。"
                    }
                    triggers.add(
                        ReminderTrigger(
                            ownerUid = owner,
                            recipientUid = recipient,
                            kind = kind,
                            eventKey = "$kind:$key",
                            title = title,
                            content = content
                        )
                    )
                }

                if (pred["available"] == true) {
                    val start = SimpleDate.parse(pred["window_start"] as String) ?: continue
                    val end = SimpleDate.parse(pred["window_end"] as String) ?: continue
                    if (today >= start.addDays(-pref.advanceDays) && today <= end) {
                        addIfAllowed("upcoming", "根据已有记录，近期可能进入经期；预估仅供参考。")
                    }
                    val luteal = (pred["luteal_length"] as? Int) ?: LUTEAL_DEFAULT
                    val pmsLead = minOf(maxOf(pref.advanceDays, 2), maxOf(luteal - 3, 2))
                    val pmsDay = start.addDays(-pmsLead)
                    if (today >= pmsDay && today < start) {
                        addIfAllowed("pms", "对方可能进入经前期，情绪或精力可能有变化；这是基于周期的估计。")
                    }
                } else if (pred["expired"] == true) {
                    addIfAllowed("pending", "周期信息待确认；未记录不代表推迟。")
                }
            }
        }
        return triggers
    }
}

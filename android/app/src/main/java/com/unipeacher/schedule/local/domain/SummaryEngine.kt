package com.unipeacher.schedule.local.domain

import com.google.gson.Gson
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.lang.Math.rint

/**
 * Pure Kotlin port of monthly summary facts, stats, fallback capsule, prompts,
 * navigation metadata, and optional OpenAI-compatible LLM client from `_ref_backend/app.py`.
 */
object SummaryEngine {

    const val SUMMARY_SYSTEM_PROMPT =
        "你在帮一对情侣整理他们这个月的共同记录。材料全部来自他们自己填的日程表、手账和留言，不是你的想象。\n" +
            "任务：写一篇这个月的回顾，读起来像有人替他们把本子翻了一遍、随手记下来的，而不是 AI、客服或者情感博主的文案。\n" +
            "用第三人称写，称呼他们的名字，不要用「我」冒充其中一方说话。\n" +
            "\n" +
            "写法：\n" +
            "- 只用材料里出现过的东西。可以顺着材料想象当时的情景，但不要编造活动、地点、天气、对话或数字；拿不准就略过。\n" +
            "- 只写做过的和说过的；材料里没写的心理活动、谁在乎谁，都不要替他们补。\n" +
            "- 用具体的名词和动作，少用形容词。写「周三晚上九点还在实验楼」比写「你总是那么努力」好。\n" +
            "- 挑 2 到 3 个具体的点展开：某篇手账、某条留言、某个反复出现的日程、两个人的空档怎么错开的；其余一笔带过。\n" +
            "- 最多写三件事，每件一两句。不要把材料逐条过一遍，也不要写「先翻日程」「其余手账翻过去」这类翻页旁白。\n" +
            "- 数字最多留两三个，其余删掉；不要报流水账式的次数统计。\n" +
            "- 不要比较谁更忙、谁排第一；材料里的「出现最多」只作背景，不要改写成结论。\n" +
            "- 可以有温度，但不要煽情、不要升华、不要给建议、不要替他们安排下个月。\n" +
            "- 称呼直接用名字，不用「宝贝们」「亲爱的」这类泛称。\n" +
            "\n" +
            "不要出现：时光荏苒、岁月、点点滴滴、闪闪发光、小确幸、双向奔赴、未来可期、继续加油、愿你们、" +
            "陪伴是最长情的告白；也不要「总的来说」「值得一提的是」「这份记录」「数据表明」。\n" +
            "不要排比堆叠，不要「不是……而是……」，不要每段都放表情符号，不要用祝福或金句收尾。\n" +
            "\n" +
            "格式：3 段左右，段间空一行，300~450 字。不要标题、列表、加粗，表情符号最多两个。"

    private val GSON = Gson()

    data class LongestFree(
        val minutes: Int,
        val date: String,
        val start: String,
        val end: String,
        val fullDay: Boolean
    )

    data class MonthDiaryFact(
        val date: String,
        val title: String,
        val location: String = "",
        val mood: String = "",
        val content: String = "",
        val authorName: String = ""
    )

    data class MonthCommentFact(
        val name: String = "",
        val text: String = ""
    )

    data class MonthFacts(
        val ym: String,
        val first: String,
        val last: String,
        val monthLabel: String,
        val names: Map<String, String>,
        val daysCount: Int,
        val freeHours: Double,
        val freeDays: Int,
        val longestFree: LongestFree,
        val conflicts: Int,
        val eventCounts: Map<String, Int>,
        val topTitles: Map<String, List<Pair<String, Int>>>,
        val busiestDay: String,
        val busiestTotal: Int,
        val diaries: List<MonthDiaryFact>,
        val nPhotos: Int,
        val comments: List<MonthCommentFact>,
        val wishes: List<String>,
        val anniversaries: List<String>
    )

    /** Matches Python app.py `default_summary_month(now)`. */
    fun defaultSummaryMonth(today: SimpleDate = SimpleDate.todayInZone()): String {
        val monthEnd = SimpleDate.monthBounds(today.yearMonth).second
        val anchor = if (today == monthEnd) today else SimpleDate(today.year, today.month, 1).addDays(-1)
        return anchor.yearMonth
    }

    /** Matches Python app.py `valid_month(ym)`. */
    fun validMonth(ym: String?): Boolean = SimpleDate.isValidYearMonth(ym)

    /** Matches Python app.py `_shift_month(ym, delta)`. */
    fun shiftMonth(ym: String, delta: Int): String = SimpleDate.shiftMonth(ym, delta)

    private fun clip(text: String?, limit: Int): String {
        val compact = (text ?: "").trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }.joinToString(" ")
        return if (compact.length <= limit) compact else compact.substring(0, limit).trimEnd() + "…"
    }

    private fun round1(value: Double): Double = rint(value * 10.0) / 10.0

    /**
     * Exact port of `month_facts(ym)` from `_ref_backend/app.py`.
     */
    fun buildMonthFacts(
        ym: String,
        users: Map<String, UserProfile>,
        events: List<DomainEvent>,
        overrides: List<DomainOverride>,
        diariesInMonth: List<DomainDiary>,
        photoCountInMonth: Int,
        commentsInMonth: List<DomainComment>,
        doneWishesInMonth: List<DomainWish>,
        anniversaries: List<DomainAnniversary>,
        meta: Map<String, String> = emptyMap()
    ): MonthFacts {
        val (first, last) = SimpleDate.monthBounds(ym)
        val firstIso = first.iso
        val lastIso = last.iso
        val nameA = users["a"]?.name ?: "a"
        val nameB = users["b"]?.name ?: "b"
        val names = linkedMapOf("a" to nameA, "b" to nameB)

        val ovMap = EventEngine.buildOverrideMap(overrides)
        val byId = events.associateBy { it.id }
        var ws = SimpleDate.parseHHMMOrNull(meta["window_start"] ?: "08:00") ?: 480
        var we = SimpleDate.parseHHMMOrNull(meta["window_end"] ?: "22:00") ?: 1320
        if (ws >= we) {
            ws = 480
            we = 1320
        }
        val minGap = meta["min_gap"]?.toIntOrNull() ?: 20

        var freeMinutes = 0
        var freeDays = 0
        var conflicts = 0
        var longestMinutes = 0
        var longestDate = ""
        var longestStart = ""
        var longestEnd = ""
        var eventCountA = 0
        var eventCountB = 0
        val titleCountsA = mutableMapOf<String, Int>()
        val titleCountsB = mutableMapOf<String, Int>()
        var busiestDay = ""
        var busiestTotal = 0
        var daysCount = 0

        var day = first
        while (day <= last) {
            daysCount += 1
            val dStr = day.iso
            val expA = EventEngine.expandEventsForDate(day, events, ovMap, byId, users["a"]?.week1, setOf("a", "both"))
            val expB = EventEngine.expandEventsForDate(day, events, ovMap, byId, users["b"]?.week1, setOf("b", "both"))

            val busyA = expA.occurrences.map {
                listOf(SimpleDate.parseHHMM(it["tstart"] as String), SimpleDate.parseHHMM(it["tend"] as String))
            }
            val busyB = expB.occurrences.map {
                listOf(SimpleDate.parseHHMM(it["tstart"] as String), SimpleDate.parseHHMM(it["tend"] as String))
            }
            val free = EventEngine.computeFreeIntervals(busyA + busyB, ws, we, minGap)
            val mins = free.sumOf { it[1] - it[0] }
            freeMinutes += mins
            if (mins >= 60) freeDays += 1
            for (iv in free) {
                val dur = iv[1] - iv[0]
                if (dur > longestMinutes) {
                    longestMinutes = dur
                    longestDate = dStr
                    longestStart = SimpleDate.formatHHMM(iv[0])
                    longestEnd = SimpleDate.formatHHMM(iv[1])
                }
            }

            for (ea in expA.occurrences) {
                val eaId = (ea["id"] as Number).toLong()
                val eaS = SimpleDate.parseHHMM(ea["tstart"] as String)
                val eaE = SimpleDate.parseHHMM(ea["tend"] as String)
                for (eb in expB.occurrences) {
                    val ebId = (eb["id"] as Number).toLong()
                    if (eaId == ebId) continue
                    val s = maxOf(eaS, SimpleDate.parseHHMM(eb["tstart"] as String))
                    val e = minOf(eaE, SimpleDate.parseHHMM(eb["tend"] as String))
                    if (s < e) conflicts += 1
                }
            }

            eventCountA += expA.occurrences.size
            eventCountB += expB.occurrences.size
            val dayTotal = expA.occurrences.size + expB.occurrences.size
            for (ev in expA.occurrences) {
                val t = ev["title"] as String
                titleCountsA[t] = (titleCountsA[t] ?: 0) + 1
            }
            for (ev in expB.occurrences) {
                val t = ev["title"] as String
                titleCountsB[t] = (titleCountsB[t] ?: 0) + 1
            }
            if (dayTotal > busiestTotal) {
                busiestDay = dStr
                busiestTotal = dayTotal
            }
            day = day.addDays(1)
        }

        val topTitles = linkedMapOf(
            "a" to titleCountsA.entries.sortedWith(compareBy({ -it.value }, { it.key })).take(4).map { it.key to it.value },
            "b" to titleCountsB.entries.sortedWith(compareBy({ -it.value }, { it.key })).take(4).map { it.key to it.value }
        )

        val fullDay = longestMinutes >= maxOf(0, (we - ws) - 60)
        val monthSuffix = ym.substring(5, 7)
        val monthAnnivs = anniversaries
            .filter { it.date.length >= 7 && it.date.substring(5, 7) == monthSuffix }
            .map { "${it.title}（${it.date}）" }

        val diaryFacts = diariesInMonth
            .sortedWith(compareBy({ it.date }, { it.id }))
            .map { d ->
                MonthDiaryFact(
                    date = d.date,
                    title = d.title,
                    location = d.location,
                    mood = d.mood,
                    content = d.content,
                    authorName = names[d.authorUid] ?: ""
                )
            }

        val commentFacts = commentsInMonth
            .sortedBy { it.id }
            .map { c ->
                MonthCommentFact(
                    name = c.authorName ?: users[c.uid]?.name ?: "",
                    text = c.text
                )
            }

        val wishTitles = doneWishesInMonth
            .filter { it.isDone == 1 && it.doneAt.startsWith(ym) }
            .sortedBy { it.doneAt }
            .map { it.title }

        return MonthFacts(
            ym = ym,
            first = firstIso,
            last = lastIso,
            monthLabel = "${first.year}年${first.month}月",
            names = names,
            daysCount = daysCount,
            freeHours = round1(freeMinutes / 60.0),
            freeDays = freeDays,
            longestFree = LongestFree(longestMinutes, longestDate, longestStart, longestEnd, fullDay),
            conflicts = conflicts,
            eventCounts = linkedMapOf("a" to eventCountA, "b" to eventCountB),
            topTitles = topTitles,
            busiestDay = busiestDay,
            busiestTotal = busiestTotal,
            diaries = diaryFacts,
            nPhotos = photoCountInMonth,
            comments = commentFacts,
            wishes = wishTitles,
            anniversaries = monthAnnivs
        )
    }

    /** Exact port of `stats` list built inside `generate_month_summary`. */
    fun buildMonthStats(facts: MonthFacts): List<Map<String, String>> = listOf(
        linkedMapOf("k" to "共同空闲", "v" to "${facts.freeHours}h"),
        linkedMapOf("k" to "两人日程", "v" to "${(facts.eventCounts["a"] ?: 0) + (facts.eventCounts["b"] ?: 0)}项"),
        linkedMapOf("k" to "手账 / 照片", "v" to "${facts.diaries.size}篇 / ${facts.nPhotos}张"),
        linkedMapOf("k" to "留言", "v" to "${facts.comments.size}条")
    )

    /** Exact port of `build_month_user_prompt(facts)`. */
    fun buildMonthUserPrompt(facts: MonthFacts): String {
        val a = facts.names["a"] ?: "a"
        val b = facts.names["b"] ?: "b"
        val lines = mutableListOf(
            "【${facts.monthLabel} 的原始记录】",
            "",
            "两个人：$a、$b",
            "",
            "日程",
            "- 两人课表里同时空出来的时间合计 ${facts.freeHours} 小时，分布在 ${facts.freeDays} 天。"
        )
        val lf = facts.longestFree
        if (lf.minutes >= 60) {
            if (lf.fullDay) {
                lines.add("- 最长的一段是 ${lf.date.drop(5)}，那天两个人整天都没有安排。")
            } else {
                lines.add("- 其中最长的一段是 ${lf.date.drop(5)} ${lf.start}–${lf.end}，${round1(lf.minutes / 60.0)} 小时。")
            }
        }
        for ((uid, name) in listOf("a" to a, "b" to b)) {
            val tops = facts.topTitles[uid]?.joinToString("、") { "${it.first}×${it.second}" }
                ?.takeIf { it.isNotEmpty() } ?: "无"
            lines.add("- $name：共 ${facts.eventCounts[uid] ?: 0} 次日程，出现最多的是 $tops。")
        }
        if (facts.busiestDay.isNotEmpty() && facts.busiestTotal >= 4) {
            lines.add("- 最忙的一天是 ${facts.busiestDay}，两个人加起来 ${facts.busiestTotal} 件事。")
        }
        if (facts.conflicts > 0) {
            lines.add("- 有 ${facts.conflicts} 次两人的日程时间撞在一起。")
        }

        lines.add("")
        lines.add("手账（${facts.diaries.size} 篇，照片 ${facts.nPhotos} 张）")
        if (facts.diaries.isNotEmpty()) {
            for (d in facts.diaries.take(12)) {
                val bits = mutableListOf("${d.date.drop(5)} 《${d.title}》")
                if (d.location.isNotEmpty()) bits.add("地点：${d.location}")
                if (d.mood.isNotEmpty()) bits.add("心情：${d.mood}")
                if (d.content.isNotEmpty()) bits.add("正文：${clip(d.content, 50)}")
                lines.add("- " + bits.joinToString("｜"))
            }
            if (facts.diaries.size > 12) {
                lines.add("- 还有 ${facts.diaries.size - 12} 篇没列出来。")
            }
        } else {
            lines.add("- 这个月没有写手账。")
        }

        lines.add("")
        lines.add("留言（${facts.comments.size} 条）")
        if (facts.comments.isNotEmpty()) {
            for (c in facts.comments.take(8)) {
                lines.add("- ${c.name.ifEmpty { "对方" }}：${clip(c.text, 60)}")
            }
        } else {
            lines.add("- 这个月没有留言。")
        }

        lines.add("")
        lines.add("其他")
        lines.add("- 完成的心愿：${if (facts.wishes.isNotEmpty()) facts.wishes.joinToString("、") else "无"}")
        lines.add("- 这个月的纪念日：${if (facts.anniversaries.isNotEmpty()) facts.anniversaries.joinToString("、") else "无"}")
        lines.add("")
        lines.add("请按前面的要求写这个月的回顾。只写上面出现过的内容。")
        return lines.joinToString("\n")
    }

    /** Exact port of `build_month_fallback(facts)` (non-AI capsule). */
    fun buildMonthFallback(facts: MonthFacts): String {
        val a = facts.names["a"] ?: "a"
        val b = facts.names["b"] ?: "b"
        val paras = mutableListOf<String>()

        var head = "${facts.monthLabel}过完了。"
        if (facts.diaries.isNotEmpty()) {
            val titles = facts.diaries.take(4).joinToString("、") { "《${it.title}》" }
            val more = if (facts.diaries.size > 4) "等" else ""
            head += "记了 ${facts.diaries.size} 篇手账，$titles$more。"
        } else {
            head += "这个月没有新手账。"
        }
        paras.add(head)

        var agenda = "${a}的日程有 ${facts.eventCounts["a"] ?: 0} 次，${b}有 ${facts.eventCounts["b"] ?: 0} 次。"
        if (facts.freeHours > 0.0) {
            agenda += "课表上两个人同时空着的时间一共 ${facts.freeHours} 小时，分成 ${facts.freeDays} 天。"
            val lf = facts.longestFree
            if (lf.minutes >= 120) {
                agenda += if (lf.fullDay) {
                    "${lf.date.drop(5)} 那天两个人都没安排。"
                } else {
                    "最长的一段在 ${lf.date.drop(5)}，${lf.start} 到 ${lf.end}。"
                }
            }
        } else {
            agenda += "这个月两个人的日程几乎没有错开，没有整块的共同空档。"
        }
        if (facts.busiestDay.isNotEmpty() && facts.busiestTotal >= 4) {
            agenda += "最挤的是 ${facts.busiestDay.drop(5)}，两个人那天加起来 ${facts.busiestTotal} 件事。"
        }
        paras.add(agenda)

        val tail = mutableListOf<String>()
        if (facts.nPhotos > 0) tail.add("留下 ${facts.nPhotos} 张照片")
        if (facts.comments.isNotEmpty()) tail.add("互相留了 ${facts.comments.size} 条留言")
        if (facts.wishes.isNotEmpty()) tail.add("完成心愿：" + facts.wishes.take(3).joinToString("、"))
        paras.add(if (tail.isNotEmpty()) tail.joinToString("，") + "。" else "这个月没有留下照片和留言。")

        return paras.joinToString("\n\n")
    }

    /** Exact port of `_month_nav(ym)` from `_ref_backend/app.py`. */
    fun buildMonthNav(
        ym: String,
        currentYm: String,
        earliestDiaryYm: String? = null,
        earliestCommentYm: String? = null
    ): Map<String, Any> {
        val floor = shiftMonth(currentYm, -24)
        val candidates = listOfNotNull(
            earliestDiaryYm?.takeIf { it.length >= 7 }?.substring(0, 7),
            earliestCommentYm?.takeIf { it.length >= 7 }?.substring(0, 7)
        )
        var earliest = candidates.minOrNull() ?: floor
        if (earliest < floor) earliest = floor
        val prevYm = shiftMonth(ym, -1)
        val nextYm = shiftMonth(ym, 1)
        val y = ym.substring(0, 4).toInt()
        val m = ym.substring(5, 7).toInt()
        return linkedMapOf(
            "month" to ym,
            "month_label" to "${y}年${m}月",
            "is_current" to (ym == currentYm),
            "has_prev" to (prevYm >= earliest && prevYm < currentYm),
            "has_next" to (nextYm <= currentYm)
        )
    }

    /** Build cached core summary payload (`_build_summary_res`). */
    fun buildSummaryCore(
        facts: MonthFacts,
        stats: List<Map<String, String>> = buildMonthStats(facts),
        aiContent: String? = null
    ): Map<String, Any?> = linkedMapOf(
        "title" to "月度胶囊 · ${facts.monthLabel}",
        "content" to (aiContent?.takeIf { it.isNotBlank() } ?: buildMonthFallback(facts)),
        "stats" to stats,
        "is_ai" to !aiContent.isNullOrBlank()
    )

    /** Merge summary core with navigation fields matching `GET /api/summary`. */
    fun buildSummaryResponse(
        core: Map<String, Any?>,
        nav: Map<String, Any>,
        generating: Boolean = false
    ): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        out.putAll(core)
        if (generating) out["generating"] = true
        out.putAll(nav)
        return out
    }

    /**
     * Pure JDK OpenAI-compatible chat completions call matching `call_llm_api` in `_ref_backend/app.py`.
     * Returns null on missing config, network error, or invalid response.
     */
    @Suppress("UNCHECKED_CAST")
    fun callLlmApi(
        apiBase: String?,
        apiKey: String?,
        modelName: String?,
        systemPrompt: String,
        userPrompt: String,
        timeoutMs: Int = 120_000
    ): String? {
        var urlStr = (apiBase ?: "").trim()
        val key = (apiKey ?: "").trim()
        val model = (modelName ?: "").trim().ifEmpty { "deepseek-chat" }
        if (urlStr.isEmpty() || key.isEmpty()) return null
        if (!urlStr.endsWith("/chat/completions")) {
            urlStr = urlStr.trimEnd('/') + "/chat/completions"
        }

        val payload = linkedMapOf(
            "model" to model,
            "messages" to listOf(
                linkedMapOf("role" to "system", "content" to systemPrompt),
                linkedMapOf("role" to "user", "content" to userPrompt)
            ),
            "temperature" to 0.7,
            "max_tokens" to 1600
        )
        val bodyJson = GSON.toJson(payload)
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = minOf(timeoutMs, 30_000)
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $key")
                setRequestProperty("User-Agent", "couple-schedule-local/1.0")
            }
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(bodyJson)
            }
            val code = conn.responseCode
            if (code !in 200..299) return null
            val respText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            val parsed = GSON.fromJson<Map<String, Any?>>(respText, Map::class.java) ?: return null
            val choices = parsed["choices"] as? List<*> ?: return null
            val first = choices.firstOrNull() as? Map<String, Any?> ?: return null
            val message = first["message"] as? Map<String, Any?> ?: return null
            (message["content"] as? String)?.trim()
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

package com.unipeacher.schedule.local.api

import android.content.Context
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.unipeacher.schedule.local.CoupleScheduleApp
import com.unipeacher.schedule.local.data.*
import com.unipeacher.schedule.local.domain.*
import com.unipeacher.schedule.local.notify.NotificationHelper
import com.unipeacher.schedule.local.notify.ReminderScheduler
import com.unipeacher.schedule.local.sync.MediaSyncManager
import com.unipeacher.schedule.local.sync.SyncEngine
import java.io.File
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.util.UUID

data class LocalApiResponse(
    val status: Int,
    val contentType: String = "application/json; charset=utf-8",
    val body: String,
    val extraHeaders: Map<String, String> = emptyMap()
)

class LocalApiRouter(
    private val context: Context,
    private val db: AppDatabase,
    private val prefs: AppPrefs,
    private val syncEngine: SyncEngine,
    private val mediaManager: MediaSyncManager
) {
    private val gson = Gson()
    private val mapType = object : TypeToken<Map<String, Any?>>() {}.type
    private val stagedDir: File by lazy {
        File(context.cacheDir, "staged_uploads").apply { mkdirs() }
    }

    fun handle(
        method: String,
        pathWithQuery: String,
        headersJson: String,
        bodyType: String,
        bodyPayload: String
    ): LocalApiResponse {
        val qIdx = pathWithQuery.indexOf('?')
        val path = if (qIdx >= 0) pathWithQuery.substring(0, qIdx) else pathWithQuery
        val query = if (qIdx >= 0) parseQuery(pathWithQuery.substring(qIdx + 1)) else emptyMap()
        val upperMethod = method.uppercase()

        return try {
            when {
                path == "/api/health" -> ok(mapOf("ok" to true, "mode" to "local-standalone"))

                // ---- Identity & Session (local-first: no login wall!) ----
                path == "/api/meta" -> handleMeta()
                path == "/api/me" -> handleMe()
                path == "/api/login" && upperMethod == "POST" -> handleLocalSwitchRole(parseJsonBody(bodyType, bodyPayload))
                path == "/api/logout" && upperMethod == "POST" -> ok(mapOf("ok" to true))
                path == "/api/password" && upperMethod == "POST" -> ok(mapOf("ok" to true, "note" to "离线版无需密码"))

                // ---- Calendar / Week / Month ----
                path == "/api/week" && upperMethod == "GET" -> handleWeek(query)
                path == "/api/month" && upperMethod == "GET" -> handleMonth(query)
                path.startsWith("/api/event/") && upperMethod == "GET" -> handleEventDetail(path.removePrefix("/api/event/"), query)

                // ---- Events CRUD & Overrides ----
                path == "/api/events" && upperMethod == "POST" -> handleCreateEvent(parseJsonBody(bodyType, bodyPayload))
                path == "/api/events/update" && upperMethod == "POST" -> handleUpdateEvent(parseJsonBody(bodyType, bodyPayload))
                path == "/api/events/delete" && upperMethod == "POST" -> handleDeleteEvent(parseJsonBody(bodyType, bodyPayload))
                path == "/api/events/override" && upperMethod == "POST" -> handleSaveOverride(parseJsonBody(bodyType, bodyPayload))
                path == "/api/events/override/delete" && upperMethod == "POST" -> handleDeleteOverride(parseJsonBody(bodyType, bodyPayload))

                // ---- Comments ----
                path == "/api/comment" && upperMethod == "POST" -> handleAddComment(parseJsonBody(bodyType, bodyPayload))
                path == "/api/comment/delete" && upperMethod == "POST" -> handleDeleteComment(parseJsonBody(bodyType, bodyPayload))

                // ---- Anniversaries ----
                path == "/api/anniversaries" && upperMethod == "POST" -> handleCreateAnniversary(parseJsonBody(bodyType, bodyPayload))
                path == "/api/anniversaries/delete" && upperMethod == "POST" -> handleDeleteAnniversary(parseJsonBody(bodyType, bodyPayload))

                // ---- Diaries & Media Upload ----
                path == "/api/diaries" && upperMethod == "GET" -> handleGetDiaries(query)
                path == "/api/diaries/upload" && upperMethod == "POST" -> handleUploadDiaryMedia(bodyType, bodyPayload)
                path == "/api/diaries" && upperMethod == "POST" -> handleCreateDiary(parseJsonBody(bodyType, bodyPayload))
                path == "/api/diaries/update" && upperMethod == "POST" -> handleUpdateDiary(parseJsonBody(bodyType, bodyPayload))
                path == "/api/diaries/delete" && upperMethod == "POST" -> handleDeleteDiary(parseJsonBody(bodyType, bodyPayload))

                // ---- Wishes ----
                path == "/api/wishes" && upperMethod == "GET" -> handleListWishes()
                path == "/api/wishes" && upperMethod == "POST" -> handleCreateWish(parseJsonBody(bodyType, bodyPayload))
                path == "/api/wishes/toggle" && upperMethod == "POST" -> handleToggleWish(parseJsonBody(bodyType, bodyPayload))
                path == "/api/wishes/update" && upperMethod == "POST" -> handleUpdateWish(parseJsonBody(bodyType, bodyPayload))
                path == "/api/wishes/delete" && upperMethod == "POST" -> handleDeleteWish(parseJsonBody(bodyType, bodyPayload))

                // ---- Trips ----
                path == "/api/trips" && upperMethod == "GET" -> handleListTrips()
                path == "/api/trips/detail" && upperMethod == "GET" -> handleTripDetail(query)
                path == "/api/trips" && upperMethod == "POST" -> handleMutateTrips(parseJsonBody(bodyType, bodyPayload))

                // ---- Messages / Notifications ----
                (path == "/api/messages" || path == "/api/notifications") && upperMethod == "GET" -> handleListMessages()
                (path == "/api/messages/read" || path == "/api/notifications/read") && upperMethod == "POST" -> handleMarkMessagesRead(parseJsonBody(bodyType, bodyPayload))
                (path == "/api/messages/delete" || path == "/api/notifications/delete") && upperMethod == "POST" -> handleDeleteMessages(parseJsonBody(bodyType, bodyPayload))
                path == "/api/notifications/test" && upperMethod == "POST" -> handleTestNotification()

                // ---- Settings & Export ----
                path == "/api/settings" && upperMethod == "GET" -> handleGetSettings()
                path == "/api/settings" && upperMethod == "POST" -> handleSaveSettings(parseJsonBody(bodyType, bodyPayload))
                path == "/api/export" && upperMethod == "GET" -> handleExportJson()

                // ---- Monthly Summary ----
                path == "/api/summary" && upperMethod == "GET" -> handleSummary(query)
                path == "/api/summary/push" && upperMethod == "POST" -> err(400, "离线版已改为本机通知，请直接查看月度胶囊")

                // ---- Cycle v2 ----
                path == "/api/cycle2" && upperMethod == "GET" -> handleCycle2Get(query)
                path == "/api/cycle2/export" && upperMethod == "GET" -> handleCycle2Export()
                path.startsWith("/api/cycle2/") && upperMethod == "POST" -> handleCycle2Mutate(path.removePrefix("/api/cycle2/"), parseJsonBody(bodyType, bodyPayload))

                else -> err(404, "API not found: $path")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Local API error $upperMethod $path", e)
            err(500, e.message ?: "本地处理失败")
        }
    }

    // ---------------------------------------------------------------- Identity & Users

    private fun usersMap(): Map<String, UserProfile> = linkedMapOf(
        "a" to UserProfile("a", prefs.nameA, prefs.week1, if (prefs.myRole == "a") prefs.pushToken else ""),
        "b" to UserProfile("b", prefs.nameB, prefs.week1, if (prefs.myRole == "b") prefs.pushToken else "")
    )

    private fun metaMap(): Map<String, String> {
        val out = linkedMapOf<String, String>()
        db.metaDao().getAll().forEach { out[it.key] = it.value }
        out.putIfAbsent("window_start", SimpleDate.formatHHMM(prefs.windowStart))
        out.putIfAbsent("window_end", SimpleDate.formatHHMM(prefs.windowEnd))
        out.putIfAbsent("min_gap", prefs.minGap.toString())
        if (prefs.llmApiBase.isNotBlank()) out["llm_api_base"] = prefs.llmApiBase
        if (prefs.llmApiKey.isNotBlank()) out["llm_api_key"] = prefs.llmApiKey
        out.putIfAbsent("llm_model", prefs.llmModel.ifBlank { "deepseek-chat" })
        return out
    }

    private fun hiddenFeaturesList(uid: String): List<String> {
        val raw = prefs.hiddenFeaturesOf(uid).ifBlank {
            db.metaDao().getValue("hidden_features:$uid").orEmpty()
        }
        if (raw.isBlank()) return emptyList()
        val hidden = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return ALL_FEATURES.filter { it in hidden }
    }

    private fun handleMeta(): LocalApiResponse = ok(
        mapOf(
            "users" to listOf(
                mapOf("uid" to "a", "name" to prefs.nameA),
                mapOf("uid" to "b", "name" to prefs.nameB)
            )
        )
    )

    private fun handleMe(): LocalApiResponse {
        val uid = prefs.myRole
        return ok(
            mapOf(
                "uid" to uid,
                "name" to prefs.nameOf(uid),
                "unread_count" to db.notificationDao().countUnread(uid),
                "hidden_features" to hiddenFeaturesList(uid)
            )
        )
    }

    private fun handleLocalSwitchRole(body: Map<String, Any?>): LocalApiResponse {
        val target = body["uid"]?.toString()
        if (target == "a" || target == "b") {
            prefs.myRole = target
        }
        val uid = prefs.myRole
        val today = SimpleDate.todayInZone().iso
        val week = buildWeekMap(today)
        return ok(
            mapOf(
                "ok" to true,
                "uid" to uid,
                "name" to prefs.nameOf(uid),
                "unread_count" to db.notificationDao().countUnread(uid),
                "hidden_features" to hiddenFeaturesList(uid),
                "week" to week
            )
        )
    }

    // ---------------------------------------------------------------- Week / Month / Events

    private fun buildWeekMap(anchorIso: String): Map<String, Any?> {
        val safeDate = SimpleDate.parse(anchorIso)?.iso ?: SimpleDate.todayInZone().iso
        val mon = SimpleDate.parse(safeDate)!!.isoWeekMonday()
        val startIso = mon.iso
        val endIso = mon.addDays(6).iso

        val events = db.eventDao().getAllActive().map { it.toDomain() }
        val overrides = db.eventOverrideDao().getAllActive().map { it.toDomain() }
        val anniversaries = db.anniversaryDao().getAllActive().map { it.toDomain() }

        val comments = db.commentDao().getActiveInDateRange(startIso, endIso)
        val globalCounts = mutableMapOf<Long, Int>()
        val dayCounts = mutableMapOf<String, MutableMap<Long, Int>>()
        for (c in comments) {
            if (c.date.isBlank()) {
                globalCounts[c.eventId] = (globalCounts[c.eventId] ?: 0) + 1
            } else {
                val m = dayCounts.getOrPut(c.date) { mutableMapOf() }
                m[c.eventId] = (m[c.eventId] ?: 0) + 1
            }
        }

        return EventEngine.buildWeekResponse(
            anchorIso = safeDate,
            currentUid = prefs.myRole,
            users = usersMap(),
            events = events,
            overrides = overrides,
            anniversaries = anniversaries,
            globalCommentCounts = globalCounts,
            dayCommentCounts = dayCounts,
            meta = metaMap(),
            unreadCount = db.notificationDao().countUnread(prefs.myRole)
        )
    }

    private fun handleWeek(query: Map<String, String>): LocalApiResponse {
        val d = query["date"].orEmpty().ifBlank { SimpleDate.todayInZone().iso }
        if (SimpleDate.parse(d) == null) return err(400, "日期格式无效")
        return ok(buildWeekMap(d))
    }

    private fun handleMonth(query: Map<String, String>): LocalApiResponse {
        val ym = query["month"].orEmpty().takeIf { SimpleDate.isValidYearMonth(it) }
            ?: SimpleDate.todayInZone().iso.substring(0, 7)
        val (first, last) = SimpleDate.monthBounds(ym)
        val diaries = db.diaryDao().getActiveInRange(first.iso, last.iso).map { entity ->
            val firstPhoto = db.diaryPhotoDao().getActiveByDiaryId(entity.id).firstOrNull()
            entity.toDomain(coverPhoto = firstPhoto?.fileName, photoCount = db.diaryPhotoDao().getActiveByDiaryId(entity.id).size)
        }
        val anniversaries = db.anniversaryDao().getAllActive().map { it.toDomain() }
        return ok(
            EventEngine.buildMonthResponse(
                ym = ym,
                users = usersMap(),
                diaries = diaries,
                anniversaries = anniversaries,
                unreadCount = db.notificationDao().countUnread(prefs.myRole)
            )
        )
    }

    private fun handleEventDetail(idStr: String, query: Map<String, String>): LocalApiResponse {
        val id = idStr.toLongOrNull() ?: return err(404, "日程不存在")
        val entity = db.eventDao().getById(id)?.takeIf { !it.deleted } ?: return err(404, "日程不存在")
        val reqDate = query["date"].orEmpty()
        val origDate = query["orig_date"].orEmpty()
        val comments = db.commentDao().getActiveForEvent(id, reqDate).map { c ->
            DomainComment(c.id, c.eventId, c.uid, prefs.nameOf(c.uid), c.text, c.created, c.date)
        }
        val overrides = db.eventOverrideDao().getActiveByEventId(id).map { it.toDomain() }
        return ok(
            EventEngine.buildEventDetailResponse(
                ev = entity.toDomain(),
                users = usersMap(),
                comments = comments,
                eventOverrides = overrides,
                reqDate = reqDate,
                origDate = origDate
            )
        )
    }

    private fun handleCreateEvent(body: Map<String, Any?>): LocalApiResponse {
        val (error, f) = EventEngine.validateEventPayload(body)
        if (error != null || f == null) return err(400, error ?: "参数无效")
        val now = System.currentTimeMillis()
        val entity = EventEntity(
            syncUuid = UUID.randomUUID().toString(),
            uid = f.uid,
            title = f.title,
            location = f.location,
            note = f.note,
            repeat = f.repeat,
            weekday = f.weekday,
            date = f.date,
            tstart = f.tstart,
            tend = f.tend,
            weekSpec = f.weekSpec,
            endDate = f.endDate,
            weekdays = f.weekdays,
            updatedAt = now,
            deleted = false
        )
        val id = db.eventDao().upsert(entity)
        val saved = entity.copy(id = id)
        syncEngine.enqueueChange("events", saved.syncUuid, now, false, gson.toJson(saved))
        ReminderScheduler.scheduleAll(context)
        return ok(mapOf("ok" to true, "id" to id))
    }

    private fun handleUpdateEvent(body: Map<String, Any?>): LocalApiResponse {
        val id = asLong(body["id"]) ?: return err(400, "缺少日程ID")
        val existing = db.eventDao().getById(id)?.takeIf { !it.deleted } ?: return err(404, "日程不存在")
        val (error, f) = EventEngine.validateEventPayload(body)
        if (error != null || f == null) return err(400, error ?: "参数无效")
        val now = System.currentTimeMillis()
        val updated = existing.copy(
            uid = f.uid,
            title = f.title,
            location = f.location,
            note = f.note,
            repeat = f.repeat,
            weekday = f.weekday,
            date = f.date,
            tstart = f.tstart,
            tend = f.tend,
            weekSpec = f.weekSpec,
            endDate = f.endDate,
            weekdays = f.weekdays,
            updatedAt = now
        )
        db.eventDao().upsert(updated)
        syncEngine.enqueueChange("events", updated.syncUuid, now, false, gson.toJson(updated))
        ReminderScheduler.scheduleAll(context)
        return ok(mapOf("ok" to true, "id" to id))
    }

    private fun handleDeleteEvent(body: Map<String, Any?>): LocalApiResponse {
        val id = asLong(body["id"]) ?: return err(400, "参数错误")
        val existing = db.eventDao().getById(id) ?: return ok(mapOf("ok" to true))
        val now = System.currentTimeMillis()
        db.inTx {
            db.eventDao().softDeleteById(id, now)
            db.eventOverrideDao().getActiveByEventId(id).forEach { ov ->
                db.eventOverrideDao().softDeleteById(ov.id, now)
                syncEngine.enqueueChange("event_overrides", ov.syncUuid, now, true, gson.toJson(ov.copy(deleted = true, updatedAt = now)))
            }
            db.commentDao().getAllActive().filter { it.eventId == id }.forEach { c ->
                db.commentDao().softDeleteById(c.id, now)
                syncEngine.enqueueChange("comments", c.syncUuid, now, true, gson.toJson(c.copy(deleted = true, updatedAt = now)))
            }
        }
        syncEngine.enqueueChange("events", existing.syncUuid, now, true, gson.toJson(existing.copy(deleted = true, updatedAt = now)))
        ReminderScheduler.scheduleAll(context)
        return ok(mapOf("ok" to true))
    }

    private fun handleSaveOverride(body: Map<String, Any?>): LocalApiResponse {
        val eid = asLong(body["id"]) ?: return err(400, "缺少日程ID")
        val ev = db.eventDao().getById(eid)?.takeIf { !it.deleted } ?: return err(404, "日程不存在")
        val (error, f) = EventEngine.validateOverridePayload(ev.toDomain(), body)
        if (error != null || f == null) return err(400, error ?: "参数无效")
        val now = System.currentTimeMillis()
        val existing = db.eventOverrideDao().getActiveByEventAndDate(eid, f.origDate)
        val saved = EventOverrideEntity(
            id = existing?.id ?: 0L,
            syncUuid = existing?.syncUuid ?: UUID.randomUUID().toString(),
            eventUuid = ev.syncUuid,
            eventId = eid,
            origDate = f.origDate,
            action = f.action,
            newDate = f.newDate,
            title = f.title,
            location = f.location,
            note = f.note,
            tstart = f.tstart,
            tend = f.tend,
            created = SimpleDate.nowDateTimeInZone(),
            updatedAt = now,
            deleted = false
        )
        val newId = db.eventOverrideDao().upsert(saved)
        val finalOv = saved.copy(id = newId)
        syncEngine.enqueueChange("event_overrides", finalOv.syncUuid, now, false, gson.toJson(finalOv))
        ReminderScheduler.scheduleAll(context)
        return ok(mapOf("ok" to true))
    }

    private fun handleDeleteOverride(body: Map<String, Any?>): LocalApiResponse {
        val eid = asLong(body["id"]) ?: return err(400, "缺少日程ID")
        val ev = db.eventDao().getById(eid)?.takeIf { !it.deleted } ?: return err(404, "日程不存在")
        val shown = body["date"]?.toString().orEmpty().trim()
        val orig = body["orig_date"]?.toString().orEmpty().trim()
        val allOv = db.eventOverrideDao().getActiveByEventId(eid)
        val matched = EventEngine.findOverrideForDate(allOv.map { it.toDomain() }, shown, orig)
            ?: return err(404, "这一天没有单独调整")
        val target = allOv.first { it.id == matched.id }
        val now = System.currentTimeMillis()
        db.eventOverrideDao().softDeleteById(target.id, now)
        syncEngine.enqueueChange("event_overrides", target.syncUuid, now, true, gson.toJson(target.copy(deleted = true, updatedAt = now)))
        return ok(mapOf("ok" to true, "restored_date" to target.origDate))
    }

    // ---------------------------------------------------------------- Comments

    private fun handleAddComment(body: Map<String, Any?>): LocalApiResponse {
        val eid = asLong(body["event_id"]) ?: return err(400, "参数错误")
        val text = body["text"]?.toString().orEmpty().trim().take(500)
        if (text.isEmpty()) return err(400, "留言不能为空")
        val ev = db.eventDao().getById(eid)?.takeIf { !it.deleted } ?: return err(404, "日程不存在")
        val nowStr = SimpleDate.nowDateTimeInZone().take(16)
        val cmtDate = body["date"]?.toString().orEmpty().trim().ifBlank { nowStr.take(10) }
        val now = System.currentTimeMillis()
        val uid = prefs.myRole
        val entity = CommentEntity(
            syncUuid = UUID.randomUUID().toString(),
            eventUuid = ev.syncUuid,
            eventId = eid,
            uid = uid,
            text = text,
            created = nowStr,
            date = cmtDate,
            updatedAt = now,
            deleted = false
        )
        val id = db.commentDao().upsert(entity)
        val saved = entity.copy(id = id)
        syncEngine.enqueueChange("comments", saved.syncUuid, now, false, gson.toJson(saved))
        return ok(
            mapOf(
                "ok" to true,
                "comment" to mapOf(
                    "id" to id,
                    "uid" to uid,
                    "name" to prefs.nameOf(uid),
                    "text" to text,
                    "created" to nowStr
                )
            )
        )
    }

    private fun handleDeleteComment(body: Map<String, Any?>): LocalApiResponse {
        val cid = asLong(body["id"]) ?: return err(400, "参数错误")
        val c = db.commentDao().getById(cid)?.takeIf { !it.deleted } ?: return err(404, "留言不存在")
        if (c.uid != prefs.myRole) return err(400, "只能删除自己的评论")
        val now = System.currentTimeMillis()
        db.commentDao().softDeleteById(cid, now)
        syncEngine.enqueueChange("comments", c.syncUuid, now, true, gson.toJson(c.copy(deleted = true, updatedAt = now)))
        return ok(mapOf("ok" to true))
    }

    // ---------------------------------------------------------------- Anniversaries

    private fun handleCreateAnniversary(body: Map<String, Any?>): LocalApiResponse {
        val title = body["title"]?.toString().orEmpty().trim().take(60)
        val date = body["date"]?.toString().orEmpty().trim()
        val targetType = body["target_type"]?.toString().orEmpty().trim().let {
            if (it in setOf("love", "birthday", "countdown")) it else "love"
        }
        if (title.isEmpty()) return err(400, "纪念日名称不能为空")
        if (SimpleDate.parse(date) == null) return err(400, "日期无效")
        val now = System.currentTimeMillis()
        val entity = AnniversaryEntity(
            syncUuid = UUID.randomUUID().toString(),
            title = title,
            date = date,
            targetType = targetType,
            updatedAt = now,
            deleted = false
        )
        val id = db.anniversaryDao().upsert(entity)
        val saved = entity.copy(id = id)
        syncEngine.enqueueChange("anniversaries", saved.syncUuid, now, false, gson.toJson(saved))
        ReminderScheduler.scheduleAll(context)
        return ok(mapOf("ok" to true, "id" to id))
    }

    private fun handleDeleteAnniversary(body: Map<String, Any?>): LocalApiResponse {
        val id = asLong(body["id"]) ?: return err(400, "参数错误")
        val existing = db.anniversaryDao().getById(id) ?: return ok(mapOf("ok" to true))
        val now = System.currentTimeMillis()
        db.anniversaryDao().softDeleteById(id, now)
        syncEngine.enqueueChange("anniversaries", existing.syncUuid, now, true, gson.toJson(existing.copy(deleted = true, updatedAt = now)))
        ReminderScheduler.scheduleAll(context)
        return ok(mapOf("ok" to true))
    }

    // ---------------------------------------------------------------- Diaries & Media

    private fun handleGetDiaries(query: Map<String, String>): LocalApiResponse {
        val dt = query["date"].orEmpty()
        if (SimpleDate.parse(dt) == null) return ok(mapOf("diaries" to emptyList<Any>()))
        val rows = db.diaryDao().getActiveInRange(dt, dt)
        val diariesOut = rows.map { d ->
            val photos = db.diaryPhotoDao().getActiveByDiaryId(d.id).map { p ->
                val pvExists = p.livePreview.isNotBlank() && mediaManager.resolveFile(p.livePreview) != null
                linkedMapOf(
                    "id" to p.id,
                    "diary_id" to p.diaryId,
                    "file_name" to p.fileName,
                    "sort_order" to p.sortOrder,
                    "live_video" to p.liveVideo,
                    "live_preview" to if (pvExists) p.livePreview else ""
                )
            }
            val cats = EventEngine.parseDiaryCategories(d.category, d.extraCategories)
            linkedMapOf(
                "id" to d.id,
                "date" to d.date,
                "title" to d.title,
                "location" to d.location,
                "mood" to d.mood,
                "weather" to d.weather,
                "content" to d.content,
                "author_uid" to d.authorUid,
                "author_name" to prefs.nameOf(d.authorUid),
                "created_at" to d.createdAt,
                "category" to d.category,
                "categories" to cats,
                "photos" to photos
            )
        }
        val annivs = db.anniversaryDao().getAllActive().map { it.toDomain() }
        val nodes = SpecialDaysEngine.calendarNodesInMonth(dt.substring(0, 7), annivs)[dt].orEmpty()
        return ok(mapOf("date" to dt, "diaries" to diariesOut, "nodes" to nodes))
    }

    private fun handleUploadDiaryMedia(bodyType: String, bodyPayload: String): LocalApiResponse {
        val rawBytes: ByteArray
        var offset: Int? = null
        val photoBytes: ByteArray
        val videoBytes: ByteArray

        if (bodyType == "base64") {
            rawBytes = Base64.decode(bodyPayload, Base64.DEFAULT)
            if (rawBytes.size < 8) return err(400, "手帐媒体数据无效")
            val buf = ByteBuffer.wrap(rawBytes)
            val photoLen = buf.int
            val embedOff = buf.int
            if (photoLen <= 0 || 8 + photoLen > rawBytes.size) return err(400, "手帐媒体长度无效")
            photoBytes = rawBytes.copyOfRange(8, 8 + photoLen)
            if (embedOff > 0 && embedOff < photoBytes.size) {
                offset = embedOff
                videoBytes = photoBytes.copyOfRange(embedOff, photoBytes.size)
            } else {
                videoBytes = rawBytes.copyOfRange(8 + photoLen, rawBytes.size)
            }
        } else {
            val d = parseJsonBody("text", bodyPayload)
            val imgStr = d["image"]?.toString().orEmpty()
            val vidStr = d["live_video"]?.toString().orEmpty()
            if (imgStr.isEmpty()) return err(400, "缺少照片数据")
            photoBytes = Base64.decode(imgStr.substringAfter(","), Base64.DEFAULT)
            videoBytes = if (vidStr.isNotEmpty()) Base64.decode(vidStr.substringAfter(","), Base64.DEFAULT) else ByteArray(0)
        }

        val token = UUID.randomUUID().toString().replace("-", "")
        File(stagedDir, "up_${token}.jpg").writeBytes(photoBytes)
        if (videoBytes.isNotEmpty()) {
            File(stagedDir, "up_${token}.mp4").writeBytes(videoBytes)
        }
        return ok(mapOf("upload_id" to token))
    }

    private fun commitStagedPhotos(diaryId: Long, diaryUuid: String, dt: String, uploadIds: List<String>, startSortOrder: Int) {
        val now = System.currentTimeMillis()
        uploadIds.take(18).forEachIndexed { idx, token ->
            val clean = token.replace(Regex("[^a-f0-9]"), "")
            val jpgFile = File(stagedDir, "up_${clean}.jpg")
            if (!jpgFile.isFile) return@forEachIndexed
            val baseName = "pic_${dt}_${now}_${clean.take(8)}"
            val savedPhoto = mediaManager.compressAndSaveImageBytes(jpgFile.readBytes(), baseName)
            jpgFile.delete()

            var liveVideo = ""
            var livePreview = ""
            val mp4File = File(stagedDir, "up_${clean}.mp4")
            if (mp4File.isFile) {
                val savedVid = mediaManager.saveVideoBytes(mp4File.readBytes(), "live_${dt}_${now}_${clean.take(8)}")
                liveVideo = savedVid.videoName
                livePreview = savedVid.previewName
                mp4File.delete()
                mediaManager.enqueueUpload(liveVideo)
                if (livePreview.isNotBlank()) mediaManager.enqueueUpload(livePreview)
            }

            mediaManager.enqueueUpload(savedPhoto.fileName)
            mediaManager.enqueueUpload(savedPhoto.thumbName)

            val entity = DiaryPhotoEntity(
                syncUuid = UUID.randomUUID().toString(),
                diaryUuid = diaryUuid,
                diaryId = diaryId,
                fileName = savedPhoto.fileName,
                thumbName = savedPhoto.thumbName,
                liveVideo = liveVideo,
                livePreview = livePreview,
                sortOrder = startSortOrder + idx,
                remoteUploaded = false,
                updatedAt = now,
                deleted = false
            )
            val pid = db.diaryPhotoDao().upsert(entity)
            syncEngine.enqueueChange("diary_photos", entity.syncUuid, now, false, gson.toJson(entity.copy(id = pid)))
        }
    }

    private fun handleCreateDiary(body: Map<String, Any?>): LocalApiResponse {
        val title = body["title"]?.toString().orEmpty().trim().take(80)
        val dt = body["date"]?.toString().orEmpty().trim()
        if (title.isEmpty()) return err(400, "游玩主题/标题不能为空")
        if (SimpleDate.parse(dt) == null) return err(400, "日期无效")
        val cats = extractCategories(body)
        val now = System.currentTimeMillis()
        val entity = DiaryEntity(
            syncUuid = UUID.randomUUID().toString(),
            date = dt,
            title = title,
            location = body["location"]?.toString().orEmpty().trim().take(100),
            mood = body["mood"]?.toString().orEmpty().trim().take(30),
            weather = body["weather"]?.toString().orEmpty().trim().take(30),
            content = body["content"]?.toString().orEmpty().trim().take(4000),
            authorUid = prefs.myRole,
            createdAt = SimpleDate.nowDateTimeInZone(),
            category = cats.firstOrNull().orEmpty(),
            extraCategories = gson.toJson(cats.drop(1)),
            updatedAt = now,
            deleted = false
        )
        val id = db.diaryDao().upsert(entity)
        val saved = entity.copy(id = id)
        syncEngine.enqueueChange("diaries", saved.syncUuid, now, false, gson.toJson(saved))

        val uploadIds = (body["upload_ids"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        if (uploadIds.isNotEmpty()) {
            commitStagedPhotos(id, saved.syncUuid, dt, uploadIds, 0)
        }
        return ok(mapOf("ok" to true, "id" to id))
    }

    private fun handleUpdateDiary(body: Map<String, Any?>): LocalApiResponse {
        val id = asLong(body["id"]) ?: return err(400, "缺少手帐ID")
        val existing = db.diaryDao().getById(id)?.takeIf { !it.deleted } ?: return err(404, "手帐不存在")
        val title = body["title"]?.toString().orEmpty().trim().take(80).ifEmpty { existing.title }
        val dt = body["date"]?.toString().orEmpty().trim().takeIf { SimpleDate.parse(it) != null } ?: existing.date
        val cats = if (body.containsKey("categories") || body.containsKey("category")) extractCategories(body)
        else EventEngine.parseDiaryCategories(existing.category, existing.extraCategories)
        val now = System.currentTimeMillis()
        val updated = existing.copy(
            date = dt,
            title = title,
            location = body["location"]?.toString()?.trim()?.take(100) ?: existing.location,
            mood = body["mood"]?.toString()?.trim()?.take(30) ?: existing.mood,
            weather = body["weather"]?.toString()?.trim()?.take(30) ?: existing.weather,
            content = body["content"]?.toString()?.trim()?.take(4000) ?: existing.content,
            category = cats.firstOrNull().orEmpty(),
            extraCategories = gson.toJson(cats.drop(1)),
            updatedAt = now
        )
        db.diaryDao().upsert(updated)
        syncEngine.enqueueChange("diaries", updated.syncUuid, now, false, gson.toJson(updated))

        val removePhotoIds = (body["remove_photo_ids"] as? List<*>)?.mapNotNull { asLong(it) }?.toSet().orEmpty()
        if (removePhotoIds.isNotEmpty()) {
            db.diaryPhotoDao().getActiveByDiaryId(id).filter { it.id in removePhotoIds }.forEach { p ->
                db.diaryPhotoDao().softDeleteById(p.id, now)
                syncEngine.enqueueChange("diary_photos", p.syncUuid, now, true, gson.toJson(p.copy(deleted = true, updatedAt = now)))
                listOf(p.fileName, p.thumbName, p.liveVideo, p.livePreview).filter { it.isNotBlank() }.forEach {
                    mediaManager.enqueueDelete(it)
                }
            }
        }
        val uploadIds = (body["upload_ids"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
        if (uploadIds.isNotEmpty()) {
            val nextOrder = (db.diaryPhotoDao().getActiveByDiaryId(id).maxOfOrNull { it.sortOrder } ?: -1) + 1
            commitStagedPhotos(id, updated.syncUuid, dt, uploadIds, nextOrder)
        }
        return ok(mapOf("ok" to true, "id" to id))
    }

    private fun handleDeleteDiary(body: Map<String, Any?>): LocalApiResponse {
        val id = asLong(body["id"]) ?: return err(400, "参数错误")
        val existing = db.diaryDao().getById(id) ?: return ok(mapOf("ok" to true))
        val now = System.currentTimeMillis()
        db.diaryPhotoDao().getActiveByDiaryId(id).forEach { p ->
            db.diaryPhotoDao().softDeleteById(p.id, now)
            syncEngine.enqueueChange("diary_photos", p.syncUuid, now, true, gson.toJson(p.copy(deleted = true, updatedAt = now)))
            listOf(p.fileName, p.thumbName, p.liveVideo, p.livePreview).filter { it.isNotBlank() }.forEach {
                mediaManager.enqueueDelete(it)
            }
        }
        db.diaryDao().softDeleteById(id, now)
        syncEngine.enqueueChange("diaries", existing.syncUuid, now, true, gson.toJson(existing.copy(deleted = true, updatedAt = now)))
        return ok(mapOf("ok" to true))
    }

    // ---------------------------------------------------------------- Wishes

    private fun handleListWishes(): LocalApiResponse {
        val wishes = db.wishDao().getAllActive().map { w ->
            linkedMapOf(
                "id" to w.id,
                "creator_uid" to w.creatorUid,
                "creator_name" to prefs.nameOf(w.creatorUid),
                "title" to w.title,
                "category" to w.category,
                "priority" to w.priority,
                "note" to w.note,
                "is_done" to if (w.isDone) 1 else 0,
                "done_at" to w.doneAt,
                "created_at" to w.createdAt
            )
        }
        val done = wishes.count { it["is_done"] == 1 }
        return ok(mapOf("ok" to true, "wishes" to wishes, "stats" to mapOf("total" to wishes.size, "done" to done, "pending" to (wishes.size - done))))
    }

    private fun handleCreateWish(body: Map<String, Any?>): LocalApiResponse {
        val title = body["title"]?.toString().orEmpty().trim().take(100)
        if (title.isEmpty()) return err(400, "心愿内容不能为空")
        val cat = body["category"]?.toString().orEmpty().let { if (it in WISH_CATS) it else "life" }
        val priority = if (isTruthy(body["priority"])) 1 else 0
        val creator = body["creator_uid"]?.toString().takeIf { it == "a" || it == "b" } ?: prefs.myRole
        val now = System.currentTimeMillis()
        val entity = WishEntity(
            syncUuid = UUID.randomUUID().toString(),
            creatorUid = creator,
            title = title,
            category = cat,
            priority = priority,
            note = body["note"]?.toString().orEmpty().trim().take(500),
            isDone = false,
            doneAt = "",
            createdAt = SimpleDate.nowDateTimeInZone().take(16),
            updatedAt = now,
            deleted = false
        )
        val id = db.wishDao().upsert(entity)
        syncEngine.enqueueChange("wishes", entity.syncUuid, now, false, gson.toJson(entity.copy(id = id)))
        return ok(mapOf("ok" to true, "id" to id))
    }

    private fun handleToggleWish(body: Map<String, Any?>): LocalApiResponse {
        val id = asLong(body["id"]) ?: return err(400, "参数错误")
        val w = db.wishDao().getById(id)?.takeIf { !it.deleted } ?: return err(404, "心愿不存在")
        val newDone = !w.isDone
        val doneAt = if (newDone) SimpleDate.nowDateTimeInZone().take(16) else ""
        val now = System.currentTimeMillis()
        val updated = w.copy(isDone = newDone, doneAt = doneAt, updatedAt = now)
        db.wishDao().upsert(updated)
        syncEngine.enqueueChange("wishes", updated.syncUuid, now, false, gson.toJson(updated))
        return ok(mapOf("ok" to true, "is_done" to if (newDone) 1 else 0, "done_at" to doneAt))
    }

    private fun handleUpdateWish(body: Map<String, Any?>): LocalApiResponse {
        val id = asLong(body["id"]) ?: return err(400, "参数错误")
        val w = db.wishDao().getById(id)?.takeIf { !it.deleted } ?: return err(404, "心愿不存在")
        val title = body["title"]?.toString().orEmpty().trim().take(100)
        if (title.isEmpty()) return err(400, "心愿内容不能为空")
        val cat = body["category"]?.toString().orEmpty().let { if (it in WISH_CATS) it else "life" }
        val now = System.currentTimeMillis()
        val updated = w.copy(
            title = title,
            category = cat,
            priority = if (isTruthy(body["priority"])) 1 else 0,
            note = body["note"]?.toString().orEmpty().trim().take(500),
            updatedAt = now
        )
        db.wishDao().upsert(updated)
        syncEngine.enqueueChange("wishes", updated.syncUuid, now, false, gson.toJson(updated))
        return ok(mapOf("ok" to true))
    }

    private fun handleDeleteWish(body: Map<String, Any?>): LocalApiResponse {
        val id = asLong(body["id"]) ?: return err(400, "参数错误")
        val w = db.wishDao().getById(id) ?: return ok(mapOf("ok" to true))
        val now = System.currentTimeMillis()
        db.wishDao().softDeleteById(id, now)
        syncEngine.enqueueChange("wishes", w.syncUuid, now, true, gson.toJson(w.copy(deleted = true, updatedAt = now)))
        return ok(mapOf("ok" to true))
    }

    // ---------------------------------------------------------------- Trips

    private fun tripStatus(start: String, end: String, today: String): String = when {
        end.isNotEmpty() && end < today -> "done"
        start.isNotEmpty() && start > today -> "upcoming"
        start.isEmpty() && end.isEmpty() -> "upcoming"
        else -> "ongoing"
    }

    private fun computePackingState(qa: String, qb: String, pa: Boolean, pb: Boolean, fallback: Boolean): Triple<Boolean, Boolean, Boolean> {
        val a = qa.isNotEmpty() && pa
        val b = qb.isNotEmpty() && pb
        val packed = if (qa.isNotEmpty() || qb.isNotEmpty()) {
            (qa.isEmpty() || a) && (qb.isEmpty() || b)
        } else fallback
        return Triple(a, b, packed)
    }

    private fun handleListTrips(): LocalApiResponse {
        val today = SimpleDate.todayInZone().iso
        val rows = db.tripDao().getAllActive().map { t ->
            val items = db.tripItemDao().getActiveByTripId(t.id)
            linkedMapOf(
                "id" to t.id,
                "title" to t.title,
                "destination" to t.destination,
                "start_date" to t.startDate,
                "end_date" to t.endDate,
                "created_by" to t.createdBy,
                "creator_name" to prefs.nameOf(t.createdBy),
                "created_at" to t.createdAt,
                "total" to items.size,
                "packed" to items.count { it.isPacked },
                "status" to tripStatus(t.startDate, t.endDate, today)
            )
        }
        return ok(mapOf("ok" to true, "trips" to rows, "categories" to TRIP_CATEGORIES))
    }

    private fun handleTripDetail(query: Map<String, String>): LocalApiResponse {
        val tid = query["id"]?.toLongOrNull() ?: return err(404, "旅行不存在")
        val t = db.tripDao().getById(tid)?.takeIf { !it.deleted } ?: return err(404, "旅行不存在")
        val today = SimpleDate.todayInZone().iso
        val items = db.tripItemDao().getActiveByTripId(tid).sortedWith(
            compareBy({ TRIP_CAT_KEYS.indexOf(it.category).let { idx -> if (idx >= 0) idx else 99 } }, { it.sortOrder }, { it.id })
        ).map { i ->
            linkedMapOf(
                "id" to i.id, "trip_id" to i.tripId, "category" to i.category, "name" to i.name,
                "qty" to i.qty, "note" to i.note, "is_packed" to if (i.isPacked) 1 else 0,
                "sort_order" to i.sortOrder, "qty_a" to i.qtyA, "qty_b" to i.qtyB,
                "packed_a" to if (i.packedA) 1 else 0, "packed_b" to if (i.packedB) 1 else 0
            )
        }
        return ok(
            mapOf(
                "ok" to true,
                "categories" to TRIP_CATEGORIES,
                "trip" to linkedMapOf(
                    "id" to t.id, "title" to t.title, "destination" to t.destination,
                    "start_date" to t.startDate, "end_date" to t.endDate,
                    "created_by" to t.createdBy, "creator_name" to prefs.nameOf(t.createdBy),
                    "created_at" to t.createdAt, "status" to tripStatus(t.startDate, t.endDate, today)
                ),
                "items" to items,
                "stats" to mapOf("total" to items.size, "packed" to items.count { it["is_packed"] == 1 })
            )
        )
    }

    private fun handleMutateTrips(body: Map<String, Any?>): LocalApiResponse {
        val action = body["action"]?.toString().orEmpty().trim()
        val now = System.currentTimeMillis()
        val nowStr = SimpleDate.nowDateTimeInZone()

        return when (action) {
            "create", "update" -> {
                val dest = body["destination"]?.toString().orEmpty().trim().take(40)
                val title = body["title"]?.toString().orEmpty().trim().take(40).ifEmpty { dest }
                if (title.isEmpty()) return err(400, "先写上要去哪儿")
                val start = body["start_date"]?.toString().orEmpty().trim()
                val end = body["end_date"]?.toString().orEmpty().trim()
                if (start.isNotEmpty() && end.isNotEmpty() && end < start) return err(400, "返程日期不能早于出发日期")
                if (action == "update") {
                    val tid = asLong(body["id"]) ?: return err(404, "旅行不存在")
                    val t = db.tripDao().getById(tid)?.takeIf { !it.deleted } ?: return err(404, "旅行不存在")
                    val updated = t.copy(title = title, destination = dest, startDate = start, endDate = end, updatedAt = now)
                    db.tripDao().upsert(updated)
                    syncEngine.enqueueChange("trips", updated.syncUuid, now, false, gson.toJson(updated))
                    ok(mapOf("ok" to true, "id" to tid))
                } else {
                    val t = TripEntity(
                        syncUuid = UUID.randomUUID().toString(), title = title, destination = dest,
                        startDate = start, endDate = end, createdBy = prefs.myRole, createdAt = nowStr, updatedAt = now
                    )
                    val tid = db.tripDao().upsert(t)
                    syncEngine.enqueueChange("trips", t.syncUuid, now, false, gson.toJson(t.copy(id = tid)))
                    if (body["use_template"] != false && body["use_template"] != 0) {
                        TRIP_TEMPLATE.forEachIndexed { idx, (cat, name, qa, qb) ->
                            val it = TripItemEntity(
                                syncUuid = UUID.randomUUID().toString(), tripUuid = t.syncUuid, tripId = tid,
                                category = cat, name = name, qtyA = qa, qtyB = qb, sortOrder = idx + 1, updatedAt = now
                            )
                            val iid = db.tripItemDao().upsert(it)
                            syncEngine.enqueueChange("trip_items", it.syncUuid, now, false, gson.toJson(it.copy(id = iid)))
                        }
                    }
                    ok(mapOf("ok" to true, "id" to tid))
                }
            }
            "delete" -> {
                val tid = asLong(body["id"]) ?: return err(404, "旅行不存在")
                val t = db.tripDao().getById(tid) ?: return ok(mapOf("ok" to true))
                db.tripItemDao().getActiveByTripId(tid).forEach { it ->
                    db.tripItemDao().softDeleteById(it.id, now)
                    syncEngine.enqueueChange("trip_items", it.syncUuid, now, true, gson.toJson(it.copy(deleted = true, updatedAt = now)))
                }
                db.tripDao().softDeleteById(tid, now)
                syncEngine.enqueueChange("trips", t.syncUuid, now, true, gson.toJson(t.copy(deleted = true, updatedAt = now)))
                ok(mapOf("ok" to true))
            }
            "item_add" -> {
                val tid = asLong(body["trip_id"]) ?: return err(404, "旅行不存在")
                val t = db.tripDao().getById(tid)?.takeIf { !it.deleted } ?: return err(404, "旅行不存在")
                val name = body["name"]?.toString().orEmpty().trim().take(40)
                if (name.isEmpty()) return err(400, "物品名称不能为空")
                val cat = body["category"]?.toString().orEmpty().let { if (it in TRIP_CAT_KEYS) it else "other" }
                val qa = body["qty_a"]?.toString().orEmpty().trim().take(10)
                val qb = body["qty_b"]?.toString().orEmpty().trim().take(10)
                val nextOrder = db.tripItemDao().maxSortOrder(tid, cat) + 1
                val it = TripItemEntity(
                    syncUuid = UUID.randomUUID().toString(), tripUuid = t.syncUuid, tripId = tid,
                    category = cat, name = name, qtyA = qa, qtyB = qb, sortOrder = nextOrder, updatedAt = now
                )
                val iid = db.tripItemDao().upsert(it)
                syncEngine.enqueueChange("trip_items", it.syncUuid, now, false, gson.toJson(it.copy(id = iid)))
                ok(mapOf("ok" to true, "id" to iid))
            }
            "item_toggle" -> {
                val iid = asLong(body["id"]) ?: return err(404, "物品不存在")
                val item = db.tripItemDao().getById(iid)?.takeIf { !it.deleted } ?: return err(404, "物品不存在")
                val side = body["side"]?.toString() ?: "all"
                val cur = when (side) { "a" -> item.packedA; "b" -> item.packedB; else -> item.isPacked }
                val want = if (body.containsKey("packed")) isTruthy(body["packed"]) else !cur
                val (pa, pb, packed) = computePackingState(
                    item.qtyA, item.qtyB,
                    if (side == "all" || side == "a") want else item.packedA,
                    if (side == "all" || side == "b") want else item.packedB,
                    want
                )
                val updated = item.copy(packedA = pa, packedB = pb, isPacked = packed, updatedAt = now)
                db.tripItemDao().upsert(updated)
                syncEngine.enqueueChange("trip_items", updated.syncUuid, now, false, gson.toJson(updated))
                ok(mapOf("ok" to true, "packed_a" to if (pa) 1 else 0, "packed_b" to if (pb) 1 else 0, "is_packed" to if (packed) 1 else 0))
            }
            "item_update" -> {
                val iid = asLong(body["id"]) ?: return err(404, "物品不存在")
                val item = db.tripItemDao().getById(iid)?.takeIf { !it.deleted } ?: return err(404, "物品不存在")
                val name = body["name"]?.toString()?.trim()?.take(40)?.ifEmpty { item.name } ?: item.name
                val cat = body["category"]?.toString()?.let { if (it in TRIP_CAT_KEYS) it else item.category } ?: item.category
                val qa = if (body.containsKey("qty_a")) body["qty_a"]?.toString().orEmpty().trim().take(10) else item.qtyA
                val qb = if (body.containsKey("qty_b")) body["qty_b"]?.toString().orEmpty().trim().take(10) else item.qtyB
                val (pa, pb, packed) = computePackingState(qa, qb, item.packedA, item.packedB, item.isPacked)
                val updated = item.copy(name = name, category = cat, qtyA = qa, qtyB = qb, packedA = pa, packedB = pb, isPacked = packed, updatedAt = now)
                db.tripItemDao().upsert(updated)
                syncEngine.enqueueChange("trip_items", updated.syncUuid, now, false, gson.toJson(updated))
                ok(mapOf("ok" to true))
            }
            "item_delete" -> {
                val iid = asLong(body["id"]) ?: return err(404, "物品不存在")
                val item = db.tripItemDao().getById(iid) ?: return ok(mapOf("ok" to true))
                db.tripItemDao().softDeleteById(iid, now)
                syncEngine.enqueueChange("trip_items", item.syncUuid, now, true, gson.toJson(item.copy(deleted = true, updatedAt = now)))
                ok(mapOf("ok" to true))
            }
            "copy_last" -> {
                val tid = asLong(body["id"]) ?: return err(404, "旅行不存在")
                val target = db.tripDao().getById(tid)?.takeIf { !it.deleted } ?: return err(404, "旅行不存在")
                val prev = db.tripDao().getAllActive().firstOrNull { it.id != tid && db.tripItemDao().getActiveByTripId(it.id).isNotEmpty() }
                    ?: return err(400, "还没有可复制的上一份清单")
                val existingKeys = db.tripItemDao().getActiveByTripId(tid).map { it.category to it.name }.toSet()
                var copied = 0
                db.tripItemDao().getActiveByTripId(prev.id).forEach { it ->
                    if ((it.category to it.name) in existingKeys) return@forEach
                    val ni = TripItemEntity(
                        syncUuid = UUID.randomUUID().toString(), tripUuid = target.syncUuid, tripId = tid,
                        category = it.category, name = it.name, qtyA = it.qtyA, qtyB = it.qtyB,
                        sortOrder = db.tripItemDao().maxSortOrder(tid, it.category) + 1, updatedAt = now
                    )
                    val iid = db.tripItemDao().upsert(ni)
                    syncEngine.enqueueChange("trip_items", ni.syncUuid, now, false, gson.toJson(ni.copy(id = iid)))
                    copied++
                }
                ok(mapOf("ok" to true, "copied" to copied))
            }
            else -> err(400, "未知操作")
        }
    }

    // ---------------------------------------------------------------- Messages

    private fun handleListMessages(): LocalApiResponse {
        val uid = prefs.myRole
        val rows = db.notificationDao().getActiveForUser(uid, 100).map { n ->
            linkedMapOf(
                "id" to n.id, "title" to n.title, "content" to n.content,
                "target_action" to n.targetAction, "is_read" to if (n.isRead) 1 else 0,
                "created_at" to n.createdAt
            )
        }
        return ok(mapOf("ok" to true, "unread_count" to db.notificationDao().countUnread(uid), "messages" to rows))
    }

    private fun handleMarkMessagesRead(body: Map<String, Any?>): LocalApiResponse {
        val uid = prefs.myRole
        val now = System.currentTimeMillis()
        if (isTruthy(body["all"])) {
            db.notificationDao().markAllRead(uid, now)
        } else {
            asLong(body["id"])?.let { db.notificationDao().markRead(it, now) }
        }
        return ok(mapOf("ok" to true, "unread_count" to db.notificationDao().countUnread(uid)))
    }

    private fun handleDeleteMessages(body: Map<String, Any?>): LocalApiResponse {
        val uid = prefs.myRole
        val now = System.currentTimeMillis()
        when {
            isTruthy(body["clear_read"]) -> db.notificationDao().getActiveForUser(uid, 500).filter { it.isRead }.forEach { db.notificationDao().softDeleteById(it.id, now) }
            isTruthy(body["all"]) -> db.notificationDao().getActiveForUser(uid, 500).forEach { db.notificationDao().softDeleteById(it.id, now) }
            else -> asLong(body["id"])?.let { db.notificationDao().softDeleteById(it, now) }
        }
        return ok(mapOf("ok" to true, "unread_count" to db.notificationDao().countUnread(uid)))
    }

    private fun handleTestNotification(): LocalApiResponse {
        NotificationHelper.showNotification(
            context,
            NotificationHelper.CHANNEL_EVENTS,
            (System.currentTimeMillis() % 100000).toInt(),
            "🐾 线条小狗本机通知测试",
            "汪！本地通知权限已打通，提醒与同步动态都能及时收到 🐾",
            "view:settings"
        )
        return ok(mapOf("ok" to true))
    }

    // ---------------------------------------------------------------- Settings & Export

    private fun handleGetSettings(): LocalApiResponse {
        val uid = prefs.myRole
        val users = linkedMapOf(
            "a" to mapOf("uid" to "a", "name" to prefs.nameA, "week1" to prefs.week1, "wx_configured" to false),
            "b" to mapOf("uid" to "b", "name" to prefs.nameB, "week1" to prefs.week1, "wx_configured" to false)
        )
        val settings = linkedMapOf<String, Any>(
            "window_start" to SimpleDate.formatHHMM(prefs.windowStart),
            "window_end" to SimpleDate.formatHHMM(prefs.windowEnd),
            "min_gap" to prefs.minGap,
            "llm_api_base" to prefs.llmApiBase,
            "llm_model" to prefs.llmModel,
            "llm_key_configured" to prefs.llmApiKey.isNotBlank()
        )
        return ok(
            mapOf(
                "ok" to true,
                "is_admin" to true,
                "users" to users,
                "settings" to settings,
                "hidden_features" to hiddenFeaturesList(uid)
            )
        )
    }

    private fun handleSaveSettings(body: Map<String, Any?>): LocalApiResponse {
        val scope = body["scope"]?.toString().orEmpty()
        val now = System.currentTimeMillis()
        when (scope) {
            "profile" -> {
                val a = body["name_a"]?.toString().orEmpty().trim().take(30)
                val b = body["name_b"]?.toString().orEmpty().trim().take(30)
                if (a.isEmpty() || b.isEmpty()) return err(400, "请填写昵称")
                prefs.nameA = a
                prefs.nameB = b
                syncMeta("name_a", a, now)
                syncMeta("name_b", b, now)
            }
            "schedule" -> {
                val w1 = body["week1_a"]?.toString().orEmpty().trim().ifEmpty { body["week1_b"]?.toString().orEmpty().trim() }
                if (w1.isNotEmpty()) {
                    val d = SimpleDate.parse(w1) ?: return err(400, "校历日期无效")
                    if (d.weekday != 0) return err(400, "第 1 周开始日期请选择周一")
                    prefs.week1 = w1
                    syncMeta("week1", w1, now)
                }
                val ws = SimpleDate.parseHHMMOrNull(body["window_start"]?.toString().orEmpty()) ?: return err(400, "开始时间无效")
                val we = SimpleDate.parseHHMMOrNull(body["window_end"]?.toString().orEmpty()) ?: return err(400, "结束时间无效")
                if (ws >= we) return err(400, "统计结束时间必须晚于开始时间")
                val gap = asLong(body["min_gap"])?.toInt() ?: 20
                prefs.windowStart = ws
                prefs.windowEnd = we
                prefs.minGap = gap.coerceIn(5, 180)
                syncMeta("window_start", SimpleDate.formatHHMM(ws), now)
                syncMeta("window_end", SimpleDate.formatHHMM(we), now)
                syncMeta("min_gap", prefs.minGap.toString(), now)
            }
            "ai" -> {
                val base = body["llm_api_base"]?.toString().orEmpty().trim().take(200)
                val model = body["llm_model"]?.toString().orEmpty().trim().take(60).ifEmpty { "deepseek-chat" }
                val key = body["llm_api_key"]?.toString().orEmpty().trim().take(200)
                val clear = isTruthy(body["clear_llm_key"])
                prefs.llmApiBase = base
                prefs.llmModel = model
                if (clear) prefs.llmApiKey = "" else if (key.isNotEmpty()) prefs.llmApiKey = key
                db.summaryCacheDao().clearAll()
            }
            "features" -> {
                val audience = body["audience"]?.toString().orEmpty()
                val feature = body["feature"]?.toString().orEmpty()
                val visible = isTruthy(body["visible"])
                val affected = if (feature == "all") ALL_FEATURES.toSet() else setOf(feature)
                val targets = if (audience == "both") listOf("a", "b") else listOf(prefs.myRole)
                targets.forEach { t ->
                    val current = hiddenFeaturesList(t).toMutableSet()
                    if (visible) current.removeAll(affected) else current.addAll(affected)
                    val joined = ALL_FEATURES.filter { it in current }.joinToString(",")
                    prefs.setHiddenFeaturesOf(t, joined)
                    db.metaDao().put(MetaEntity("hidden_features:$t", joined))
                }
                return ok(mapOf("ok" to true, "scope" to scope, "hidden_features" to hiddenFeaturesList(prefs.myRole)))
            }
            "notifications" -> {
                val token = body["wx_token"]?.toString().orEmpty().trim()
                if (isTruthy(body["clear_wx"])) prefs.pushToken = ""
                else if (token.isNotEmpty()) prefs.pushToken = token
            }
        }
        return ok(mapOf("ok" to true, "scope" to scope))
    }

    private fun syncMeta(key: String, value: String, now: Long) {
        val m = MetaEntity(key, value)
        db.metaDao().put(m)
        syncEngine.enqueueChange("meta", key, now, false, gson.toJson(m))
    }

    private fun handleExportJson(): LocalApiResponse {
        val data = linkedMapOf(
            "exported_at" to SimpleDate.nowDateTimeInZone(),
            "events" to db.eventDao().getAllActive(),
            "event_overrides" to db.eventOverrideDao().getAllActive(),
            "comments" to db.commentDao().getAllActive(),
            "anniversaries" to db.anniversaryDao().getAllActive(),
            "diaries" to db.diaryDao().getAllActive(),
            "wishes" to db.wishDao().getAllActive(),
            "trips" to db.tripDao().getAllActive(),
            "trip_items" to db.tripItemDao().getAllActive()
        )
        return ok(data)
    }

    // ---------------------------------------------------------------- Monthly Summary

    private fun handleSummary(query: Map<String, String>): LocalApiResponse {
        val today = SimpleDate.todayInZone()
        val ym = query["month"]?.takeIf { SimpleDate.isValidYearMonth(it) } ?: SummaryEngine.defaultSummaryMonth(today)
        val force = query["refresh"] == "1"
        val cacheKey = "month:$ym"
        val cached = if (!force) db.summaryCacheDao().get(cacheKey)?.summaryJson else null

        val (first, last) = SimpleDate.monthBounds(ym)
        val diaries = db.diaryDao().getActiveInRange(first.iso, last.iso)
        val photoCount = diaries.sumOf { db.diaryPhotoDao().getActiveByDiaryId(it.id).size }
        val comments = db.commentDao().getActiveInDateRange(first.iso, last.iso).map {
            DomainComment(it.id, it.eventId, it.uid, prefs.nameOf(it.uid), it.text, it.created, it.date)
        }
        val doneWishes = db.wishDao().getDoneByMonthPrefix("$ym%").map {
            DomainWish(it.id, it.title, if (it.isDone) 1 else 0, it.doneAt)
        }
        val earliest = db.diaryDao().getEarliestDate()?.take(7) ?: ym
        val nav = SummaryEngine.buildMonthNav(ym, earliest, today.iso.take(7))

        if (!cached.isNullOrBlank()) {
            val core: Map<String, Any?> = gson.fromJson(cached, mapType)
            return ok(SummaryEngine.buildSummaryResponse(core, nav, false))
        }

        val facts = SummaryEngine.buildMonthFacts(
            ym = ym,
            users = usersMap(),
            events = db.eventDao().getAllActive().map { it.toDomain() },
            overrides = db.eventOverrideDao().getAllActive().map { it.toDomain() },
            diariesInMonth = diaries.map { it.toDomain(null, 0) },
            photoCountInMonth = photoCount,
            commentsInMonth = comments,
            doneWishesInMonth = doneWishes,
            anniversaries = db.anniversaryDao().getAllActive().map { it.toDomain() },
            meta = metaMap()
        )
        val aiText = if (prefs.llmApiBase.isNotBlank() && prefs.llmApiKey.isNotBlank()) {
            SummaryEngine.callLlmApi(
                prefs.llmApiBase, prefs.llmApiKey, prefs.llmModel,
                SummaryEngine.SUMMARY_SYSTEM_PROMPT,
                SummaryEngine.buildMonthUserPrompt(facts),
                timeoutMs = 30_000
            )
        } else null
        val core = SummaryEngine.buildSummaryCore(facts, aiContent = aiText)
        db.summaryCacheDao().put(SummaryCacheEntity(cacheKey, gson.toJson(core), System.currentTimeMillis()))
        return ok(SummaryEngine.buildSummaryResponse(core, nav, false))
    }

    // ---------------------------------------------------------------- Cycle v2

    private fun handleCycle2Get(query: Map<String, String>): LocalApiResponse {
        val today = SimpleDate.todayInZone()
        val ym = query["month"]?.takeIf { SimpleDate.isValidYearMonth(it) } ?: today.iso.take(7)
        val caller = prefs.myRole
        val periods = db.cycle2PeriodDao().getAllActive().map { CyclePeriod(it.id, it.uid, it.startDate, it.endDate, "") }
        val bbt = db.cycle2BbtDao().getAllActive().map { CycleBbt(it.date, it.tempC) }
        val notes = db.cycle2DayNoteDao().getAllActive().map { it.toDomain() }
        val ownerSettings = getCycleSettings("a")
        val callerSettings = getCycleSettings(caller)
        val defaultCollab = CycleCollabConfig(uid = "a", shareDetails = 1, allowProxy = 1, allowNotifications = 1, allowNoticeDetails = 1)
        val defaultPrefs = CyclePreferences(uid = caller, role = "recorder", enabled = 1)
        val proposals = db.cycle2ProposalDao().getAllActive().map {
            CycleProposal(it.id, it.uid, it.authorUid, it.periodId, it.baseVersion, it.startDate, it.endDate, it.status, it.createdAt)
        }
        val sources = db.cycle2RecordSourceDao().getAllActive().associate {
            it.periodId to CycleRecordSource(it.periodId, it.uid, it.authorUid, it.confirmedBy, null)
        }
        val payload = Cycle2Engine.buildCycle2Response(
            callerUid = caller,
            month = ym,
            today = today,
            ownerUid = "a",
            ownerPeriods = periods,
            ownerBbt = bbt,
            ownerNotes = notes,
            ownerSettings = ownerSettings,
            ownerCollab = defaultCollab,
            callerSettings = callerSettings,
            callerCollab = defaultCollab,
            callerPreferences = defaultPrefs,
            proposals = proposals,
            sourcesByPeriodId = sources
        )
        return ok(payload)
    }

    private fun handleCycle2Export(): LocalApiResponse {
        return ok(
            mapOf(
                "ok" to true,
                "periods" to db.cycle2PeriodDao().getAllActive(),
                "notes" to db.cycle2DayNoteDao().getAllActive(),
                "bbt" to db.cycle2BbtDao().getAllActive(),
                "settings" to db.cycle2SettingsDao().getAllActive()
            )
        )
    }

    private fun handleCycle2Mutate(subPath: String, body: Map<String, Any?>): LocalApiResponse {
        val now = System.currentTimeMillis()
        val today = SimpleDate.todayInZone()
        val caller = prefs.myRole
        return when (subPath.trim('/')) {
            "periods", "period/save", "period" -> {
                val id = asLong(body["id"])
                val start = body["start_date"]?.toString().orEmpty().trim()
                val end = body["end_date"]?.toString()?.trim()?.ifEmpty { null }
                val errMsg = Cycle2Engine.validatePeriodDates(start, end, today)
                if (errMsg != null) return err(400, errMsg)
                val existing = id?.let { db.cycle2PeriodDao().getById(it) }
                val entity = Cycle2PeriodEntity(
                    id = existing?.id ?: 0L,
                    syncUuid = existing?.syncUuid ?: UUID.randomUUID().toString(),
                    uid = existing?.uid ?: "a",
                    startDate = start,
                    endDate = end,
                    updatedAt = now,
                    deleted = false
                )
                val newId = db.cycle2PeriodDao().upsert(entity)
                val saved = entity.copy(id = newId)
                syncEngine.enqueueChange("cycle2_periods", saved.syncUuid, now, false, gson.toJson(saved))
                ReminderScheduler.scheduleAll(context)
                ok(mapOf("ok" to true, "id" to newId))
            }
            "periods/delete", "period/delete" -> {
                val id = asLong(body["id"]) ?: return err(400, "参数错误")
                val existing = db.cycle2PeriodDao().getById(id) ?: return ok(mapOf("ok" to true))
                db.cycle2PeriodDao().softDeleteById(id, now)
                syncEngine.enqueueChange("cycle2_periods", existing.syncUuid, now, true, gson.toJson(existing.copy(deleted = true, updatedAt = now)))
                ok(mapOf("ok" to true))
            }
            "notes", "day", "note" -> {
                val dt = body["date"]?.toString().orEmpty().trim()
                if (SimpleDate.parse(dt) == null) return err(400, "日期无效")
                val existing = db.cycle2DayNoteDao().getByUidAndDate("a", dt)
                val symptomsRaw = body["symptoms"]
                val symptomsJson = when (symptomsRaw) {
                    is List<*> -> gson.toJson(symptomsRaw)
                    is String -> symptomsRaw.ifBlank { "[]" }
                    else -> existing?.symptoms ?: "[]"
                }
                val entity = Cycle2DayNoteEntity(
                    syncUuid = existing?.syncUuid ?: UUID.randomUUID().toString(),
                    uid = "a",
                    date = dt,
                    flow = body["flow"]?.toString() ?: existing?.flow.orEmpty(),
                    pain = body["pain"]?.toString() ?: existing?.pain.orEmpty(),
                    symptoms = symptomsJson,
                    mood = body["mood"]?.toString() ?: existing?.mood.orEmpty(),
                    note = body["note"]?.toString() ?: existing?.note.orEmpty(),
                    activity = body["activity"]?.toString() ?: existing?.activity.orEmpty(),
                    relief = body["relief"]?.toString() ?: existing?.relief.orEmpty(),
                    medication = body["medication"]?.toString() ?: existing?.medication.orEmpty(),
                    effectiveness = body["effectiveness"]?.toString() ?: existing?.effectiveness.orEmpty(),
                    noteShared = if (body.containsKey("note_shared")) isTruthy(body["note_shared"]) else (existing?.noteShared ?: true),
                    sex = body["sex"]?.toString() ?: existing?.sex.orEmpty(),
                    updatedAt = now,
                    deleted = false
                )
                db.cycle2DayNoteDao().upsert(entity)
                syncEngine.enqueueChange("cycle2_day_notes", entity.syncUuid, now, false, gson.toJson(entity))
                ok(mapOf("ok" to true))
            }
            "bbt" -> {
                val dt = body["date"]?.toString().orEmpty().trim()
                val temp = (body["temp_c"] as? Number)?.toDouble() ?: body["temp_c"]?.toString()?.toDoubleOrNull()
                val errMsg = Cycle2Engine.validateBbt(dt, temp, today)
                if (errMsg != null || temp == null) return err(400, errMsg ?: "体温无效")
                val existing = db.cycle2BbtDao().getByUidAndDate("a", dt)
                val entity = Cycle2BbtEntity(
                    syncUuid = existing?.syncUuid ?: UUID.randomUUID().toString(),
                    uid = "a", date = dt, tempC = temp, updatedAt = now, deleted = false
                )
                db.cycle2BbtDao().upsert(entity)
                syncEngine.enqueueChange("cycle2_bbt", entity.syncUuid, now, false, gson.toJson(entity))
                ok(mapOf("ok" to true))
            }
            "settings" -> {
                val existing = db.cycle2SettingsDao().getByUid("a")
                val entity = Cycle2SettingsEntity(
                    uid = "a",
                    syncUuid = existing?.syncUuid ?: UUID.randomUUID().toString(),
                    typicalCycle = asLong(body["typical_cycle"])?.toInt() ?: existing?.typicalCycle,
                    typicalDuration = asLong(body["typical_duration"])?.toInt() ?: existing?.typicalDuration,
                    predictionEnabled = if (body.containsKey("prediction_enabled")) isTruthy(body["prediction_enabled"]) else (existing?.predictionEnabled ?: true),
                    remindersEnabled = if (body.containsKey("reminders_enabled")) isTruthy(body["reminders_enabled"]) else (existing?.remindersEnabled ?: false),
                    reminderDays = asLong(body["reminder_days"])?.toInt() ?: existing?.reminderDays ?: 2,
                    shareActual = true,
                    sharePrediction = true,
                    shareSince = existing?.shareSince.orEmpty(),
                    shareWith = "b",
                    updatedAt = now,
                    deleted = false
                )
                db.cycle2SettingsDao().upsert(entity)
                syncEngine.enqueueChange("cycle2_settings", entity.syncUuid, now, false, gson.toJson(entity))
                ReminderScheduler.scheduleAll(context)
                ok(mapOf("ok" to true))
            }
            "proposals/accept" -> {
                val pid = asLong(body["id"]) ?: return err(400, "参数错误")
                val p = db.cycle2ProposalDao().getById(pid)?.takeIf { !it.deleted } ?: return err(404, "提案不存在")
                val updatedP = p.copy(status = "accepted", updatedAt = now)
                db.cycle2ProposalDao().upsert(updatedP)
                syncEngine.enqueueChange("cycle2_proposals", updatedP.syncUuid, now, false, gson.toJson(updatedP))
                val pe = Cycle2PeriodEntity(
                    id = p.periodId ?: 0L,
                    syncUuid = p.periodUuid ?: UUID.randomUUID().toString(),
                    uid = p.uid, startDate = p.startDate, endDate = p.endDate, updatedAt = now
                )
                val newPid = db.cycle2PeriodDao().upsert(pe)
                syncEngine.enqueueChange("cycle2_periods", pe.syncUuid, now, false, gson.toJson(pe.copy(id = newPid)))
                ok(mapOf("ok" to true))
            }
            "proposals/reject" -> {
                val pid = asLong(body["id"]) ?: return err(400, "参数错误")
                val p = db.cycle2ProposalDao().getById(pid)?.takeIf { !it.deleted } ?: return err(404, "提案不存在")
                val updatedP = p.copy(status = "rejected", updatedAt = now)
                db.cycle2ProposalDao().upsert(updatedP)
                syncEngine.enqueueChange("cycle2_proposals", updatedP.syncUuid, now, false, gson.toJson(updatedP))
                ok(mapOf("ok" to true))
            }
            "collaboration", "preferences" -> ok(mapOf("ok" to true))
            else -> {
                Log.w(TAG, "Unhandled cycle2 mutation: $subPath (caller=$caller)")
                ok(mapOf("ok" to true))
            }
        }
    }

    private fun getCycleSettings(uid: String): CycleSettings {
        val e = db.cycle2SettingsDao().getByUid(uid)
        return CycleSettings(
            uid = uid,
            typicalCycle = e?.typicalCycle,
            typicalDuration = e?.typicalDuration,
            predictionEnabled = if (e?.predictionEnabled != false) 1 else 0,
            remindersEnabled = if (e?.remindersEnabled == true) 1 else 0,
            reminderDays = e?.reminderDays ?: 2,
            shareActual = 1,
            sharePrediction = 1,
            shareSince = e?.shareSince.orEmpty(),
            shareWith = "b"
        )
    }

    // ---------------------------------------------------------------- Helpers

    private fun EventEntity.toDomain() = DomainEvent(
        id = id, uid = uid, title = title, location = location, note = note,
        repeat = repeat, weekday = weekday, date = date, tstart = tstart, tend = tend,
        weekSpec = weekSpec, endDate = endDate, weekdays = weekdays
    )

    private fun EventOverrideEntity.toDomain() = DomainOverride(
        id = id, eventId = eventId, origDate = origDate, action = action,
        newDate = newDate.ifEmpty { null }, title = title.ifEmpty { null },
        location = location.ifEmpty { null }, note = note.ifEmpty { null },
        tstart = tstart.ifEmpty { null }, tend = tend.ifEmpty { null }, created = created
    )

    private fun AnniversaryEntity.toDomain() = DomainAnniversary(id, title, date, targetType)

    private fun DiaryEntity.toDomain(coverPhoto: String?, photoCount: Int) = DomainDiary(
        id = id, date = date, title = title, location = location, mood = mood,
        weather = weather, content = content, authorUid = authorUid, createdAt = createdAt,
        category = category, extraCategories = extraCategories,
        coverPhoto = coverPhoto, photoCount = photoCount
    )

    private fun Cycle2DayNoteEntity.toDomain() = CycleDayNote(
        uid = uid, date = date, flow = flow, pain = pain,
        symptoms = try { gson.fromJson(symptoms, object : TypeToken<List<String>>() {}.type) ?: emptyList() } catch (_: Exception) { emptyList() },
        mood = mood, note = note, activity = activity, relief = relief,
        medication = medication, effectiveness = effectiveness,
        sex = sex, noteShared = if (noteShared) 1 else 0, updatedAt = updatedAt.toString()
    )

    private fun extractCategories(body: Map<String, Any?>): List<String> {
        val list = body["categories"] as? List<*>
        if (list != null) return list.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct().take(3)
        val single = body["category"]?.toString()?.trim().orEmpty()
        return if (single.isNotEmpty()) listOf(single) else emptyList()
    }

    private fun parseJsonBody(bodyType: String, bodyPayload: String): Map<String, Any?> {
        if (bodyType == "empty" || bodyPayload.isBlank()) return emptyMap()
        return try {
            gson.fromJson(bodyPayload, mapType) ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun parseQuery(qs: String): Map<String, String> {
        if (qs.isBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        qs.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            val k = if (idx >= 0) pair.substring(0, idx) else pair
            val v = if (idx >= 0) pair.substring(idx + 1) else ""
            out[URLDecoder.decode(k, "UTF-8")] = URLDecoder.decode(v, "UTF-8")
        }
        return out
    }

    private fun asLong(v: Any?): Long? = when (v) {
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull()
        else -> null
    }

    private fun isTruthy(v: Any?): Boolean = when (v) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v == "1" || v.equals("true", ignoreCase = true)
        else -> false
    }

    private fun ok(data: Any): LocalApiResponse = LocalApiResponse(200, body = gson.toJson(data))
    private fun err(status: Int, message: String): LocalApiResponse =
        LocalApiResponse(status, body = gson.toJson(mapOf("ok" to false, "error" to message)))

    companion object {
        private const val TAG = "LocalApiRouter"
        private val ALL_FEATURES = listOf("week", "month", "anniv", "summary", "wishes", "trips", "messages", "cycle2")
        private val WISH_CATS = setOf("travel", "food", "movie", "life", "other")
        private val TRIP_CATEGORIES = listOf(
            listOf("doc", "证件"), listOf("toilet", "洗漱"), listOf("skin", "护肤化妆"),
            listOf("cloth", "衣物"), listOf("tech", "电子"), listOf("med", "药品"), listOf("other", "其他")
        )
        private val TRIP_CAT_KEYS = TRIP_CATEGORIES.map { it[0] }
        private val TRIP_TEMPLATE = listOf(
            listOf("doc", "身份证", "1", "1"), listOf("doc", "学生证", "1", "1"),
            listOf("toilet", "牙刷牙膏", "1", "1"), listOf("toilet", "洗发水/沐浴露", "1", "1"),
            listOf("cloth", "换洗衣物", "1", "1"), listOf("cloth", "睡衣", "1", "1"),
            listOf("tech", "充电器", "1", "1"), listOf("tech", "充电宝", "1", "1"),
            listOf("med", "创可贴/常用药", "1", ""), listOf("other", "雨伞/纸巾", "1", "1")
        )

        fun fromApp(app: CoupleScheduleApp): LocalApiRouter =
            LocalApiRouter(app, app.db, app.prefs, app.syncEngine, app.mediaManager)
    }
}

package com.unipeacher.schedule.local.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.google.gson.Gson
import com.unipeacher.schedule.local.data.AnniversaryEntity
import com.unipeacher.schedule.local.data.AppDatabase
import com.unipeacher.schedule.local.data.AppPrefs
import com.unipeacher.schedule.local.data.CommentEntity
import com.unipeacher.schedule.local.data.Cycle2BbtEntity
import com.unipeacher.schedule.local.data.Cycle2DayNoteEntity
import com.unipeacher.schedule.local.data.Cycle2PeriodEntity
import com.unipeacher.schedule.local.data.Cycle2ProposalEntity
import com.unipeacher.schedule.local.data.Cycle2RecordSourceEntity
import com.unipeacher.schedule.local.data.Cycle2SettingsEntity
import com.unipeacher.schedule.local.data.DiaryEntity
import com.unipeacher.schedule.local.data.DiaryPhotoEntity
import com.unipeacher.schedule.local.data.EventEntity
import com.unipeacher.schedule.local.data.EventOverrideEntity
import com.unipeacher.schedule.local.data.MetaEntity
import com.unipeacher.schedule.local.data.NotificationEntity
import com.unipeacher.schedule.local.data.SyncOutboxEntity
import com.unipeacher.schedule.local.data.TripEntity
import com.unipeacher.schedule.local.data.TripItemEntity
import com.unipeacher.schedule.local.data.WishEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SyncEngine(
    private val context: Context,
    private val db: AppDatabase,
    private val prefs: AppPrefs,
    private val mediaManager: MediaSyncManager
) {
    private val gson = Gson()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pushMutex = Mutex()
    private val pullMutex = Mutex()

    private val running = AtomicBoolean(false)
    private val reconnectAttempt = AtomicInteger(0)
    private var webSocket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var networkCallbackRegistered = false

    @Volatile
    var isConnected: Boolean = false
        private set

    var onDataChangedListener: ((Set<String>) -> Unit)? = null
    var onConnectionStateListener: ((Boolean) -> Unit)? = null
    var onPartnerNotification: ((title: String, body: String, targetAction: String) -> Unit)? = null

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (running.get() && prefs.isSyncConfigured()) {
                reconnectAttempt.set(0)
                scope.launch {
                    flushAndPull()
                    connectWebSocket()
                }
            }
        }

        override fun onLost(network: Network) {
            setConnected(false)
        }
    }

    fun start() {
        if (!prefs.isSyncConfigured()) {
            stop()
            return
        }
        if (running.compareAndSet(false, true)) {
            registerNetworkCallback()
        }
        scope.launch {
            flushAndPull()
            connectWebSocket()
            mediaManager.triggerSync()
        }
    }

    fun stop() {
        running.set(false)
        reconnectJob?.cancel()
        reconnectJob = null
        try {
            webSocket?.close(1000, "App paused")
        } catch (_: Exception) {
        }
        webSocket = null
        setConnected(false)
        unregisterNetworkCallback()
    }

    fun restart() {
        stop()
        if (prefs.isSyncConfigured()) {
            start()
        }
    }

    fun enqueueChange(
        tableName: String,
        recordId: String,
        updatedAt: Long,
        deleted: Boolean,
        jsonPayload: String
    ) {
        if (!prefs.syncCycleData && tableName.startsWith("cycle2_")) {
            return
        }
        val opId = UUID.randomUUID().toString()
        val entity = SyncOutboxEntity(
            opId = opId,
            tableName = tableName,
            recordId = recordId,
            updatedAt = updatedAt,
            deleted = deleted,
            payloadJson = jsonPayload,
            retryCount = 0,
            createdAt = System.currentTimeMillis()
        )
        scope.launch {
            db.inTx {
                db.syncOutboxDao().upsert(entity)
                db.syncOutboxDao().pruneSuperseded(tableName, recordId, opId)
            }
            if (prefs.isSyncConfigured()) {
                pushOps()
            }
        }
    }

    suspend fun createSpace(
        serverUrl: String,
        spaceId: String,
        token: String
    ): Result<SpaceCreateResponse> = withContext(Dispatchers.IO) {
        try {
            val base = serverUrl.trim().trimEnd('/')
            val bodyObj = SpaceCreateRequest(
                spaceId = spaceId.trim(),
                tokenHash = CryptoManager.sha256Hex(token.trim())
            )
            val request = Request.Builder()
                .url("$base/v1/spaces")
                .post(gson.toJson(bodyObj).toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${resp.code}: $text")
                    )
                }
                val parsed = gson.fromJson(text, SpaceCreateResponse::class.java)
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun checkHealth(serverUrl: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val base = serverUrl.trim().trimEnd('/')
        val candidates = listOf("$base/v1/health", "$base/health")
        var lastError: Exception? = null
        for (url in candidates) {
            try {
                val req = Request.Builder().url(url).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        return@withContext Result.success(true)
                    }
                    lastError = IllegalStateException("HTTP ${resp.code} from $url")
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        Result.failure(lastError ?: IllegalStateException("Health check failed"))
    }

    suspend fun getSpaceInfo(): Result<SpaceInfo> = withContext(Dispatchers.IO) {
        if (!prefs.isSyncConfigured()) {
            return@withContext Result.failure(IllegalStateException("Sync not configured"))
        }
        try {
            val url = "${prefs.syncServerUrl}/v1/spaces/${encodeSegment(prefs.spaceId)}/info"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${prefs.authToken}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("HTTP ${resp.code}: $text")
                    )
                }
                Result.success(gson.fromJson(text, SpaceInfo::class.java))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun flushAndPull(): Boolean {
        val pushed = pushOps()
        val pulled = pullOps()
        return pushed && pulled
    }

    suspend fun pushOps(): Boolean = pushMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!prefs.isSyncConfigured()) return@withContext false
            val keyB64 = prefs.e2eeKeyB64
            val base = prefs.syncServerUrl
            val spaceId = prefs.spaceId
            val token = prefs.authToken
            val clientId = prefs.clientId

            while (true) {
                val pending = db.syncOutboxDao().getPending(50)
                if (pending.isEmpty()) return@withContext true

                val envelopes = try {
                    pending.map { row ->
                        val (nonce, ciphertext) = CryptoManager.encryptJson(row.payloadJson, keyB64)
                        SyncOpEnvelope(
                            opId = row.opId,
                            clientId = clientId,
                            tableName = row.tableName,
                            recordId = row.recordId,
                            updatedAt = row.updatedAt,
                            deleted = row.deleted,
                            nonce = nonce,
                            ciphertext = ciphertext,
                            createdAt = row.createdAt
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to encrypt outbox ops", e)
                    return@withContext false
                }

                val payload = gson.toJson(PushRequest(clientId = clientId, ops = envelopes))
                val url = "$base/v1/spaces/${encodeSegment(spaceId)}/ops"
                val request = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .build()

                try {
                    httpClient.newCall(request).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            Log.w(TAG, "pushOps HTTP ${resp.code}: $text")
                            pending.forEach { db.syncOutboxDao().incrementRetry(it.opId) }
                            return@withContext false
                        }
                        val pushResp = gson.fromJson(text, PushResponse::class.java)
                        val ackedIds = if (pushResp.acks.isNotEmpty()) {
                            pushResp.acks.map { it.opId }
                        } else {
                            pending.map { it.opId }
                        }
                        db.syncOutboxDao().deleteByIds(ackedIds)
                        if (ackedIds.isEmpty()) return@withContext true
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "pushOps network error", e)
                    return@withContext false
                }
            }
            @Suppress("UNREACHABLE_CODE")
            true
        }
    }

    suspend fun pullOps(since: Long = prefs.lastSeq): Boolean = pullMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!prefs.isSyncConfigured()) return@withContext false
            var cursor = since
            val changedTables = mutableSetOf<String>()

            try {
                while (true) {
                    val url = "${prefs.syncServerUrl}/v1/spaces/${encodeSegment(prefs.spaceId)}/ops?since=$cursor&limit=100"
                    val request = Request.Builder()
                        .url(url)
                        .header("Authorization", "Bearer ${prefs.authToken}")
                        .get()
                        .build()

                    val pullResp = httpClient.newCall(request).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            Log.w(TAG, "pullOps HTTP ${resp.code}: $text")
                            return@withContext false
                        }
                        gson.fromJson(text, PullResponse::class.java)
                    }

                    if (pullResp.ops.isEmpty()) {
                        if (pullResp.latestSeq > cursor) {
                            cursor = pullResp.latestSeq
                            prefs.lastSeq = cursor
                        }
                        break
                    }

                    for (op in pullResp.ops) {
                        val appliedTable = applyRemoteOp(op)
                        if (appliedTable != null) {
                            changedTables.add(appliedTable)
                        }
                        if (op.seq > cursor) {
                            cursor = op.seq
                            prefs.lastSeq = cursor
                        }
                    }

                    if (!pullResp.hasMore) {
                        if (pullResp.latestSeq > cursor) {
                            cursor = pullResp.latestSeq
                            prefs.lastSeq = cursor
                        }
                        break
                    }
                }
                if (changedTables.isNotEmpty()) {
                    onDataChangedListener?.invoke(changedTables)
                }
                if (changedTables.contains("diary_photos")) {
                    mediaManager.triggerSync()
                }
                true
            } catch (e: Exception) {
                Log.w(TAG, "pullOps error", e)
                false
            }
        }
    }

    fun applyRemoteOp(op: SyncOpEnvelope): String? {
        if (op.clientId == prefs.clientId) {
            return null
        }
        if (!prefs.syncCycleData && op.tableName.startsWith("cycle2_")) {
            return null
        }
        val plaintext = try {
            CryptoManager.decryptJson(op.nonce, op.ciphertext, prefs.e2eeKeyB64)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt remote op ${op.opId} (${op.tableName})", e)
            return null
        }

        val changed = try {
            db.inTx {
                applyDecryptedRecord(op.tableName, plaintext, op.updatedAt, op.deleted)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to apply remote op ${op.opId} (${op.tableName})", e)
            false
        }
        return if (changed) op.tableName else null
    }

    private fun applyDecryptedRecord(
        tableName: String,
        json: String,
        opUpdatedAt: Long,
        opDeleted: Boolean
    ): Boolean {
        return when (tableName) {
            "events" -> {
                val r = gson.fromJson(json, EventEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.eventDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                val isNew = existing == null && !(r.deleted || opDeleted)
                val entity = r.copy(
                    id = existing?.id ?: 0L,
                    updatedAt = ts,
                    deleted = r.deleted || opDeleted
                )
                db.eventDao().upsert(entity)
                if (isNew && entity.uid != prefs.myRole) {
                    val who = prefs.nameOf(entity.uid)
                    notifyPartner("${who}新增了日程", entity.title, "view:schedule")
                }
                true
            }

            "event_overrides" -> {
                val r = gson.fromJson(json, EventOverrideEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.eventOverrideDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                val parentId = db.eventDao().getBySyncUuid(r.eventUuid)?.id ?: r.eventId
                db.eventOverrideDao().upsert(
                    r.copy(
                        id = existing?.id ?: 0L,
                        eventId = parentId,
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "comments" -> {
                val r = gson.fromJson(json, CommentEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.commentDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                val isNew = existing == null && !(r.deleted || opDeleted)
                val parentId = db.eventDao().getBySyncUuid(r.eventUuid)?.id ?: r.eventId
                val entity = r.copy(
                    id = existing?.id ?: 0L,
                    eventId = parentId,
                    updatedAt = ts,
                    deleted = r.deleted || opDeleted
                )
                db.commentDao().upsert(entity)
                if (isNew && entity.uid != prefs.myRole) {
                    val who = prefs.nameOf(entity.uid)
                    notifyPartner("${who}留言啦", entity.text, "view:schedule")
                }
                true
            }

            "anniversaries" -> {
                val r = gson.fromJson(json, AnniversaryEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.anniversaryDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                db.anniversaryDao().upsert(
                    r.copy(
                        id = existing?.id ?: 0L,
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "diaries" -> {
                val r = gson.fromJson(json, DiaryEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.diaryDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                val isNew = existing == null && !(r.deleted || opDeleted)
                val entity = r.copy(
                    id = existing?.id ?: 0L,
                    updatedAt = ts,
                    deleted = r.deleted || opDeleted
                )
                db.diaryDao().upsert(entity)
                if (isNew && entity.authorUid != prefs.myRole) {
                    val who = prefs.nameOf(entity.authorUid)
                    notifyPartner("${who}写了新手账", entity.title, "view:diary")
                }
                true
            }

            "diary_photos" -> {
                val r = gson.fromJson(json, DiaryPhotoEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.diaryPhotoDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                val parentId = db.diaryDao().getBySyncUuid(r.diaryUuid)?.id ?: r.diaryId
                val entity = r.copy(
                    id = existing?.id ?: 0L,
                    diaryId = parentId,
                    updatedAt = ts,
                    deleted = r.deleted || opDeleted
                )
                db.diaryPhotoDao().upsert(entity)
                if (!entity.deleted) {
                    listOf(entity.fileName, entity.thumbName, entity.liveVideo, entity.livePreview)
                        .filter { it.isNotBlank() }
                        .forEach { key -> mediaManager.enqueueDownloadIfMissing(key) }
                }
                true
            }

            "wishes" -> {
                val r = gson.fromJson(json, WishEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.wishDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                db.wishDao().upsert(
                    r.copy(
                        id = existing?.id ?: 0L,
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "trips" -> {
                val r = gson.fromJson(json, TripEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.tripDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                db.tripDao().upsert(
                    r.copy(
                        id = existing?.id ?: 0L,
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "trip_items" -> {
                val r = gson.fromJson(json, TripItemEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.tripItemDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                val parentId = db.tripDao().getBySyncUuid(r.tripUuid)?.id ?: r.tripId
                db.tripItemDao().upsert(
                    r.copy(
                        id = existing?.id ?: 0L,
                        tripId = parentId,
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "notifications" -> {
                val r = gson.fromJson(json, NotificationEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.notificationDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                val isNew = existing == null && !(r.deleted || opDeleted)
                val entity = r.copy(
                    id = existing?.id ?: 0L,
                    updatedAt = ts,
                    deleted = r.deleted || opDeleted
                )
                db.notificationDao().upsert(entity)
                if (isNew && entity.targetUid == prefs.myRole && !entity.isRead) {
                    notifyPartner(entity.title, entity.content, entity.targetAction)
                }
                true
            }

            "cycle2_periods" -> {
                val r = gson.fromJson(json, Cycle2PeriodEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.cycle2PeriodDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                db.cycle2PeriodDao().upsert(
                    r.copy(
                        id = existing?.id ?: 0L,
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "cycle2_day_notes" -> {
                val r = gson.fromJson(json, Cycle2DayNoteEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.cycle2DayNoteDao().getBySyncUuid(r.syncUuid)
                    ?: db.cycle2DayNoteDao().getByUidAndDate(r.uid, r.date)
                if (existing != null && existing.updatedAt > ts) return false
                db.cycle2DayNoteDao().upsert(
                    r.copy(
                        syncUuid = existing?.syncUuid ?: r.syncUuid,
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "cycle2_bbt" -> {
                val r = gson.fromJson(json, Cycle2BbtEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.cycle2BbtDao().getBySyncUuid(r.syncUuid)
                    ?: db.cycle2BbtDao().getByUidAndDate(r.uid, r.date)
                if (existing != null && existing.updatedAt > ts) return false
                db.cycle2BbtDao().upsert(
                    r.copy(
                        syncUuid = existing?.syncUuid ?: r.syncUuid,
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "cycle2_proposals" -> {
                val r = gson.fromJson(json, Cycle2ProposalEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.cycle2ProposalDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                val isNew = existing == null && !(r.deleted || opDeleted)
                val parentId = r.periodUuid?.let { db.cycle2PeriodDao().getBySyncUuid(it)?.id } ?: r.periodId
                val entity = r.copy(
                    id = existing?.id ?: 0L,
                    periodId = parentId,
                    updatedAt = ts,
                    deleted = r.deleted || opDeleted
                )
                db.cycle2ProposalDao().upsert(entity)
                if (isNew && entity.authorUid != prefs.myRole && entity.status == "pending") {
                    notifyPartner("周期记录待确认", "对方发起了周期记录协同提案，点击查看", "view:cycle2")
                }
                true
            }

            "cycle2_record_sources" -> {
                val r = gson.fromJson(json, Cycle2RecordSourceEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.cycle2RecordSourceDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                val parentId = db.cycle2PeriodDao().getBySyncUuid(r.periodUuid)?.id ?: r.periodId
                db.cycle2RecordSourceDao().upsert(
                    r.copy(
                        periodId = parentId,
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "cycle2_settings" -> {
                val r = gson.fromJson(json, Cycle2SettingsEntity::class.java)
                val ts = maxOf(r.updatedAt, opUpdatedAt)
                val existing = db.cycle2SettingsDao().getByUid(r.uid)
                    ?: db.cycle2SettingsDao().getBySyncUuid(r.syncUuid)
                if (existing != null && existing.updatedAt > ts) return false
                db.cycle2SettingsDao().upsert(
                    r.copy(
                        updatedAt = ts,
                        deleted = r.deleted || opDeleted
                    )
                )
                true
            }

            "meta" -> {
                val r = gson.fromJson(json, MetaEntity::class.java)
                if (r.key in SENSITIVE_LOCAL_META_KEYS) return false
                if (!opDeleted) {
                    db.metaDao().put(r)
                    applySyncedMetaToPrefs(r.key, r.value)
                }
                true
            }

            else -> {
                Log.w(TAG, "Unknown synced table: $tableName")
                false
            }
        }
    }

    private fun applySyncedMetaToPrefs(key: String, value: String) {
        when (key) {
            "name_a" -> if (value.isNotBlank()) prefs.nameA = value
            "name_b" -> if (value.isNotBlank()) prefs.nameB = value
            "week1" -> if (value.isNotBlank()) prefs.week1 = value
            "window_start" -> parseTimeToMinutes(value)?.let { prefs.windowStart = it }
            "window_end" -> parseTimeToMinutes(value)?.let { prefs.windowEnd = it }
            "min_gap" -> value.toIntOrNull()?.let { prefs.minGap = it }
        }
    }

    private fun parseTimeToMinutes(value: String): Int? {
        value.toIntOrNull()?.let { return it }
        val parts = value.split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        return h * 60 + m
    }

    private fun notifyPartner(title: String, body: String, targetAction: String) {
        try {
            onPartnerNotification?.invoke(title, body, targetAction)
        } catch (e: Exception) {
            Log.w(TAG, "onPartnerNotification error", e)
        }
    }

    private fun connectWebSocket() {
        if (!running.get() || !prefs.isSyncConfigured()) return
        if (!isNetworkAvailable()) {
            scheduleReconnect()
            return
        }
        try {
            webSocket?.cancel()
        } catch (_: Exception) {
        }
        val baseWs = prefs.syncServerUrl
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
        val url = "$baseWs/v1/spaces/${encodeSegment(prefs.spaceId)}/ws" +
            "?token=${encodeQuery(prefs.authToken)}" +
            "&since=${prefs.lastSeq}" +
            "&client_id=${encodeQuery(prefs.clientId)}"

        val request = Request.Builder().url(url).build()
        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                reconnectAttempt.set(0)
                setConnected(true)
                scope.launch {
                    flushAndPull()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch {
                    handleWsMessage(text)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                setConnected(false)
                if (running.get()) {
                    scheduleReconnect()
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "WebSocket failure: ${t.message}")
                setConnected(false)
                if (running.get()) {
                    scheduleReconnect()
                }
            }
        })
    }

    private fun handleWsMessage(text: String) {
        try {
            val msg = gson.fromJson(text, WsIncoming::class.java) ?: return
            when (msg.type) {
                "op" -> {
                    val op = msg.op ?: return
                    val table = applyRemoteOp(op)
                    if (op.seq > prefs.lastSeq) {
                        prefs.lastSeq = op.seq
                    }
                    if (table != null) {
                        onDataChangedListener?.invoke(setOf(table))
                        if (table == "diary_photos") {
                            mediaManager.triggerSync()
                        }
                    }
                }

                "ops" -> {
                    val ops = msg.ops ?: return
                    val changed = mutableSetOf<String>()
                    for (op in ops) {
                        val table = applyRemoteOp(op)
                        if (table != null) changed.add(table)
                        if (op.seq > prefs.lastSeq) {
                            prefs.lastSeq = op.seq
                        }
                    }
                    if (changed.isNotEmpty()) {
                        onDataChangedListener?.invoke(changed)
                        if (changed.contains("diary_photos")) {
                            mediaManager.triggerSync()
                        }
                    }
                }

                "hello", "ack" -> {
                    val latest = msg.latestSeq ?: 0L
                    if (latest > prefs.lastSeq) {
                        scope.launch { pullOps(prefs.lastSeq) }
                    }
                }

                "ping" -> {
                    webSocket?.send("{\"type\":\"pong\"}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse WS message: $text", e)
        }
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        val attempt = reconnectAttempt.getAndIncrement()
        val backoffSeconds = minOf(60L, 1L shl minOf(attempt, 6))
        reconnectJob = scope.launch {
            delay(backoffSeconds * 1000L)
            if (running.get() && prefs.isSyncConfigured()) {
                connectWebSocket()
            }
        }
    }

    private fun setConnected(connected: Boolean) {
        if (isConnected != connected) {
            isConnected = connected
            onConnectionStateListener?.invoke(connected)
        }
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val cm = connectivityManager ?: return
        try {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, networkCallback)
            networkCallbackRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "registerNetworkCallback failed", e)
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        val cm = connectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
        networkCallbackRegistered = false
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = connectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun encodeSegment(value: String): String {
        return URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }

    private fun encodeQuery(value: String): String {
        return URLEncoder.encode(value, "UTF-8")
    }

    companion object {
        private const val TAG = "SyncEngine"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val SENSITIVE_LOCAL_META_KEYS = setOf(
            "llm_api_key",
            "push_token",
            "session_epoch",
            "auth_token",
            "e2ee_key"
        )
    }
}

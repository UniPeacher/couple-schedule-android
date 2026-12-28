package com.unipeacher.schedule.local.backup

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.GsonBuilder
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
import com.unipeacher.schedule.local.data.TripEntity
import com.unipeacher.schedule.local.data.TripItemEntity
import com.unipeacher.schedule.local.data.WishEntity
import com.unipeacher.schedule.local.sync.MediaSyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupPayload(
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val prefs: Map<String, Any> = emptyMap(),
    val events: List<EventEntity> = emptyList(),
    val eventOverrides: List<EventOverrideEntity> = emptyList(),
    val comments: List<CommentEntity> = emptyList(),
    val anniversaries: List<AnniversaryEntity> = emptyList(),
    val diaries: List<DiaryEntity> = emptyList(),
    val diaryPhotos: List<DiaryPhotoEntity> = emptyList(),
    val wishes: List<WishEntity> = emptyList(),
    val trips: List<TripEntity> = emptyList(),
    val tripItems: List<TripItemEntity> = emptyList(),
    val notifications: List<NotificationEntity> = emptyList(),
    val cycle2Periods: List<Cycle2PeriodEntity> = emptyList(),
    val cycle2DayNotes: List<Cycle2DayNoteEntity> = emptyList(),
    val cycle2Bbt: List<Cycle2BbtEntity> = emptyList(),
    val cycle2Proposals: List<Cycle2ProposalEntity> = emptyList(),
    val cycle2RecordSources: List<Cycle2RecordSourceEntity> = emptyList(),
    val cycle2Settings: List<Cycle2SettingsEntity> = emptyList(),
    val meta: List<MetaEntity> = emptyList()
)

data class BackupResult(
    val ok: Boolean,
    val recordCount: Int = 0,
    val photoCount: Int = 0,
    val message: String = ""
)

class ZipBackupManager(
    private val context: Context,
    private val db: AppDatabase,
    private val prefs: AppPrefs,
    private val mediaManager: MediaSyncManager
) {
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    suspend fun exportToZip(
        targetUri: Uri,
        includeLlmKey: Boolean = false
    ): BackupResult = withContext(Dispatchers.IO) {
        try {
            val publicPrefs = prefs.exportPublicMap().toMutableMap()
            if (includeLlmKey && prefs.llmApiKey.isNotBlank()) {
                publicPrefs["llmApiKey"] = prefs.llmApiKey
            }
            val metaList = db.metaDao().getAll().filter { row ->
                if (!includeLlmKey && row.key == "llm_api_key") false
                else row.key != "push_token" && row.key != "session_epoch"
            }

            val payload = BackupPayload(
                version = 1,
                exportedAt = System.currentTimeMillis(),
                prefs = publicPrefs,
                events = db.eventDao().getAllActive(),
                eventOverrides = db.eventOverrideDao().getAllActive(),
                comments = db.commentDao().getAllActive(),
                anniversaries = db.anniversaryDao().getAllActive(),
                diaries = db.diaryDao().getAllActive(),
                diaryPhotos = db.diaryPhotoDao().getAllActive(),
                wishes = db.wishDao().getAllActive(),
                trips = db.tripDao().getAllActive(),
                tripItems = db.tripItemDao().getAllActive(),
                notifications = db.notificationDao().getAllActive(),
                cycle2Periods = db.cycle2PeriodDao().getAllActive(),
                cycle2DayNotes = db.cycle2DayNoteDao().getAllActive(),
                cycle2Bbt = db.cycle2BbtDao().getAllActive(),
                cycle2Proposals = db.cycle2ProposalDao().getAllActive(),
                cycle2RecordSources = db.cycle2RecordSourceDao().getAllActive(),
                cycle2Settings = db.cycle2SettingsDao().getAllActive(),
                meta = metaList
            )

            val recordCount = payload.events.size + payload.eventOverrides.size +
                payload.comments.size + payload.anniversaries.size +
                payload.diaries.size + payload.diaryPhotos.size +
                payload.wishes.size + payload.trips.size + payload.tripItems.size +
                payload.notifications.size + payload.cycle2Periods.size +
                payload.cycle2DayNotes.size + payload.cycle2Bbt.size +
                payload.cycle2Proposals.size + payload.cycle2RecordSources.size +
                payload.cycle2Settings.size

            var photoCount = 0
            val rawOut = context.contentResolver.openOutputStream(targetUri)
                ?: return@withContext BackupResult(false, message = "无法打开导出目标文件")

            ZipOutputStream(BufferedOutputStream(rawOut)).use { zos ->
                // 1. data.json
                zos.putNextEntry(ZipEntry(DATA_JSON_ENTRY))
                val jsonBytes = gson.toJson(payload).toByteArray(Charsets.UTF_8)
                zos.write(jsonBytes)
                zos.closeEntry()

                // 2. photos/*
                val dir = mediaManager.photosDir
                val files = dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }.orEmpty()
                val buf = ByteArray(16 * 1024)
                for (file in files) {
                    zos.putNextEntry(ZipEntry("$PHOTOS_PREFIX${file.name}"))
                    FileInputStream(file).use { fis ->
                        while (true) {
                            val n = fis.read(buf)
                            if (n <= 0) break
                            zos.write(buf, 0, n)
                        }
                    }
                    zos.closeEntry()
                    photoCount++
                }
                zos.finish()
            }

            BackupResult(
                ok = true,
                recordCount = recordCount,
                photoCount = photoCount,
                message = "已导出 $recordCount 条记录和 $photoCount 个媒体文件"
            )
        } catch (e: Exception) {
            BackupResult(false, message = "导出失败：${e.message}")
        }
    }

    suspend fun importFromZip(
        sourceUri: Uri,
        replaceExisting: Boolean = false
    ): BackupResult = withContext(Dispatchers.IO) {
        try {
            val rawIn = context.contentResolver.openInputStream(sourceUri)
                ?: return@withContext BackupResult(false, message = "无法打开备份文件")

            var dataJson: String? = null
            var photoCount = 0
            val buf = ByteArray(16 * 1024)
            val photosDir = mediaManager.photosDir

            ZipInputStream(BufferedInputStream(rawIn)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val entryName = entry.name.replace("\\", "/").trimStart('/')
                    if (entry.isDirectory || entryName.contains("..")) {
                        zis.closeEntry()
                        continue
                    }
                    when {
                        entryName == DATA_JSON_ENTRY -> {
                            dataJson = zis.readBytes().toString(Charsets.UTF_8)
                        }
                        entryName.startsWith(PHOTOS_PREFIX) -> {
                            val fileName = entryName.removePrefix(PHOTOS_PREFIX)
                            if (fileName.isNotBlank() && !fileName.contains("/")) {
                                val dest = File(photosDir, fileName)
                                FileOutputStream(dest).use { fos ->
                                    while (true) {
                                        val n = zis.read(buf)
                                        if (n <= 0) break
                                        fos.write(buf, 0, n)
                                    }
                                }
                                photoCount++
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            val jsonText = dataJson
                ?: return@withContext BackupResult(false, message = "备份文件中缺少 data.json")
            val payload = gson.fromJson(jsonText, BackupPayload::class.java)
                ?: return@withContext BackupResult(false, message = "data.json 格式无效")

            val restoredCount = db.inTx {
                if (replaceExisting) {
                    db.eventOverrideDao().clearAll()
                    db.commentDao().clearAll()
                    db.eventDao().clearAll()
                    db.anniversaryDao().clearAll()
                    db.diaryPhotoDao().clearAll()
                    db.diaryDao().clearAll()
                    db.wishDao().clearAll()
                    db.tripItemDao().clearAll()
                    db.tripDao().clearAll()
                    db.notificationDao().clearAll()
                    db.cycle2RecordSourceDao().clearAll()
                    db.cycle2ProposalDao().clearAll()
                    db.cycle2BbtDao().clearAll()
                    db.cycle2DayNoteDao().clearAll()
                    db.cycle2PeriodDao().clearAll()
                    db.cycle2SettingsDao().clearAll()
                    db.metaDao().clearAll()
                }

                // Parents first so child foreign keys resolve accurately
                val eventIdByUuid = mutableMapOf<String, Long>()
                for (item in payload.events) {
                    val existing = db.eventDao().getBySyncUuid(item.syncUuid)
                    val id = if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.eventDao().upsert(item.copy(id = existing?.id ?: 0L))
                    } else {
                        existing.id
                    }
                    eventIdByUuid[item.syncUuid] = id
                }

                for (item in payload.eventOverrides) {
                    val existing = db.eventOverrideDao().getBySyncUuid(item.syncUuid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        val pid = eventIdByUuid[item.eventUuid]
                            ?: db.eventDao().getBySyncUuid(item.eventUuid)?.id
                            ?: item.eventId
                        db.eventOverrideDao().upsert(item.copy(id = existing?.id ?: 0L, eventId = pid))
                    }
                }

                for (item in payload.comments) {
                    val existing = db.commentDao().getBySyncUuid(item.syncUuid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        val pid = eventIdByUuid[item.eventUuid]
                            ?: db.eventDao().getBySyncUuid(item.eventUuid)?.id
                            ?: item.eventId
                        db.commentDao().upsert(item.copy(id = existing?.id ?: 0L, eventId = pid))
                    }
                }

                for (item in payload.anniversaries) {
                    val existing = db.anniversaryDao().getBySyncUuid(item.syncUuid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.anniversaryDao().upsert(item.copy(id = existing?.id ?: 0L))
                    }
                }

                val diaryIdByUuid = mutableMapOf<String, Long>()
                for (item in payload.diaries) {
                    val existing = db.diaryDao().getBySyncUuid(item.syncUuid)
                    val id = if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.diaryDao().upsert(item.copy(id = existing?.id ?: 0L))
                    } else {
                        existing.id
                    }
                    diaryIdByUuid[item.syncUuid] = id
                }

                for (item in payload.diaryPhotos) {
                    val existing = db.diaryPhotoDao().getBySyncUuid(item.syncUuid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        val pid = diaryIdByUuid[item.diaryUuid]
                            ?: db.diaryDao().getBySyncUuid(item.diaryUuid)?.id
                            ?: item.diaryId
                        db.diaryPhotoDao().upsert(item.copy(id = existing?.id ?: 0L, diaryId = pid))
                    }
                }

                for (item in payload.wishes) {
                    val existing = db.wishDao().getBySyncUuid(item.syncUuid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.wishDao().upsert(item.copy(id = existing?.id ?: 0L))
                    }
                }

                val tripIdByUuid = mutableMapOf<String, Long>()
                for (item in payload.trips) {
                    val existing = db.tripDao().getBySyncUuid(item.syncUuid)
                    val id = if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.tripDao().upsert(item.copy(id = existing?.id ?: 0L))
                    } else {
                        existing.id
                    }
                    tripIdByUuid[item.syncUuid] = id
                }

                for (item in payload.tripItems) {
                    val existing = db.tripItemDao().getBySyncUuid(item.syncUuid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        val pid = tripIdByUuid[item.tripUuid]
                            ?: db.tripDao().getBySyncUuid(item.tripUuid)?.id
                            ?: item.tripId
                        db.tripItemDao().upsert(item.copy(id = existing?.id ?: 0L, tripId = pid))
                    }
                }

                for (item in payload.notifications) {
                    val existing = db.notificationDao().getBySyncUuid(item.syncUuid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.notificationDao().upsert(item.copy(id = existing?.id ?: 0L))
                    }
                }

                val periodIdByUuid = mutableMapOf<String, Long>()
                for (item in payload.cycle2Periods) {
                    val existing = db.cycle2PeriodDao().getBySyncUuid(item.syncUuid)
                    val id = if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.cycle2PeriodDao().upsert(item.copy(id = existing?.id ?: 0L))
                    } else {
                        existing.id
                    }
                    periodIdByUuid[item.syncUuid] = id
                }

                for (item in payload.cycle2DayNotes) {
                    val existing = db.cycle2DayNoteDao().getBySyncUuid(item.syncUuid)
                        ?: db.cycle2DayNoteDao().getByUidAndDate(item.uid, item.date)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.cycle2DayNoteDao().upsert(item.copy(syncUuid = existing?.syncUuid ?: item.syncUuid))
                    }
                }

                for (item in payload.cycle2Bbt) {
                    val existing = db.cycle2BbtDao().getBySyncUuid(item.syncUuid)
                        ?: db.cycle2BbtDao().getByUidAndDate(item.uid, item.date)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.cycle2BbtDao().upsert(item.copy(syncUuid = existing?.syncUuid ?: item.syncUuid))
                    }
                }

                for (item in payload.cycle2Proposals) {
                    val existing = db.cycle2ProposalDao().getBySyncUuid(item.syncUuid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        val pid = item.periodUuid?.let {
                            periodIdByUuid[it] ?: db.cycle2PeriodDao().getBySyncUuid(it)?.id
                        } ?: item.periodId
                        db.cycle2ProposalDao().upsert(item.copy(id = existing?.id ?: 0L, periodId = pid))
                    }
                }

                for (item in payload.cycle2RecordSources) {
                    val existing = db.cycle2RecordSourceDao().getBySyncUuid(item.syncUuid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        val pid = periodIdByUuid[item.periodUuid]
                            ?: db.cycle2PeriodDao().getBySyncUuid(item.periodUuid)?.id
                            ?: item.periodId
                        db.cycle2RecordSourceDao().upsert(item.copy(periodId = pid))
                    }
                }

                for (item in payload.cycle2Settings) {
                    val existing = db.cycle2SettingsDao().getByUid(item.uid)
                    if (existing == null || item.updatedAt >= existing.updatedAt) {
                        db.cycle2SettingsDao().upsert(item)
                    }
                }

                if (payload.meta.isNotEmpty()) {
                    db.metaDao().putAll(payload.meta)
                }

                payload.events.size + payload.eventOverrides.size + payload.comments.size +
                    payload.anniversaries.size + payload.diaries.size + payload.diaryPhotos.size +
                    payload.wishes.size + payload.trips.size + payload.tripItems.size +
                    payload.notifications.size + payload.cycle2Periods.size +
                    payload.cycle2DayNotes.size + payload.cycle2Bbt.size +
                    payload.cycle2Proposals.size + payload.cycle2RecordSources.size +
                    payload.cycle2Settings.size
            }

            restorePublicPrefs(payload.prefs)

            BackupResult(
                ok = true,
                recordCount = restoredCount,
                photoCount = photoCount,
                message = "已恢复 $restoredCount 条记录和 $photoCount 个媒体文件"
            )
        } catch (e: Exception) {
            BackupResult(false, message = "导入失败：${e.message}")
        }
    }

    private fun restorePublicPrefs(map: Map<String, Any>) {
        (map["nameA"] as? String)?.takeIf { it.isNotBlank() }?.let { prefs.nameA = it }
        (map["nameB"] as? String)?.takeIf { it.isNotBlank() }?.let { prefs.nameB = it }
        (map["week1"] as? String)?.takeIf { it.isNotBlank() }?.let { prefs.week1 = it }
        (map["windowStart"] as? Number)?.let { prefs.windowStart = it.toInt() }
        (map["windowEnd"] as? Number)?.let { prefs.windowEnd = it.toInt() }
        (map["minGap"] as? Number)?.let { prefs.minGap = it.toInt() }
        (map["hiddenFeaturesA"] as? String)?.let { prefs.hiddenFeaturesA = it }
        (map["hiddenFeaturesB"] as? String)?.let { prefs.hiddenFeaturesB = it }
        (map["syncCycleData"] as? Boolean)?.let { prefs.syncCycleData = it }
        (map["llmApiBase"] as? String)?.let { prefs.llmApiBase = it }
        (map["llmModel"] as? String)?.takeIf { it.isNotBlank() }?.let { prefs.llmModel = it }
        (map["llmApiKey"] as? String)?.takeIf { it.isNotBlank() }?.let { prefs.llmApiKey = it }
    }

    companion object {
        private const val DATA_JSON_ENTRY = "data.json"
        private const val PHOTOS_PREFIX = "photos/"
    }
}

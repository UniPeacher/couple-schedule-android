package com.unipeacher.schedule.local.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface EventDao {
    @Query("SELECT * FROM events WHERE deleted = 0 ORDER BY tstart, id")
    fun getAllActive(): List<EventEntity>

    @Query("SELECT * FROM events ORDER BY tstart, id")
    fun getAll(): List<EventEntity>

    @Query("SELECT * FROM events WHERE id = :id LIMIT 1")
    fun getById(id: Long): EventEntity?

    @Query("SELECT * FROM events WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): EventEntity?

    @Query("SELECT * FROM events WHERE deleted = 0 AND uid IN (:uids) ORDER BY tstart, id")
    fun getActiveByUids(uids: List<String>): List<EventEntity>

    @Query("SELECT COUNT(*) FROM events WHERE deleted = 0")
    fun countActive(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: EventEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<EventEntity>): List<Long>

    @Update
    fun update(entity: EventEntity)

    @Query("UPDATE events SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("UPDATE events SET deleted = 1, updatedAt = :updatedAt WHERE syncUuid = :uuid")
    fun softDeleteByUuid(uuid: String, updatedAt: Long)

    @Query("DELETE FROM events")
    fun clearAll()
}

@Dao
interface EventOverrideDao {
    @Query("SELECT * FROM event_overrides WHERE deleted = 0")
    fun getAllActive(): List<EventOverrideEntity>

    @Query("SELECT * FROM event_overrides")
    fun getAll(): List<EventOverrideEntity>

    @Query("SELECT * FROM event_overrides WHERE id = :id LIMIT 1")
    fun getById(id: Long): EventOverrideEntity?

    @Query("SELECT * FROM event_overrides WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): EventOverrideEntity?

    @Query("SELECT * FROM event_overrides WHERE deleted = 0 AND eventId = :eventId")
    fun getActiveByEventId(eventId: Long): List<EventOverrideEntity>

    @Query("SELECT * FROM event_overrides WHERE deleted = 0 AND eventId = :eventId AND origDate = :origDate LIMIT 1")
    fun getActiveByEventAndDate(eventId: Long, origDate: String): EventOverrideEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: EventOverrideEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<EventOverrideEntity>)

    @Query("UPDATE event_overrides SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("UPDATE event_overrides SET deleted = 1, updatedAt = :updatedAt WHERE eventId = :eventId AND origDate = :origDate")
    fun softDeleteByEventAndDate(eventId: Long, origDate: String, updatedAt: Long)

    @Query("DELETE FROM event_overrides")
    fun clearAll()
}

@Dao
interface CommentDao {
    @Query("SELECT * FROM comments WHERE deleted = 0 ORDER BY id ASC")
    fun getAllActive(): List<CommentEntity>

    @Query("SELECT * FROM comments WHERE id = :id LIMIT 1")
    fun getById(id: Long): CommentEntity?

    @Query("SELECT * FROM comments WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): CommentEntity?

    @Query("SELECT * FROM comments WHERE deleted = 0 AND eventId = :eventId AND (date = :date OR date = '') ORDER BY id ASC")
    fun getActiveForEvent(eventId: Long, date: String): List<CommentEntity>

    @Query("SELECT * FROM comments WHERE deleted = 0 AND (date = '' OR (date >= :startIso AND date <= :endIso))")
    fun getActiveInDateRange(startIso: String, endIso: String): List<CommentEntity>

    @Query("SELECT * FROM comments WHERE deleted = 0 AND created >= :startTs AND created <= :endTs ORDER BY id ASC")
    fun getActiveByCreatedRange(startTs: String, endTs: String): List<CommentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: CommentEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<CommentEntity>)

    @Query("UPDATE comments SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("DELETE FROM comments")
    fun clearAll()
}

@Dao
interface AnniversaryDao {
    @Query("SELECT * FROM anniversaries WHERE deleted = 0 ORDER BY date ASC, id ASC")
    fun getAllActive(): List<AnniversaryEntity>

    @Query("SELECT * FROM anniversaries WHERE id = :id LIMIT 1")
    fun getById(id: Long): AnniversaryEntity?

    @Query("SELECT * FROM anniversaries WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): AnniversaryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: AnniversaryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<AnniversaryEntity>)

    @Query("UPDATE anniversaries SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("DELETE FROM anniversaries")
    fun clearAll()
}

@Dao
interface DiaryDao {
    @Query("SELECT * FROM diaries WHERE deleted = 0 ORDER BY date DESC, id DESC")
    fun getAllActive(): List<DiaryEntity>

    @Query("SELECT * FROM diaries WHERE id = :id LIMIT 1")
    fun getById(id: Long): DiaryEntity?

    @Query("SELECT * FROM diaries WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): DiaryEntity?

    @Query("SELECT * FROM diaries WHERE deleted = 0 AND date >= :startIso AND date <= :endIso ORDER BY date ASC, id ASC")
    fun getActiveInRange(startIso: String, endIso: String): List<DiaryEntity>

    @Query("SELECT MIN(date) FROM diaries WHERE deleted = 0")
    fun getEarliestDate(): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: DiaryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<DiaryEntity>)

    @Query("UPDATE diaries SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("DELETE FROM diaries")
    fun clearAll()
}

@Dao
interface DiaryPhotoDao {
    @Query("SELECT * FROM diary_photos WHERE deleted = 0 ORDER BY sortOrder ASC, id ASC")
    fun getAllActive(): List<DiaryPhotoEntity>

    @Query("SELECT * FROM diary_photos WHERE id = :id LIMIT 1")
    fun getById(id: Long): DiaryPhotoEntity?

    @Query("SELECT * FROM diary_photos WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): DiaryPhotoEntity?

    @Query("SELECT * FROM diary_photos WHERE deleted = 0 AND diaryId = :diaryId ORDER BY sortOrder ASC, id ASC")
    fun getActiveByDiaryId(diaryId: Long): List<DiaryPhotoEntity>

    @Query("SELECT * FROM diary_photos WHERE deleted = 0 AND diaryUuid = :diaryUuid ORDER BY sortOrder ASC, id ASC")
    fun getActiveByDiaryUuid(diaryUuid: String): List<DiaryPhotoEntity>

    @Query("SELECT * FROM diary_photos WHERE deleted = 0 AND (fileName = :name OR thumbName = :name OR liveVideo = :name OR livePreview = :name) LIMIT 1")
    fun findByFileName(name: String): DiaryPhotoEntity?

    @Query("UPDATE diary_photos SET remoteUploaded = :uploaded WHERE syncUuid = :uuid")
    fun setRemoteUploaded(uuid: String, uploaded: Boolean)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: DiaryPhotoEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<DiaryPhotoEntity>)

    @Query("UPDATE diary_photos SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("DELETE FROM diary_photos")
    fun clearAll()
}

@Dao
interface WishDao {
    @Query("SELECT * FROM wishes WHERE deleted = 0 ORDER BY isDone ASC, priority DESC, id DESC")
    fun getAllActive(): List<WishEntity>

    @Query("SELECT * FROM wishes WHERE id = :id LIMIT 1")
    fun getById(id: Long): WishEntity?

    @Query("SELECT * FROM wishes WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): WishEntity?

    @Query("SELECT * FROM wishes WHERE deleted = 0 AND isDone = 1 AND doneAt LIKE :prefix ORDER BY doneAt ASC")
    fun getDoneByMonthPrefix(prefix: String): List<WishEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: WishEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<WishEntity>)

    @Query("UPDATE wishes SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("DELETE FROM wishes")
    fun clearAll()
}

@Dao
interface TripDao {
    @Query("SELECT * FROM trips WHERE deleted = 0 ORDER BY id DESC")
    fun getAllActive(): List<TripEntity>

    @Query("SELECT * FROM trips WHERE id = :id LIMIT 1")
    fun getById(id: Long): TripEntity?

    @Query("SELECT * FROM trips WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): TripEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: TripEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<TripEntity>)

    @Query("UPDATE trips SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("DELETE FROM trips")
    fun clearAll()
}

@Dao
interface TripItemDao {
    @Query("SELECT * FROM trip_items WHERE deleted = 0 ORDER BY category, sortOrder, id")
    fun getAllActive(): List<TripItemEntity>

    @Query("SELECT * FROM trip_items WHERE id = :id LIMIT 1")
    fun getById(id: Long): TripItemEntity?

    @Query("SELECT * FROM trip_items WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): TripItemEntity?

    @Query("SELECT * FROM trip_items WHERE deleted = 0 AND tripId = :tripId ORDER BY category, sortOrder, id")
    fun getActiveByTripId(tripId: Long): List<TripItemEntity>

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM trip_items WHERE deleted = 0 AND tripId = :tripId AND category = :category")
    fun maxSortOrder(tripId: Long, category: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: TripItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<TripItemEntity>)

    @Query("UPDATE trip_items SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("UPDATE trip_items SET deleted = 1, updatedAt = :updatedAt WHERE tripId = :tripId")
    fun softDeleteByTripId(tripId: Long, updatedAt: Long)

    @Query("DELETE FROM trip_items")
    fun clearAll()
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications WHERE deleted = 0 AND targetUid = :uid ORDER BY id DESC LIMIT :limit")
    fun getActiveForUser(uid: String, limit: Int = 100): List<NotificationEntity>

    @Query("SELECT * FROM notifications WHERE deleted = 0 ORDER BY id DESC")
    fun getAllActive(): List<NotificationEntity>

    @Query("SELECT * FROM notifications WHERE id = :id LIMIT 1")
    fun getById(id: Long): NotificationEntity?

    @Query("SELECT * FROM notifications WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): NotificationEntity?

    @Query("SELECT COUNT(*) FROM notifications WHERE deleted = 0 AND targetUid = :uid AND isRead = 0")
    fun countUnread(uid: String): Int

    @Query("UPDATE notifications SET isRead = 1, updatedAt = :updatedAt WHERE targetUid = :uid AND isRead = 0 AND deleted = 0")
    fun markAllRead(uid: String, updatedAt: Long)

    @Query("UPDATE notifications SET isRead = 1, updatedAt = :updatedAt WHERE id = :id AND deleted = 0")
    fun markRead(id: Long, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: NotificationEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<NotificationEntity>)

    @Query("UPDATE notifications SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("DELETE FROM notifications")
    fun clearAll()
}

@Dao
interface Cycle2PeriodDao {
    @Query("SELECT * FROM cycle2_periods WHERE deleted = 0 ORDER BY startDate DESC, id DESC")
    fun getAllActive(): List<Cycle2PeriodEntity>

    @Query("SELECT * FROM cycle2_periods WHERE deleted = 0 AND uid = :uid ORDER BY startDate DESC, id DESC")
    fun getActiveByUid(uid: String): List<Cycle2PeriodEntity>

    @Query("SELECT * FROM cycle2_periods WHERE id = :id LIMIT 1")
    fun getById(id: Long): Cycle2PeriodEntity?

    @Query("SELECT * FROM cycle2_periods WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): Cycle2PeriodEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: Cycle2PeriodEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<Cycle2PeriodEntity>)

    @Query("UPDATE cycle2_periods SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("UPDATE cycle2_periods SET deleted = 1, updatedAt = :updatedAt WHERE uid = :uid")
    fun softDeleteAllByUid(uid: String, updatedAt: Long)

    @Query("DELETE FROM cycle2_periods")
    fun clearAll()
}

@Dao
interface Cycle2DayNoteDao {
    @Query("SELECT * FROM cycle2_day_notes WHERE deleted = 0 ORDER BY date DESC")
    fun getAllActive(): List<Cycle2DayNoteEntity>

    @Query("SELECT * FROM cycle2_day_notes WHERE deleted = 0 AND uid = :uid ORDER BY date DESC")
    fun getActiveByUid(uid: String): List<Cycle2DayNoteEntity>

    @Query("SELECT * FROM cycle2_day_notes WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): Cycle2DayNoteEntity?

    @Query("SELECT * FROM cycle2_day_notes WHERE uid = :uid AND date = :date LIMIT 1")
    fun getByUidAndDate(uid: String, date: String): Cycle2DayNoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: Cycle2DayNoteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<Cycle2DayNoteEntity>)

    @Query("UPDATE cycle2_day_notes SET deleted = 1, updatedAt = :updatedAt WHERE uid = :uid AND date = :date")
    fun softDeleteByUidAndDate(uid: String, date: String, updatedAt: Long)

    @Query("UPDATE cycle2_day_notes SET deleted = 1, updatedAt = :updatedAt WHERE uid = :uid")
    fun softDeleteAllByUid(uid: String, updatedAt: Long)

    @Query("DELETE FROM cycle2_day_notes")
    fun clearAll()
}

@Dao
interface Cycle2BbtDao {
    @Query("SELECT * FROM cycle2_bbt WHERE deleted = 0 ORDER BY date ASC")
    fun getAllActive(): List<Cycle2BbtEntity>

    @Query("SELECT * FROM cycle2_bbt WHERE deleted = 0 AND uid = :uid ORDER BY date ASC")
    fun getActiveByUid(uid: String): List<Cycle2BbtEntity>

    @Query("SELECT * FROM cycle2_bbt WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): Cycle2BbtEntity?

    @Query("SELECT * FROM cycle2_bbt WHERE uid = :uid AND date = :date LIMIT 1")
    fun getByUidAndDate(uid: String, date: String): Cycle2BbtEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: Cycle2BbtEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<Cycle2BbtEntity>)

    @Query("UPDATE cycle2_bbt SET deleted = 1, updatedAt = :updatedAt WHERE uid = :uid AND date = :date")
    fun softDeleteByUidAndDate(uid: String, date: String, updatedAt: Long)

    @Query("UPDATE cycle2_bbt SET deleted = 1, updatedAt = :updatedAt WHERE uid = :uid")
    fun softDeleteAllByUid(uid: String, updatedAt: Long)

    @Query("DELETE FROM cycle2_bbt")
    fun clearAll()
}

@Dao
interface Cycle2ProposalDao {
    @Query("SELECT * FROM cycle2_proposals WHERE deleted = 0 ORDER BY id DESC")
    fun getAllActive(): List<Cycle2ProposalEntity>

    @Query("SELECT * FROM cycle2_proposals WHERE deleted = 0 AND status = 'pending' AND (uid = :uid OR authorUid = :uid) ORDER BY id DESC")
    fun getPendingForUid(uid: String): List<Cycle2ProposalEntity>

    @Query("SELECT * FROM cycle2_proposals WHERE id = :id LIMIT 1")
    fun getById(id: Long): Cycle2ProposalEntity?

    @Query("SELECT * FROM cycle2_proposals WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): Cycle2ProposalEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: Cycle2ProposalEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<Cycle2ProposalEntity>)

    @Query("UPDATE cycle2_proposals SET deleted = 1, updatedAt = :updatedAt WHERE id = :id")
    fun softDeleteById(id: Long, updatedAt: Long)

    @Query("DELETE FROM cycle2_proposals")
    fun clearAll()
}

@Dao
interface Cycle2RecordSourceDao {
    @Query("SELECT * FROM cycle2_record_sources WHERE deleted = 0")
    fun getAllActive(): List<Cycle2RecordSourceEntity>

    @Query("SELECT * FROM cycle2_record_sources WHERE deleted = 0 AND uid = :uid")
    fun getActiveByUid(uid: String): List<Cycle2RecordSourceEntity>

    @Query("SELECT * FROM cycle2_record_sources WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): Cycle2RecordSourceEntity?

    @Query("SELECT * FROM cycle2_record_sources WHERE periodUuid = :periodUuid LIMIT 1")
    fun getByPeriodUuid(periodUuid: String): Cycle2RecordSourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: Cycle2RecordSourceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<Cycle2RecordSourceEntity>)

    @Query("UPDATE cycle2_record_sources SET deleted = 1, updatedAt = :updatedAt WHERE periodId = :periodId AND uid = :uid")
    fun softDeleteByPeriod(periodId: Long, uid: String, updatedAt: Long)

    @Query("DELETE FROM cycle2_record_sources")
    fun clearAll()
}

@Dao
interface Cycle2SettingsDao {
    @Query("SELECT * FROM cycle2_settings WHERE deleted = 0")
    fun getAllActive(): List<Cycle2SettingsEntity>

    @Query("SELECT * FROM cycle2_settings WHERE uid = :uid LIMIT 1")
    fun getByUid(uid: String): Cycle2SettingsEntity?

    @Query("SELECT * FROM cycle2_settings WHERE syncUuid = :uuid LIMIT 1")
    fun getBySyncUuid(uuid: String): Cycle2SettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: Cycle2SettingsEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsertAll(entities: List<Cycle2SettingsEntity>)

    @Query("UPDATE cycle2_settings SET deleted = 1, updatedAt = :updatedAt WHERE uid = :uid")
    fun softDeleteByUid(uid: String, updatedAt: Long)

    @Query("DELETE FROM cycle2_settings")
    fun clearAll()
}

@Dao
interface MetaDao {
    @Query("SELECT * FROM meta")
    fun getAll(): List<MetaEntity>

    @Query("SELECT value FROM meta WHERE key = :key LIMIT 1")
    fun getValue(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(entity: MetaEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun putAll(entities: List<MetaEntity>)

    @Query("DELETE FROM meta WHERE key = :key")
    fun delete(key: String)

    @Query("DELETE FROM meta")
    fun clearAll()
}

@Dao
interface SummaryCacheDao {
    @Query("SELECT * FROM summary_cache")
    fun getAll(): List<SummaryCacheEntity>

    @Query("SELECT * FROM summary_cache WHERE cacheKey = :cacheKey LIMIT 1")
    fun get(cacheKey: String): SummaryCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(entity: SummaryCacheEntity)

    @Query("DELETE FROM summary_cache WHERE cacheKey = :cacheKey")
    fun delete(cacheKey: String)

    @Query("DELETE FROM summary_cache")
    fun clearAll()
}

@Dao
interface SyncOutboxDao {
    @Query("SELECT * FROM sync_outbox ORDER BY createdAt ASC LIMIT :limit")
    fun getPending(limit: Int = 50): List<SyncOutboxEntity>

    @Query("SELECT COUNT(*) FROM sync_outbox")
    fun countPending(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: SyncOutboxEntity)

    @Query("DELETE FROM sync_outbox WHERE opId IN (:opIds)")
    fun deleteByIds(opIds: List<String>)

    @Query("UPDATE sync_outbox SET retryCount = retryCount + 1 WHERE opId = :opId")
    fun incrementRetry(opId: String)

    @Query("DELETE FROM sync_outbox WHERE tableName = :tableName AND recordId = :recordId AND opId != :keepOpId")
    fun pruneSuperseded(tableName: String, recordId: String, keepOpId: String)

    @Query("DELETE FROM sync_outbox")
    fun clearAll()
}

@Dao
interface SyncMediaQueueDao {
    @Query("SELECT * FROM sync_media_queue ORDER BY createdAt ASC LIMIT :limit")
    fun getPending(limit: Int = 20): List<SyncMediaQueueEntity>

    @Query("SELECT * FROM sync_media_queue WHERE mediaKey = :mediaKey LIMIT 1")
    fun getByKey(mediaKey: String): SyncMediaQueueEntity?

    @Query("SELECT COUNT(*) FROM sync_media_queue")
    fun countPending(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: SyncMediaQueueEntity)

    @Query("DELETE FROM sync_media_queue WHERE mediaKey = :mediaKey")
    fun deleteByKey(mediaKey: String)

    @Query("UPDATE sync_media_queue SET retryCount = retryCount + 1 WHERE mediaKey = :mediaKey")
    fun incrementRetry(mediaKey: String)

    @Query("DELETE FROM sync_media_queue")
    fun clearAll()
}

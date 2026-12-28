package com.unipeacher.schedule.local.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "events",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["uid", "repeat", "weekday", "date"])
    ]
)
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val uid: String,
    val title: String,
    val location: String = "",
    val note: String = "",
    val repeat: String = "weekly",
    val weekday: Int? = null,
    val date: String = "",
    val tstart: String,
    val tend: String,
    val weekSpec: String = "",
    val endDate: String = "",
    val weekdays: String = "",
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "event_overrides",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["eventId", "origDate"]),
        Index(value = ["eventUuid", "origDate"])
    ]
)
data class EventOverrideEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val eventUuid: String,
    val eventId: Long,
    val origDate: String,
    val action: String,
    val newDate: String = "",
    val title: String = "",
    val location: String = "",
    val note: String = "",
    val tstart: String = "",
    val tend: String = "",
    val created: String,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "comments",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["eventId", "date", "created"]),
        Index(value = ["eventUuid"])
    ]
)
data class CommentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val eventUuid: String,
    val eventId: Long,
    val uid: String,
    val text: String,
    val created: String,
    val date: String = "",
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "anniversaries",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["date"])
    ]
)
data class AnniversaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val title: String,
    val date: String,
    val targetType: String = "love",
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "diaries",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["date", "id"])
    ]
)
data class DiaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val date: String,
    val title: String,
    val location: String = "",
    val mood: String = "",
    val weather: String = "",
    val content: String = "",
    val authorUid: String,
    val createdAt: String,
    val category: String = "",
    val extraCategories: String = "[]",
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "diary_photos",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["diaryId", "sortOrder"]),
        Index(value = ["diaryUuid"])
    ]
)
data class DiaryPhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val diaryUuid: String,
    val diaryId: Long,
    val fileName: String,
    val thumbName: String = "",
    val liveVideo: String = "",
    val livePreview: String = "",
    val sortOrder: Int = 0,
    val remoteUploaded: Boolean = false,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "wishes",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["isDone", "priority", "id"])
    ]
)
data class WishEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val creatorUid: String,
    val title: String,
    val category: String = "life",
    val priority: Int = 0,
    val note: String = "",
    val isDone: Boolean = false,
    val doneAt: String = "",
    val createdAt: String,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "trips",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["startDate", "id"])
    ]
)
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val title: String,
    val destination: String = "",
    val startDate: String = "",
    val endDate: String = "",
    val createdBy: String,
    val createdAt: String,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "trip_items",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["tripId", "category", "sortOrder"]),
        Index(value = ["tripUuid"])
    ]
)
data class TripItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val tripUuid: String,
    val tripId: Long,
    val category: String = "other",
    val name: String,
    val qty: String = "",
    val note: String = "",
    val isPacked: Boolean = false,
    val sortOrder: Int = 0,
    val qtyA: String = "",
    val qtyB: String = "",
    val packedA: Boolean = false,
    val packedB: Boolean = false,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "notifications",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["targetUid", "isRead", "id"])
    ]
)
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val targetUid: String,
    val title: String,
    val content: String,
    val isRead: Boolean = false,
    val createdAt: String,
    val targetAction: String = "",
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "cycle2_periods",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["uid", "startDate"])
    ]
)
data class Cycle2PeriodEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val uid: String,
    val startDate: String,
    val endDate: String? = null,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "cycle2_day_notes",
    indices = [
        Index(value = ["uid", "date"], unique = true)
    ]
)
data class Cycle2DayNoteEntity(
    @PrimaryKey val syncUuid: String,
    val uid: String,
    val date: String,
    val flow: String = "",
    val pain: String = "",
    val symptoms: String = "[]",
    val mood: String = "",
    val note: String = "",
    val activity: String = "",
    val relief: String = "",
    val medication: String = "",
    val effectiveness: String = "",
    val noteShared: Boolean = false,
    val sex: String = "",
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "cycle2_bbt",
    indices = [
        Index(value = ["uid", "date"], unique = true)
    ]
)
data class Cycle2BbtEntity(
    @PrimaryKey val syncUuid: String,
    val uid: String,
    val date: String,
    val tempC: Double,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "cycle2_proposals",
    indices = [
        Index(value = ["syncUuid"], unique = true),
        Index(value = ["uid", "status"])
    ]
)
data class Cycle2ProposalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncUuid: String,
    val uid: String,
    val authorUid: String,
    val periodUuid: String? = null,
    val periodId: Long? = null,
    val baseVersion: String = "",
    val startDate: String,
    val endDate: String? = null,
    val status: String = "pending",
    val createdAt: String,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "cycle2_record_sources",
    indices = [
        Index(value = ["periodUuid"]),
        Index(value = ["periodId"])
    ]
)
data class Cycle2RecordSourceEntity(
    @PrimaryKey val syncUuid: String,
    val periodUuid: String,
    val periodId: Long,
    val uid: String,
    val authorUid: String,
    val confirmedBy: String,
    val proposalUuid: String? = null,
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(
    tableName = "cycle2_settings",
    indices = [
        Index(value = ["syncUuid"], unique = true)
    ]
)
data class Cycle2SettingsEntity(
    @PrimaryKey val uid: String,
    val syncUuid: String,
    val typicalCycle: Int? = null,
    val typicalDuration: Int? = null,
    val predictionEnabled: Boolean = true,
    val remindersEnabled: Boolean = false,
    val reminderDays: Int = 2,
    val shareActual: Boolean = false,
    val sharePrediction: Boolean = false,
    val shareSince: String = "",
    val shareWith: String = "",
    val updatedAt: Long,
    val deleted: Boolean = false
)

@Entity(tableName = "meta")
data class MetaEntity(
    @PrimaryKey val key: String,
    val value: String
)

@Entity(tableName = "summary_cache")
data class SummaryCacheEntity(
    @PrimaryKey val cacheKey: String,
    val summaryJson: String,
    val updatedAt: Long
)

@Entity(
    tableName = "sync_outbox",
    indices = [
        Index(value = ["tableName", "recordId"]),
        Index(value = ["createdAt"])
    ]
)
data class SyncOutboxEntity(
    @PrimaryKey val opId: String,
    val tableName: String,
    val recordId: String,
    val updatedAt: Long,
    val deleted: Boolean = false,
    val payloadJson: String,
    val retryCount: Int = 0,
    val createdAt: Long
)

@Entity(
    tableName = "sync_media_queue",
    indices = [
        Index(value = ["action", "createdAt"])
    ]
)
data class SyncMediaQueueEntity(
    @PrimaryKey val mediaKey: String,
    val localPath: String,
    val action: String, // "upload" | "download" | "delete"
    val retryCount: Int = 0,
    val createdAt: Long
)

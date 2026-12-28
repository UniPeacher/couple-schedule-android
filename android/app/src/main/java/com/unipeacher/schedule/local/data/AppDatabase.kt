package com.unipeacher.schedule.local.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import java.util.concurrent.Callable

@Database(
    entities = [
        EventEntity::class,
        EventOverrideEntity::class,
        CommentEntity::class,
        AnniversaryEntity::class,
        DiaryEntity::class,
        DiaryPhotoEntity::class,
        WishEntity::class,
        TripEntity::class,
        TripItemEntity::class,
        NotificationEntity::class,
        Cycle2PeriodEntity::class,
        Cycle2DayNoteEntity::class,
        Cycle2BbtEntity::class,
        Cycle2ProposalEntity::class,
        Cycle2RecordSourceEntity::class,
        Cycle2SettingsEntity::class,
        MetaEntity::class,
        SummaryCacheEntity::class,
        SyncOutboxEntity::class,
        SyncMediaQueueEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun eventDao(): EventDao
    abstract fun eventOverrideDao(): EventOverrideDao
    abstract fun commentDao(): CommentDao
    abstract fun anniversaryDao(): AnniversaryDao
    abstract fun diaryDao(): DiaryDao
    abstract fun diaryPhotoDao(): DiaryPhotoDao
    abstract fun wishDao(): WishDao
    abstract fun tripDao(): TripDao
    abstract fun tripItemDao(): TripItemDao
    abstract fun notificationDao(): NotificationDao
    abstract fun cycle2PeriodDao(): Cycle2PeriodDao
    abstract fun cycle2DayNoteDao(): Cycle2DayNoteDao
    abstract fun cycle2BbtDao(): Cycle2BbtDao
    abstract fun cycle2ProposalDao(): Cycle2ProposalDao
    abstract fun cycle2RecordSourceDao(): Cycle2RecordSourceDao
    abstract fun cycle2SettingsDao(): Cycle2SettingsDao
    abstract fun metaDao(): MetaDao
    abstract fun summaryCacheDao(): SummaryCacheDao
    abstract fun syncOutboxDao(): SyncOutboxDao
    abstract fun syncMediaQueueDao(): SyncMediaQueueDao

    fun <R> inTx(block: () -> R): R = runInTransaction(Callable { block() })

    companion object {
        private const val DB_NAME = "couple_schedule_local.db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DB_NAME
                )
                    .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

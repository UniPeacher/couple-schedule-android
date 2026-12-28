package com.unipeacher.schedule.local

import android.app.Application
import com.unipeacher.schedule.local.data.AppDatabase
import com.unipeacher.schedule.local.data.AppPrefs
import com.unipeacher.schedule.local.notify.DailyDigestWorker
import com.unipeacher.schedule.local.notify.NotificationHelper
import com.unipeacher.schedule.local.notify.ReminderScheduler
import com.unipeacher.schedule.local.sync.CryptoManager
import com.unipeacher.schedule.local.sync.MediaSyncManager
import com.unipeacher.schedule.local.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CoupleScheduleApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var db: AppDatabase
        private set

    lateinit var prefs: AppPrefs
        private set

    val crypto: CryptoManager
        get() = CryptoManager

    lateinit var mediaManager: MediaSyncManager
        private set

    lateinit var syncEngine: SyncEngine
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this

        prefs = AppPrefs(this)
        db = AppDatabase.getInstance(this)
        mediaManager = MediaSyncManager(this, db, prefs)
        syncEngine = SyncEngine(this, db, prefs, mediaManager)

        NotificationHelper.ensureChannels(this)

        syncEngine.onPartnerNotification = { title, body, targetAction ->
            NotificationHelper.showPartnerNotification(this, title, body, targetAction)
        }

        DailyDigestWorker.schedulePeriodic(this)

        appScope.launch {
            ReminderScheduler.scheduleAll(this@CoupleScheduleApp)
        }
    }

    companion object {
        @Volatile
        lateinit var instance: CoupleScheduleApp
            private set

        val db: AppDatabase
            get() = instance.db

        val prefs: AppPrefs
            get() = instance.prefs

        val crypto: CryptoManager
            get() = CryptoManager

        val mediaManager: MediaSyncManager
            get() = instance.mediaManager

        val syncEngine: SyncEngine
            get() = instance.syncEngine
    }
}

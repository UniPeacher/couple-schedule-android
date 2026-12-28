package com.unipeacher.schedule.local.notify

import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.unipeacher.schedule.local.CoupleScheduleApp
import com.unipeacher.schedule.local.data.AppDatabase
import com.unipeacher.schedule.local.data.AppPrefs
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

class DailyDigestWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        return try {
            val prefs = AppPrefs(ctx)
            val db = AppDatabase.getInstance(ctx)

            // 1. Sync catch-up if configured
            if (prefs.isSyncConfigured()) {
                try {
                    val app = ctx as? CoupleScheduleApp
                    app?.syncEngine?.flushAndPull()
                    app?.mediaManager?.processQueue()
                } catch (e: Exception) {
                    Log.w(TAG, "Sync catch-up failed in worker", e)
                }
            }

            // 2. Refresh local alarm schedule
            ReminderScheduler.scheduleAll(ctx)

            // 3. Morning daily digest (once per day after 07:30)
            val cal = Calendar.getInstance()
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val minute = cal.get(Calendar.MINUTE)
            val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
            val digestPrefs = ctx.getSharedPreferences(DIGEST_PREFS, Context.MODE_PRIVATE)
            val lastShown = digestPrefs.getString(KEY_LAST_DIGEST_DATE, "")

            if ((hour > 7 || (hour == 7 && minute >= 30)) && lastShown != todayIso) {
                val pyWeekday = if (cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) 6
                else cal.get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY
                val myEvents = db.eventDao().getAllActive().filter {
                    (it.uid == prefs.myRole || it.uid == "both") &&
                        ((it.repeat == "once" && it.date == todayIso) ||
                            (it.repeat == "weekly" && it.weekday == pyWeekday) ||
                            (it.repeat == "daily" &&
                                (it.date.isBlank() || todayIso >= it.date) &&
                                (it.endDate.isBlank() || todayIso <= it.endDate)))
                }
                val mmdd = todayIso.substring(5)
                val todayAnniv = db.anniversaryDao().getAllActive().filter {
                    it.date.length >= 10 && it.date.substring(5) == mmdd
                }
                val unread = db.notificationDao().countUnread(prefs.myRole)

                if (myEvents.isNotEmpty() || todayAnniv.isNotEmpty() || unread > 0) {
                    val parts = mutableListOf<String>()
                    if (myEvents.isNotEmpty()) parts.add("今日 ${myEvents.size} 项日程")
                    if (todayAnniv.isNotEmpty()) {
                        parts.add(todayAnniv.joinToString("、") { it.title })
                    }
                    if (unread > 0) parts.add("${unread} 条未读消息")
                    NotificationHelper.showNotification(
                        context = ctx,
                        channelId = NotificationHelper.CHANNEL_DIGEST,
                        notificationId = DIGEST_NOTIF_ID,
                        title = "早安，${prefs.nameOf(prefs.myRole)}",
                        body = parts.joinToString(" · "),
                        targetAction = "view:schedule",
                        priority = NotificationCompat.PRIORITY_LOW
                    )
                    digestPrefs.edit().putString(KEY_LAST_DIGEST_DATE, todayIso).apply()
                }
            }

            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "DailyDigestWorker failed", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "DailyDigestWorker"
        private const val WORK_NAME = "couple_schedule_daily_digest"
        private const val DIGEST_PREFS = "couple_schedule_digest_state"
        private const val KEY_LAST_DIGEST_DATE = "last_digest_date"
        private const val DIGEST_NOTIF_ID = 50_001

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<DailyDigestWorker>(6, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}

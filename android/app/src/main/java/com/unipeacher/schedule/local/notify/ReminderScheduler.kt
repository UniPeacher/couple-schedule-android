package com.unipeacher.schedule.local.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.unipeacher.schedule.local.data.AppDatabase
import com.unipeacher.schedule.local.data.AppPrefs
import com.unipeacher.schedule.local.data.EventEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

object ReminderScheduler {
    private const val TAG = "ReminderScheduler"
    const val ACTION_REMINDER = "com.unipeacher.schedule.local.ACTION_REMINDER"
    const val ACTION_RESCHEDULE = "com.unipeacher.schedule.local.ACTION_RESCHEDULE"

    const val EXTRA_NOTIF_ID = "extra_notif_id"
    const val EXTRA_CHANNEL_ID = "extra_channel_id"
    const val EXTRA_TITLE = "extra_title"
    const val EXTRA_BODY = "extra_body"
    const val EXTRA_TARGET_ACTION = "extra_target_action"

    private const val EVENT_LEAD_MINUTES = 15
    private const val MAX_EVENT_ALARMS = 30
    private const val REQ_CODE_BASE_EVENT = 10_000
    private const val REQ_CODE_BASE_ANNIV = 20_000
    private const val REQ_CODE_BASE_CYCLE = 30_000
    private const val REQ_CODE_MIDNIGHT_RESCHEDULE = 40_001

    private val dateFmt: SimpleDateFormat
        get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun scheduleAll(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val db = AppDatabase.getInstance(context)
        val prefs = AppPrefs(context)
        val now = System.currentTimeMillis()

        scheduleEventReminders(context, alarmManager, db, prefs, now)
        scheduleAnniversaryReminders(context, alarmManager, db, now)
        scheduleCycleReminders(context, alarmManager, db, prefs, now)
        scheduleDailyReschedule(context, alarmManager, now)
    }

    private fun scheduleEventReminders(
        context: Context,
        alarmManager: AlarmManager,
        db: AppDatabase,
        prefs: AppPrefs,
        now: Long
    ) {
        val events = try {
            db.eventDao().getAllActive().filter { it.uid == prefs.myRole || it.uid == "both" }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load events for reminders", e)
            return
        }

        val todayCal = Calendar.getInstance()
        val tomorrowCal = (todayCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val candidates = mutableListOf<Triple<Long, EventEntity, String>>()

        for (dayCal in listOf(todayCal, tomorrowCal)) {
            val dateIso = dateFmt.format(dayCal.time)
            val pyWeekday = toPythonWeekday(dayCal.get(Calendar.DAY_OF_WEEK))
            for (ev in events) {
                if (!occursOnDate(ev, dateIso, pyWeekday, prefs.week1)) continue
                val startMillis = parseDateTimeMillis(dateIso, ev.tstart) ?: continue
                val triggerAt = startMillis - EVENT_LEAD_MINUTES * 60_000L
                if (triggerAt > now + 5_000L) {
                    candidates.add(Triple(triggerAt, ev, dateIso))
                }
            }
        }

        candidates.sortBy { it.first }
        candidates.take(MAX_EVENT_ALARMS).forEachIndexed { idx, (triggerAt, ev, _) ->
            val reqCode = REQ_CODE_BASE_EVENT + idx
            val loc = if (ev.location.isNotBlank()) " · ${ev.location}" else ""
            scheduleAlarm(
                context = context,
                alarmManager = alarmManager,
                requestCode = reqCode,
                triggerAtMillis = triggerAt,
                channelId = NotificationHelper.CHANNEL_EVENTS,
                title = "日程即将开始：${ev.title}",
                body = "${ev.tstart}-${ev.tend}${loc}（提前 ${EVENT_LEAD_MINUTES} 分钟提醒）",
                targetAction = "view:schedule"
            )
        }
    }

    private fun scheduleAnniversaryReminders(
        context: Context,
        alarmManager: AlarmManager,
        db: AppDatabase,
        now: Long
    ) {
        val list = try {
            db.anniversaryDao().getAllActive()
        } catch (_: Exception) {
            return
        }
        val calNow = Calendar.getInstance()
        var idx = 0
        for (anniv in list) {
            if (idx >= 20) break
            val nextDateCal = nextAnnualOccurrence(anniv.date, calNow) ?: continue
            // 09:00 on the day
            val dayTrigger = (nextDateCal.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 9)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

            if (dayTrigger > now + 5_000L && dayTrigger - now < 35L * 86_400_000L) {
                scheduleAlarm(
                    context = context,
                    alarmManager = alarmManager,
                    requestCode = REQ_CODE_BASE_ANNIV + idx * 2,
                    triggerAtMillis = dayTrigger,
                    channelId = NotificationHelper.CHANNEL_ANNIV,
                    title = "今天是${anniv.title}",
                    body = "记得给彼此一个温暖的小仪式感哦。",
                    targetAction = "view:anniversary"
                )
            }

            val eveTrigger = dayTrigger - 86_400_000L
            if (eveTrigger > now + 5_000L && eveTrigger - now < 35L * 86_400_000L) {
                scheduleAlarm(
                    context = context,
                    alarmManager = alarmManager,
                    requestCode = REQ_CODE_BASE_ANNIV + idx * 2 + 1,
                    triggerAtMillis = eveTrigger,
                    channelId = NotificationHelper.CHANNEL_ANNIV,
                    title = "明天是${anniv.title}",
                    body = "提前一天温柔提醒，别忘啦。",
                    targetAction = "view:anniversary"
                )
            }
            idx++
        }
    }

    private fun scheduleCycleReminders(
        context: Context,
        alarmManager: AlarmManager,
        db: AppDatabase,
        prefs: AppPrefs,
        now: Long
    ) {
        val allSettings = try {
            db.cycle2SettingsDao().getAllActive()
        } catch (_: Exception) {
            return
        }
        val myUid = prefs.myRole
        var idx = 0
        for (setting in allSettings) {
            if (!setting.remindersEnabled) continue
            if (setting.uid != myUid && setting.shareWith != myUid) continue
            val latest = db.cycle2PeriodDao().getActiveByUid(setting.uid).firstOrNull() ?: continue
            val cycleLen = setting.typicalCycle ?: 28
            val remindDays = setting.reminderDays.coerceIn(0, 7)

            val startDate = parseDate(latest.startDate) ?: continue
            val predicted = (startDate.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, cycleLen - remindDays)
                set(Calendar.HOUR_OF_DAY, 9)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val triggerAt = predicted.timeInMillis
            if (triggerAt > now + 5_000L && triggerAt - now < 45L * 86_400_000L) {
                val isSelf = setting.uid == myUid
                val title = if (isSelf) "私人周期提醒" else "温柔关照提醒"
                val body = if (isSelf) {
                    "根据已有记录，近期可能进入新一轮周期，注意休息保暖。"
                } else {
                    "对方近期可能临近生理期，多一点关心和照顾吧。"
                }
                scheduleAlarm(
                    context = context,
                    alarmManager = alarmManager,
                    requestCode = REQ_CODE_BASE_CYCLE + idx,
                    triggerAtMillis = triggerAt,
                    channelId = NotificationHelper.CHANNEL_CYCLE,
                    title = title,
                    body = body,
                    targetAction = "view:cycle2"
                )
                idx++
            }
        }
    }

    private fun scheduleDailyReschedule(
        context: Context,
        alarmManager: AlarmManager,
        now: Long
    ) {
        val nextMorning = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 15)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        if (nextMorning <= now) return

        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ACTION_RESCHEDULE
        }
        val pi = PendingIntent.getBroadcast(
            context,
            REQ_CODE_MIDNIGHT_RESCHEDULE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        setSafeAlarm(alarmManager, nextMorning, pi)
    }

    private fun scheduleAlarm(
        context: Context,
        alarmManager: AlarmManager,
        requestCode: Int,
        triggerAtMillis: Long,
        channelId: String,
        title: String,
        body: String,
        targetAction: String
    ) {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = ACTION_REMINDER
            putExtra(EXTRA_NOTIF_ID, requestCode)
            putExtra(EXTRA_CHANNEL_ID, channelId)
            putExtra(EXTRA_TITLE, title)
            putExtra(EXTRA_BODY, body)
            putExtra(EXTRA_TARGET_ACTION, targetAction)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        setSafeAlarm(alarmManager, triggerAtMillis, pi)
    }

    private fun setSafeAlarm(
        alarmManager: AlarmManager,
        triggerAtMillis: Long,
        pendingIntent: PendingIntent
    ) {
        try {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Exact alarm denied, falling back to inexact alarm", e)
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        }
    }

    private fun occursOnDate(
        ev: EventEntity,
        dateIso: String,
        pyWeekday: Int,
        week1Iso: String
    ): Boolean {
        return when (ev.repeat) {
            "once" -> ev.date == dateIso
            "daily" -> {
                if (ev.date.isNotBlank() && dateIso < ev.date) return false
                if (ev.endDate.isNotBlank() && dateIso > ev.endDate) return false
                true
            }
            "range" -> {
                if (ev.date.isBlank() || ev.endDate.isBlank()) return false
                if (dateIso < ev.date || dateIso > ev.endDate) return false
                val spec = ev.weekdays.trim()
                if (spec.isEmpty()) return true
                spec.split(",").mapNotNull { it.trim().toIntOrNull() }.contains(pyWeekday)
            }
            else -> { // weekly
                if (ev.weekday == null || ev.weekday != pyWeekday) return false
                val spec = ev.weekSpec.trim()
                if (spec.isEmpty()) return true
                val weekNo = computeWeekNumber(week1Iso, dateIso) ?: return false
                matchesWeekSpec(spec, weekNo)
            }
        }
    }

    private fun computeWeekNumber(week1Iso: String, dateIso: String): Int? {
        val w1 = parseDate(week1Iso) ?: return null
        val d = parseDate(dateIso) ?: return null
        val mon1 = mondayOf(w1)
        val monD = mondayOf(d)
        val diffDays = ((monD.timeInMillis - mon1.timeInMillis) / 86_400_000L).toInt()
        if (diffDays < 0) return null
        return diffDays / 7 + 1
    }

    private fun mondayOf(cal: Calendar): Calendar {
        val c = cal.clone() as Calendar
        val dow = c.get(Calendar.DAY_OF_WEEK)
        val offset = if (dow == Calendar.SUNDAY) -6 else Calendar.MONDAY - dow
        c.add(Calendar.DAY_OF_YEAR, offset)
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c
    }

    private fun matchesWeekSpec(spec: String, weekNo: Int): Boolean {
        val tokens = spec.replace("，", ",").replace("周", "").replace(" ", "").split(",")
        for (rawToken in tokens) {
            if (rawToken.isBlank()) continue
            var parity = 0
            var token = rawToken
            if (token.endsWith("单")) {
                parity = 1
                token = token.dropLast(1)
            } else if (token.endsWith("双")) {
                parity = 2
                token = token.dropLast(1)
            }
            val bounds = token.split("-")
            val lo = bounds.getOrNull(0)?.toIntOrNull() ?: continue
            val hi = bounds.getOrNull(1)?.toIntOrNull() ?: lo
            val minW = minOf(lo, hi)
            val maxW = maxOf(lo, hi)
            if (weekNo in minW..maxW) {
                val ok = when (parity) {
                    1 -> weekNo % 2 == 1
                    2 -> weekNo % 2 == 0
                    else -> true
                }
                if (ok) return true
            }
        }
        return false
    }

    private fun nextAnnualOccurrence(dateIso: String, now: Calendar): Calendar? {
        val parts = dateIso.split("-")
        if (parts.size != 3) return null
        val month = (parts[1].toIntOrNull() ?: return null) - 1
        val day = parts[2].toIntOrNull() ?: return null
        val candidate = Calendar.getInstance().apply {
            set(Calendar.YEAR, now.get(Calendar.YEAR))
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (candidate.timeInMillis < now.timeInMillis - 86_400_000L) {
            candidate.add(Calendar.YEAR, 1)
        }
        return candidate
    }

    private fun parseDate(dateIso: String): Calendar? {
        return try {
            val d = dateFmt.parse(dateIso.trim()) ?: return null
            Calendar.getInstance().apply { time = d }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseDateTimeMillis(dateIso: String, timeHm: String): Long? {
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            fmt.parse("${dateIso.trim()} ${timeHm.trim()}")?.time
        } catch (_: Exception) {
            null
        }
    }

    // Calendar: Sun=1, Mon=2..Sat=7 -> Python: Mon=0..Sun=6
    private fun toPythonWeekday(calDow: Int): Int {
        return if (calDow == Calendar.SUNDAY) 6 else calDow - Calendar.MONDAY
    }
}

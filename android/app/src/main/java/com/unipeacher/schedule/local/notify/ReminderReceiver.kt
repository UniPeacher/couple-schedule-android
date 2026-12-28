package com.unipeacher.schedule.local.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ReminderScheduler.ACTION_REMINDER -> {
                val notifId = intent.getIntExtra(
                    ReminderScheduler.EXTRA_NOTIF_ID,
                    (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
                )
                val channelId = intent.getStringExtra(ReminderScheduler.EXTRA_CHANNEL_ID)
                    ?: NotificationHelper.CHANNEL_EVENTS
                val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE) ?: "日程提醒"
                val body = intent.getStringExtra(ReminderScheduler.EXTRA_BODY) ?: ""
                val targetAction = intent.getStringExtra(ReminderScheduler.EXTRA_TARGET_ACTION) ?: ""
                val priority = if (channelId == NotificationHelper.CHANNEL_EVENTS) {
                    NotificationCompat.PRIORITY_HIGH
                } else {
                    NotificationCompat.PRIORITY_DEFAULT
                }
                NotificationHelper.showNotification(
                    context = context,
                    channelId = channelId,
                    notificationId = notifId,
                    title = title,
                    body = body,
                    targetAction = targetAction,
                    priority = priority
                )
            }

            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            ReminderScheduler.ACTION_RESCHEDULE -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        ReminderScheduler.scheduleAll(context.applicationContext)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}

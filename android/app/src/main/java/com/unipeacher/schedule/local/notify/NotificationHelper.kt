package com.unipeacher.schedule.local.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.unipeacher.schedule.local.R

object NotificationHelper {
    const val CHANNEL_EVENTS = "channel_events"
    const val CHANNEL_ANNIV = "channel_anniv"
    const val CHANNEL_CYCLE = "channel_cycle"
    const val CHANNEL_PARTNER = "channel_partner"
    const val CHANNEL_DIGEST = "channel_digest"

    const val EXTRA_TARGET_ACTION = "extra_target_action"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channels = listOf(
            NotificationChannel(
                CHANNEL_EVENTS,
                context.getString(R.string.notif_channel_events_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_events_desc)
            },
            NotificationChannel(
                CHANNEL_ANNIV,
                context.getString(R.string.notif_channel_anniv_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.notif_channel_anniv_desc)
            },
            NotificationChannel(
                CHANNEL_CYCLE,
                context.getString(R.string.notif_channel_cycle_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.notif_channel_cycle_desc)
            },
            NotificationChannel(
                CHANNEL_PARTNER,
                context.getString(R.string.notif_channel_partner_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_partner_desc)
            },
            NotificationChannel(
                CHANNEL_DIGEST,
                context.getString(R.string.notif_channel_digest_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notif_channel_digest_desc)
            }
        )
        nm.createNotificationChannels(channels)
    }

    fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun showNotification(
        context: Context,
        channelId: String,
        notificationId: Int,
        title: String,
        body: String,
        targetAction: String = "",
        priority: Int = NotificationCompat.PRIORITY_DEFAULT
    ) {
        ensureChannels(context)
        if (!canPostNotifications(context)) return

        val openIntent = Intent().apply {
            component = ComponentName(
                context.packageName,
                "com.unipeacher.schedule.local.ui.MainActivity"
            )
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (targetAction.isNotBlank()) {
                putExtra(EXTRA_TARGET_ACTION, targetAction)
            }
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(context, notificationId, openIntent, piFlags)

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setColor(ContextCompat.getColor(context, R.color.pink_primary))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(priority)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently
        }
    }

    fun showPartnerNotification(
        context: Context,
        title: String,
        body: String,
        targetAction: String = ""
    ) {
        val id = (System.currentTimeMillis() and 0x7FFFFFFF).toInt()
        showNotification(
            context = context,
            channelId = CHANNEL_PARTNER,
            notificationId = id,
            title = title,
            body = body,
            targetAction = targetAction,
            priority = NotificationCompat.PRIORITY_HIGH
        )
    }
}

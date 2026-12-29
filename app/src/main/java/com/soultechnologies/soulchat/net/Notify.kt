package com.soultechnologies.soulchat.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.soultechnologies.soulchat.R
import com.soultechnologies.soulchat.ui.MainActivity

object Notify {

    const val CH_MESSAGES = "messages"
    const val CH_SERVICE = "service"
    const val ID_SERVICE = 1

    fun channels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_MESSAGES, ctx.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_HIGH)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, ctx.getString(R.string.notif_service), NotificationManager.IMPORTANCE_MIN)
        )
    }

    fun service(ctx: Context): Notification {
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.notif_service))
            .setContentText(ctx.getString(R.string.notif_service_body))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(open)
            .build()
    }

    fun message(ctx: Context, peerId: String, name: String, text: String, showText: Boolean) {
        val shown = if (showText) text else ctx.getString(R.string.notif_hidden)
        val intent = Intent(ctx, MainActivity::class.java).apply {
            putExtra("peer", peerId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val open = PendingIntent.getActivity(
            ctx, peerId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, CH_MESSAGES)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(name)
            .setContentText(shown)
            .setAutoCancel(true)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shown))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(peerId.hashCode(), n) }
    }
}

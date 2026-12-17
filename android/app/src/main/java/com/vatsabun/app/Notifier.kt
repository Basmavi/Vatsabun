package com.vatsabun.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

object Notifier {
    const val CH_MSG = "messages"
    const val CH_SVC = "service"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val msg = NotificationChannel(CH_MSG, "Mesajlar", NotificationManager.IMPORTANCE_HIGH)
        val svc = NotificationChannel(CH_SVC, "Arka plan bağlantısı", NotificationManager.IMPORTANCE_MIN)
        nm.createNotificationChannel(msg)
        nm.createNotificationChannel(svc)
    }

    @SuppressLint("MissingPermission")
    fun message(ctx: Context, chatId: String, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("chatId", chatId)
        }
        val pi = PendingIntent.getActivity(
            ctx, chatId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CH_MSG)
            .setSmallIcon(R.drawable.ic_stat_vatsabun)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setColor(0xFF18B764.toInt())
            .build()
        NotificationManagerCompat.from(ctx).notify(chatId.hashCode(), n)
    }

    fun cancel(ctx: Context, chatId: String) {
        NotificationManagerCompat.from(ctx).cancel(chatId.hashCode())
    }
}

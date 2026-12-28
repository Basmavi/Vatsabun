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
import android.provider.Settings
import androidx.core.app.Person
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

object Notifier {
    const val CH_MSG = "messages_v2"
    const val CH_SVC = "service"
    const val CH_CALL = "calls_v2"
    private const val CALL_ID = 7777

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel("messages")  // eski, sessiz kanal
        nm.deleteNotificationChannel("calls_v1")  // titreşimi artık uygulama yönetiyor
        val msg = NotificationChannel(CH_MSG, "Mesajlar", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION),
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 150, 250)
        }
        val svc = NotificationChannel(CH_SVC, "Arka plan bağlantısı", NotificationManager.IMPORTANCE_MIN)
        val call = NotificationChannel(CH_CALL, "Gelen aramalar", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null)  // zil sesini ve titreşimi uygulama kendisi yönetir
            enableVibration(false)
        }
        nm.createNotificationChannel(call)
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

    @SuppressLint("MissingPermission")
    fun incomingCall(ctx: Context, chatId: String, who: String, video: Boolean) {
        val screen = CallActivity.intent(ctx)
        // "Diğer uygulamaların üzerinde göster" izni varsa telefon kullanılırken de ekran doğrudan açılır
        if (CallPrefs.on(Opt.FULL_SCREEN) && Settings.canDrawOverlays(ctx)) {
            try { ctx.startActivity(screen) } catch (_: Exception) { }
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(ctx, 7777, screen, flags)
        val answer = PendingIntent.getActivity(ctx, 7778, CallActivity.intent(ctx).putExtra(CallActivity.ANSWER, true), flags)
        val decline = PendingIntent.getBroadcast(ctx, 7779, Intent(ctx, CallActionReceiver::class.java), flags)
        val b = NotificationCompat.Builder(ctx, CH_CALL)
            .setSmallIcon(R.drawable.ic_stat_vatsabun)
            .setContentTitle(who)
            .setContentText(if (video) "Görüntülü arama" else "Sesli arama")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(45000)
        if (CallPrefs.on(Opt.FULL_SCREEN)) b.setFullScreenIntent(open, true)
        if (CallPrefs.on(Opt.FULL_SCREEN)) {
            // Cevapla / Reddet düğmeli arama bildirimi (tam ekran açılamayan durumda da iş görür)
            b.setStyle(NotificationCompat.CallStyle.forIncomingCall(Person.Builder().setName(who).setImportant(true).build(), decline, answer))
        } else {
            b.addAction(0, "Reddet", decline).addAction(0, "Cevapla", answer)
        }
        try {
            NotificationManagerCompat.from(ctx).notify(CALL_ID, b.build())
        } catch (_: Exception) {
            // bazı telefonlar arama biçimini reddeder: düz bildirimle dene
            b.setStyle(null).addAction(0, "Reddet", decline).addAction(0, "Cevapla", answer)
            try { NotificationManagerCompat.from(ctx).notify(CALL_ID, b.build()) } catch (_: Exception) { }
        }
    }

    fun cancelCall(ctx: Context) {
        NotificationManagerCompat.from(ctx).cancel(CALL_ID)
    }

    /** Güncelleme indi ama uygulama arka planda: kurulum onayı bildirimden açılır. */
    @SuppressLint("MissingPermission")
    fun update(ctx: Context, title: String, text: String, tap: Intent) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val pi = PendingIntent.getActivity(ctx, 7780, tap, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CH_MSG)
            .setSmallIcon(R.drawable.ic_stat_vatsabun)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(7780, n)
    }
}

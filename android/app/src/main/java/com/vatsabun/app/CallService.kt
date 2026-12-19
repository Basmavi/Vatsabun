package com.vatsabun.app

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/** Arama sürerken uygulama arka plana gitse de mikrofon/kamera/ekran paylaşımı çalışsın diye ön plan servisi. */
class CallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val camera = intent?.getBooleanExtra("camera", false) == true
        val projection = intent?.getBooleanExtra("projection", false) == true
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, Notifier.CH_SVC)
            .setSmallIcon(R.drawable.ic_stat_vatsabun)
            .setContentTitle("Vatsabun araması")
            .setContentText(CallManager.peerName)
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .build()
        try {
            var type = 0
            if (Build.VERSION.SDK_INT >= 30) {
                type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                if (camera && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                }
            }
            if (Build.VERSION.SDK_INT >= 29 && projection) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (type == 0) startForeground(2, n) else ServiceCompat.startForeground(this, 2, n, type)
        } catch (e: Exception) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        /** Başlatır ya da türleri günceller (kamera açıldı / ekran paylaşımı başladı). */
        fun update(ctx: Context, camera: Boolean, projection: Boolean) {
            try {
                ctx.startForegroundService(
                    Intent(ctx, CallService::class.java).putExtra("camera", camera).putExtra("projection", projection),
                )
            } catch (_: Exception) { }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, CallService::class.java))
        }
    }
}

package com.vatsabun.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

/** Canlı konum: süre bitene kadar ~30 saniyede bir aynı mesajı yeni (şifreli) konumla günceller. */
class LiveLocationService : Service() {

    private var chatId = ""
    private var msgId = 0
    private var until = 0L
    private var last: Location? = null
    private var listener: LocationListener? = null
    private val handler = Handler(Looper.getMainLooper())
    private val end = Runnable { finish() }

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { finish(); return START_NOT_STICKY }
        val newChat = intent?.getStringExtra("chat")
        if (intent == null || newChat == null) { stopSelf(); return START_NOT_STICKY }
        closeCurrent() // önceki canlı paylaşımı kapat
        chatId = newChat
        msgId = intent.getIntExtra("msg", 0)
        until = intent.getLongExtra("until", 0)
        activeMsgId = msgId
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH, "Canlı konum", NotificationManager.IMPORTANCE_LOW))
            val stop = android.app.PendingIntent.getService(
                this, 7, Intent(this, LiveLocationService::class.java).setAction(ACTION_STOP),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n: Notification = NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat_vatsabun)
                .setContentTitle("Canlı konum paylaşılıyor")
                .setOngoing(true)
                .addAction(0, "Durdur", stop)
                .build()
            if (Build.VERSION.SDK_INT >= 29) ServiceCompat.startForeground(this, 9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(9, n)
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val l = object : LocationListener {
                override fun onLocationChanged(loc: Location) { push(loc, until) }
                @Deprecated("old") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            }
            listener = l
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (lm.allProviders.contains(p)) lm.requestLocationUpdates(p, 30_000L, 0f, l, Looper.getMainLooper())
            }
        } catch (e: Exception) {
            Repo.notice = "Canlı konum başlatılamadı."
            finish()
            return START_NOT_STICKY
        }
        handler.postDelayed(end, (until - System.currentTimeMillis()).coerceAtLeast(1000))
        return START_NOT_STICKY
    }

    private var lastPush = 0L

    private fun push(loc: Location, end: Long) {
        last = loc
        val now = System.currentTimeMillis()
        if (now - lastPush < 25_000 && end > now) return
        lastPush = now
        val c = chatId
        val m = msgId
        Repo.scope.launch {
            val alive = Repo.updateLoc(c, m, loc.latitude, loc.longitude, end)
            if (!alive && m == msgId) finish()
        }
    }

    private fun closeCurrent() {
        handler.removeCallbacks(end)
        listener?.let { try { (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(it) } catch (_: Exception) {} }
        listener = null
        val l = last
        val c = chatId
        val m = msgId
        if (l != null && m > 0 && Repo.me != null) {
            val stopped = minOf(until, System.currentTimeMillis())
            Repo.scope.launch { Repo.updateLoc(c, m, l.latitude, l.longitude, stopped) }
        }
        last = null
        lastPush = 0
        msgId = 0
        activeMsgId = 0
    }

    private fun finish() {
        closeCurrent()
        stopSelf()
    }

    override fun onDestroy() {
        closeCurrent()
        super.onDestroy()
    }

    companion object {
        private const val CH = "liveloc"
        private const val ACTION_STOP = "stop"
        var activeMsgId by mutableIntStateOf(0)

        fun start(ctx: Context, chatId: String, msgId: Int, until: Long) {
            try {
                ctx.startForegroundService(Intent(ctx, LiveLocationService::class.java).putExtra("chat", chatId).putExtra("msg", msgId).putExtra("until", until))
            } catch (_: Exception) { Repo.notice = "Canlı konum başlatılamadı." }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, LiveLocationService::class.java)) }
    }
}

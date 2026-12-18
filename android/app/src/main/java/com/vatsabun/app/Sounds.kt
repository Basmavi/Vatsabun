package com.vatsabun.app

import android.content.Context
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator

/** Uygulama içi kısa sesler: gelen mesaj ve gönderilen mesaj. */
object Sounds {
    private var ctx: Context? = null

    fun init(c: Context) { ctx = c.applicationContext }

    fun received() {
        val c = ctx ?: return
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(c, uri)?.play()
        } catch (_: Exception) { }
    }

    fun sent() {
        try {
            val t = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
            t.startTone(ToneGenerator.TONE_PROP_ACK, 120)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ t.release() }, 400)
        } catch (_: Exception) { }
    }
}

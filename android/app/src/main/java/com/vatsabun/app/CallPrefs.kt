package com.vatsabun.app

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import java.io.File

/** Arama ekranı ayarlarının her biri: anahtar ve varsayılan değer. 0/1 olanlar aç-kapa. */
enum class Opt(val key: String, val def: Int) {
    BG("cs_bg", 0),
    AVATAR("cs_avatar", 2),
    NAME_SIZE("cs_name", 0),
    BTN_SIZE("cs_btn", 1),
    BTN_SHAPE("cs_shape", 0),
    LABELS("cs_labels", 1),
    TIMER("cs_timer", 1),
    SELF_SIDE("cs_selfside", 0),
    SELF_SIZE("cs_selfsize", 0),
    ANSWER("cs_answer", 0),
    VIBRATE("cs_vib", 1),
    FLASH("cs_flash", 0),
    BUZZ("cs_buzz", 1),
    SPEAKER("cs_speaker", 0),
    BACK_CAM("cs_backcam", 0),
    CAM_OFF("cs_camoff", 0),
    MIC_OFF("cs_micoff", 0),
    PROXIMITY("cs_prox", 1),
    KEEP_ON("cs_keepon", 1),
    FULL_SCREEN("cs_full", 1),
}

object CallPrefs {
    private val cache = HashMap<Opt, MutableState<Int>>()

    private fun state(o: Opt) = cache.getOrPut(o) { mutableStateOf(Store.getString(o.key)?.toIntOrNull() ?: o.def) }

    operator fun get(o: Opt): Int = state(o).value
    fun on(o: Opt): Boolean = get(o) != 0
    operator fun set(o: Opt, v: Int) {
        state(o).value = v
        Store.putString(o.key, v.toString())
    }

    /** null: telefonun varsayılan zil sesi, "silent": sessiz, aksi halde seçilen sesin adresi. */
    var ringtone: String?
        get() = Store.getString("cs_ringtone")
        set(v) { Store.putString("cs_ringtone", v) }

    fun backgroundFile(ctx: Context) = File(ctx.filesDir, "call_bg.jpg")

    /** Arka plan fotoğrafı değişince ekran yenilensin diye. */
    val backgroundVersion = mutableStateOf(0L)

    fun reset(ctx: Context) {
        for (o in Opt.values()) set(o, o.def)
        ringtone = null
        backgroundFile(ctx).delete()
    }
}

/** Zil, titreşim, flaş ve yakınlık algılayıcısı. Hepsi ana iş parçacığından çağrılır. */
object CallFx {
    private var tone: Ringtone? = null
    private var vibrating = false
    private var torchId: String? = null
    private var torchOn = false
    private var prox: PowerManager.WakeLock? = null
    private val main = Handler(Looper.getMainLooper())

    @Suppress("DEPRECATION")
    private fun vibrator(ctx: Context) = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

    private val attrs: AudioAttributes by lazy {
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    }

    fun startRing(ctx: Context) {
        stopRing(ctx)
        try {
            val saved = CallPrefs.ringtone
            if (saved != "silent") {
                val uri = if (saved == null) RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE) else Uri.parse(saved)
                val r = RingtoneManager.getRingtone(ctx, uri)
                if (Build.VERSION.SDK_INT >= 28) r.isLooping = true
                r.play()
                tone = r
            }
        } catch (_: Exception) { }
        val pattern = when (CallPrefs[Opt.VIBRATE]) {
            1 -> longArrayOf(0, 600, 400)
            2 -> longArrayOf(0, 1200, 600)
            3 -> longArrayOf(0, 120, 100, 120, 700)
            else -> null
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (pattern != null && am.ringerMode != AudioManager.RINGER_MODE_SILENT) {
            try {
                @Suppress("DEPRECATION")
                vibrator(ctx).vibrate(VibrationEffect.createWaveform(pattern, 0), attrs)
                vibrating = true
            } catch (_: Exception) { }
        }
        if (CallPrefs.on(Opt.FLASH)) startFlash(ctx)
    }

    fun stopRing(ctx: Context) {
        try { tone?.stop() } catch (_: Exception) { }
        tone = null
        if (vibrating) {
            try { vibrator(ctx).cancel() } catch (_: Exception) { }
            vibrating = false
        }
        stopFlash(ctx)
    }

    /** Arama bağlandığında ve bittiğinde kısa titreşim. */
    fun buzz(ctx: Context) {
        if (!CallPrefs.on(Opt.BUZZ)) return
        try {
            @Suppress("DEPRECATION")
            vibrator(ctx).vibrate(VibrationEffect.createOneShot(120, VibrationEffect.DEFAULT_AMPLITUDE), attrs)
        } catch (_: Exception) { }
    }

    private var blink: Runnable? = null

    private fun startFlash(ctx: Context) {
        try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            torchId = id
            val r = object : Runnable {
                override fun run() {
                    try {
                        torchOn = !torchOn
                        cm.setTorchMode(id, torchOn)
                        main.postDelayed(this, 450)
                    } catch (_: Exception) { }
                }
            }
            blink = r
            main.post(r)
        } catch (_: Exception) { }
    }

    private fun stopFlash(ctx: Context) {
        blink?.let { main.removeCallbacks(it) }
        blink = null
        val id = torchId ?: return
        torchId = null
        torchOn = false
        try { (ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager).setTorchMode(id, false) } catch (_: Exception) { }
    }

    /** true: telefon kulağa yaklaşınca ekran kapanır. */
    fun proximity(ctx: Context, want: Boolean) {
        try {
            if (want) {
                if (prox?.isHeld == true) return
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
                prox = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "vatsabun:yakinlik").also { it.acquire(3 * 3600_000L) }
            } else {
                prox?.let { if (it.isHeld) it.release() }
                prox = null
            }
        } catch (_: Exception) { }
    }
}

package com.vatsabun.app

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** Sesli mesaj kaydı (en fazla 5 dakika, AAC/m4a). */
object Recorder {
    const val MAX_SECONDS = 300

    private var rec: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

    var active by mutableStateOf(false)
        private set
    var seconds by mutableIntStateOf(0)
    /** Süre dolduğunda otomatik durdurma geri çağrısı (ekran gönderir). */
    var onLimit: (() -> Unit)? = null

    @Suppress("DEPRECATION")
    fun start(ctx: Context): Boolean {
        if (active) return false
        return try {
            val f = File(ctx.cacheDir, "ses_${System.currentTimeMillis()}.m4a")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(32000)
            r.setAudioSamplingRate(22050)
            r.setAudioChannels(1)
            r.setMaxDuration(MAX_SECONDS * 1000)
            r.setOutputFile(f.absolutePath)
            r.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onLimit?.invoke()
            }
            r.prepare()
            r.start()
            rec = r; file = f; startedAt = System.currentTimeMillis()
            seconds = 0; active = true
            true
        } catch (e: Exception) {
            release(); false
        }
    }

    fun tick() {
        if (active) seconds = minOf(MAX_SECONDS, ((System.currentTimeMillis() - startedAt) / 1000).toInt())
    }

    /** Kaydı bitirir; dosya ve süreyi döndürür (çok kısaysa null). */
    fun stop(): Pair<File, Int>? {
        val r = rec ?: return null
        val f = file
        val dur = minOf(MAX_SECONDS, ((System.currentTimeMillis() - startedAt) / 1000).toInt())
        val ok = try { r.stop(); true } catch (e: Exception) { false }
        release()
        if (!ok || f == null || dur < 1) { f?.delete(); return null }
        return f to dur
    }

    fun cancel() {
        val f = file
        try { rec?.stop() } catch (_: Exception) { }
        release()
        f?.delete()
    }

    private fun release() {
        try { rec?.release() } catch (_: Exception) { }
        rec = null; file = null; active = false; seconds = 0
    }
}

/** Sesli mesaj oynatıcı: aynı anda tek ses. */
object Player {
    private var mp: MediaPlayer? = null
    var playingKey by mutableStateOf<String?>(null)
        private set

    fun toggle(key: String, file: File) {
        if (playingKey == key) { stop(); return }
        stop()
        try {
            val p = MediaPlayer()
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener { stop() }
            p.prepare()
            p.start()
            mp = p; playingKey = key
        } catch (e: Exception) {
            stop()
        }
    }

    fun stop() {
        try { mp?.stop() } catch (_: Exception) { }
        try { mp?.release() } catch (_: Exception) { }
        mp = null; playingKey = null
    }
}

package com.vatsabun.app

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Arama sırasında ses çıkışı: hoparlör, ahize (kulaklık hoparlörü), Bluetooth, kablolu kulaklık. */
object CallAudio {
    class Route(val id: Int, val label: String, val icon: G, val device: AudioDeviceInfo?)

    private const val R_SPEAKER = 1
    private const val R_EAR = 2
    private const val R_BT = 3
    private const val R_WIRED = 4

    private fun am(ctx: Context) = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun isBt(d: AudioDeviceInfo) =
        d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            (Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)

    private fun isWired(d: AudioDeviceInfo) =
        d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            d.type == AudioDeviceInfo.TYPE_USB_HEADSET

    /** Şu an seçilebilen çıkışlar. */
    fun routes(ctx: Context): List<Route> {
        val a = am(ctx)
        val devs: List<AudioDeviceInfo> =
            if (Build.VERSION.SDK_INT >= 31) a.availableCommunicationDevices
            else a.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        val out = ArrayList<Route>()
        out.add(Route(R_SPEAKER, "Hoparlör", G.SPEAKER, devs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }))
        val hasEar = devs.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE } ||
            ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY)
        if (hasEar) out.add(Route(R_EAR, "Ahize", G.EAR, devs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }))
        devs.firstOrNull { isBt(it) }?.let { out.add(Route(R_BT, "Bluetooth: " + (it.productName ?: "kulaklık"), G.BLUETOOTH, it)) }
        devs.firstOrNull { isWired(it) }?.let { out.add(Route(R_WIRED, "Kulaklık (kablolu)", G.HEADSET, it)) }
        return out
    }

    var current by androidx.compose.runtime.mutableStateOf(0)
        private set

    val onEar: Boolean get() = current == R_EAR

    /** Aramayı başlatırken: Bluetooth > kablolu > (görüntülüyse hoparlör, değilse ahize). */
    fun start(ctx: Context, video: Boolean) {
        val a = am(ctx)
        a.mode = AudioManager.MODE_IN_COMMUNICATION
        val r = routes(ctx)
        val pick = r.firstOrNull { it.id == R_BT } ?: r.firstOrNull { it.id == R_WIRED }
            ?: (if (video) r.firstOrNull { it.id == R_SPEAKER } else r.firstOrNull { it.id == R_EAR })
            ?: r.firstOrNull()
        if (pick != null) select(ctx, pick)
    }

    @Suppress("DEPRECATION")
    fun select(ctx: Context, r: Route) {
        val a = am(ctx)
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val d = r.device
                if (d != null) a.setCommunicationDevice(d)
            } else {
                when (r.id) {
                    R_SPEAKER -> { stopSco(a); a.isSpeakerphoneOn = true }
                    R_BT -> { a.isSpeakerphoneOn = false; a.startBluetoothSco(); a.isBluetoothScoOn = true }
                    else -> { stopSco(a); a.isSpeakerphoneOn = false }
                }
            }
            current = r.id
        } catch (_: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun stopSco(a: AudioManager) {
        try { if (a.isBluetoothScoOn) { a.stopBluetoothSco(); a.isBluetoothScoOn = false } } catch (_: Exception) { }
    }

    @Suppress("DEPRECATION")
    fun stop(ctx: Context) {
        val a = am(ctx)
        try {
            if (Build.VERSION.SDK_INT >= 31) a.clearCommunicationDevice() else { stopSco(a); a.isSpeakerphoneOn = false }
            a.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) { }
        current = 0
    }
}

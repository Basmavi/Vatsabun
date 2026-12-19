package com.vatsabun.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

private fun neededPerms(video: Boolean): Array<String> {
    val l = arrayListOf(Manifest.permission.RECORD_AUDIO)
    if (video) l.add(Manifest.permission.CAMERA)
    if (Build.VERSION.SDK_INT >= 31) l.add(Manifest.permission.BLUETOOTH_CONNECT)
    return l.toTypedArray()
}

/** Sohbet başlığındaki arama düğmeleri için: izinleri ister, sonra aramayı başlatır. */
@Composable
fun rememberCallStarter(): (Chat, Boolean) -> Unit {
    val ctx = LocalContext.current
    var want by remember { mutableStateOf<Pair<Chat, Boolean>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val w = want
        want = null
        if (w != null && res[Manifest.permission.RECORD_AUDIO] != false &&
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            val camOk = ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            CallManager.start(w.first, w.second && camOk)
        }
    }
    return { chat, video ->
        want = chat to video
        launcher.launch(neededPerms(video))
    }
}

@Composable
private fun VideoView(track: VideoTrack?, mirror: Boolean, fit: Boolean, modifier: Modifier) {
    if (track == null) return
    key(track) {
        var view by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
        AndroidView(
            modifier = modifier,
            factory = { c ->
                SurfaceViewRenderer(c).apply {
                    init(CallManager.eglBase.eglBaseContext, null)
                    setEnableHardwareScaler(true)
                    setMirror(mirror)
                    setScalingType(if (fit) RendererCommon.ScalingType.SCALE_ASPECT_FIT else RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                    track.addSink(this)
                    view = this
                }
            },
        )
        DisposableEffect(track) {
            onDispose {
                view?.let {
                    try { track.removeSink(it) } catch (_: Exception) { }
                    it.release()
                }
            }
        }
    }
}

@Composable
private fun RoundBtn(ic: G, label: String, on: Boolean = false, bg: Color = Color(0x33FFFFFF), onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(if (on) Color.White else bg).clickable { onClick() },
            contentAlignment = Alignment.Center,
        ) { Ic(ic, 26.dp, if (on) Color.Black else Color.White) }
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White, fontSize = 11.sp)
    }
}

private fun callTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}

/** Tam ekran arama ekranı; oturum açık kök görünümünün üstünde durur. */
@Composable
fun CallOverlay() {
    val phase = CallManager.phase
    if (phase == CallPhase.IDLE) return
    val ctx = LocalContext.current
    var routes by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(phase) {
        while (phase == CallPhase.ACTIVE) { now = System.currentTimeMillis(); delay(1000) }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) CallManager.accept()
        else CallManager.reject()
    }
    val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) CallManager.toggleCam()
    }
    val screenLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == Activity.RESULT_OK && d != null) CallManager.startScreen(d)
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF101418)).clickable(enabled = false) { }) {
        // uzak görüntü
        val showRemote = CallManager.remoteTrack != null && (CallManager.remoteCam || CallManager.remoteScreen)
        if (showRemote) {
            VideoView(CallManager.remoteTrack, mirror = false, fit = CallManager.remoteScreen, modifier = Modifier.fillMaxSize())
        }
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))
            if (!showRemote) {
                Spacer(Modifier.height(40.dp))
                Avatar(CallManager.peerName, 110.dp, group = false)
                Spacer(Modifier.height(18.dp))
            }
            Text(CallManager.peerName, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            val line = when (phase) {
                CallPhase.ACTIVE -> if (CallManager.status.isNotEmpty()) CallManager.status else callTime(now - CallManager.startedAt)
                else -> CallManager.status
            }
            Text(line, color = Color(0xCCFFFFFF), fontSize = 15.sp)
            if (CallManager.screenOn) {
                Spacer(Modifier.height(6.dp))
                Text("Ekranın paylaşılıyor", color = BrandOrange, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))

            if (phase == CallPhase.INCOMING) {
                Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    RoundBtn(G.PHONE_OFF, "Reddet", bg = Color(0xFFD93025)) { CallManager.reject() }
                    RoundBtn(if (CallManager.video) G.VIDEO else G.PHONE, "Kabul et", bg = Color(0xFF1FA855)) {
                        permLauncher.launch(neededPerms(CallManager.video))
                    }
                }
            } else if (phase != CallPhase.ENDED) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    RoundBtn(if (CallManager.micOn) G.MIC else G.MIC_OFF, if (CallManager.micOn) "Sessiz" else "Sesi aç", on = !CallManager.micOn) {
                        CallManager.toggleMic()
                    }
                    RoundBtn(G.SPEAKER, "Ses", on = false) { routes = true }
                    RoundBtn(if (CallManager.camOn) G.CAMERA else G.CAMERA_OFF, "Kamera", on = CallManager.camOn) {
                        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) CallManager.toggleCam()
                        else camLauncher.launch(Manifest.permission.CAMERA)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (CallManager.camOn && !CallManager.screenOn) RoundBtn(G.FLIP, "Çevir") { CallManager.switchCamera() }
                    if (phase == CallPhase.ACTIVE) {
                        RoundBtn(G.SCREEN, if (CallManager.screenOn) "Paylaşımı durdur" else "Ekran paylaş", on = CallManager.screenOn) {
                            if (CallManager.screenOn) CallManager.stopScreen()
                            else {
                                val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                screenLauncher.launch(mpm.createScreenCaptureIntent())
                            }
                        }
                    }
                    RoundBtn(G.PHONE_OFF, "Kapat", bg = Color(0xFFD93025)) { CallManager.hangUp() }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        // kendi görüntüm (küçük pencere)
        if (CallManager.localTrack != null && CallManager.camOn && !CallManager.screenOn) {
            Box(
                Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).width(96.dp).height(136.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color.Black),
            ) {
                VideoView(CallManager.localTrack, mirror = CallManager.frontCamera, fit = false, modifier = Modifier.fillMaxSize())
            }
        }
    }

    if (routes) {
        val list = remember(routes) { CallAudio.routes(ctx) }
        AlertDialog(
            onDismissRequest = { routes = false },
            title = { Text("Ses çıkışı") },
            text = {
                Column {
                    for (r in list) {
                        Row(
                            Modifier.fillMaxWidth().clickable { CallAudio.select(ctx, r); routes = false }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Ic(r.icon, 24.dp)
                            Spacer(Modifier.width(14.dp))
                            Text(r.label, fontSize = 16.sp, fontWeight = if (CallAudio.current == r.id) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { routes = false }) { Text("Kapat") } },
        )
    }
}

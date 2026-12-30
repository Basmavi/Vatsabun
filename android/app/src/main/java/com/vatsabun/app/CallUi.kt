package com.vatsabun.app

import android.Manifest
import kotlin.math.roundToInt
import coil.request.ImageRequest
import coil.compose.AsyncImage
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.LocalConfiguration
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
import livekit.org.webrtc.RendererCommon
import livekit.org.webrtc.SurfaceViewRenderer
import livekit.org.webrtc.VideoTrack

internal fun neededPerms(video: Boolean): Array<String> {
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
internal fun RoundBtn(ic: G, label: String, on: Boolean = false, bg: Color = Color(0x33FFFFFF), small: Boolean = false, onClick: () -> Unit) {
    val size = if (small) 46.dp else callButtonSize()
    val shape = if (CallPrefs.on(Opt.BTN_SHAPE)) RoundedCornerShape(16.dp) else CircleShape
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size).clip(shape).background(if (on) Color.White else bg).clickable { onClick() },
            contentAlignment = Alignment.Center,
        ) { Ic(ic, size * 0.46f, if (on) Color.Black else Color.White) }
        if (!small && CallPrefs.on(Opt.LABELS)) {
            Spacer(Modifier.height(4.dp))
            Text(label, color = Color.White, fontSize = 11.sp)
        }
    }
}

internal fun callButtonSize() = when (CallPrefs[Opt.BTN_SIZE]) { 0 -> 48.dp; 2 -> 68.dp; else -> 56.dp }

internal fun callAvatarSize() = when (CallPrefs[Opt.AVATAR]) { 0 -> 0.dp; 1 -> 80.dp; 3 -> 160.dp; else -> 110.dp }

internal fun callNameSize() = if (CallPrefs[Opt.NAME_SIZE] == 1) 32.sp else 24.sp

internal val callGradients: List<Pair<String, List<Color>>> = listOf(
    "Koyu" to listOf(Color(0xFF101418), Color(0xFF101418)),
    "Yeşil" to listOf(Color(0xFF12533C), Color(0xFF101418)),
    "Mor" to listOf(Color(0xFF3B2170), Color(0xFF101418)),
    "Mavi" to listOf(Color(0xFF12427A), Color(0xFF101418)),
    "Gün batımı" to listOf(Color(0xFF8A3A22), Color(0xFF2B1B4D)),
    "Siyah" to listOf(Color.Black, Color.Black),
    "Fotoğrafım" to listOf(Color(0xFF101418), Color(0xFF101418)),
)

/** Arama ekranının arka planı: hazır renk geçişi ya da kullanıcının fotoğrafı. */
@Composable
internal fun CallBackground(modifier: Modifier) {
    val pick = CallPrefs[Opt.BG].coerceIn(0, callGradients.size - 1)
    Box(modifier.background(Brush.verticalGradient(callGradients[pick].second))) {
        if (pick == callGradients.size - 1) {
            val ctx = LocalContext.current
            val version = CallPrefs.backgroundVersion.value
            val file = remember(version) { CallPrefs.backgroundFile(ctx) }
            if (file.exists()) {
                AsyncImage(
                    model = ImageRequest.Builder(ctx).data(file).memoryCacheKey("call_bg_$version").build(),
                    contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                )
                Box(Modifier.fillMaxSize().background(Color(0x80000000)))
            }
        }
    }
}

/** "Yukarı kaydır" ile cevaplama/reddetme. */
@Composable
private fun SwipeUp(onDone: () -> Unit, content: @Composable () -> Unit) {
    var dy by remember { mutableFloatStateOf(0f) }
    val need = with(LocalDensity.current) { 90.dp.toPx() }
    val done by rememberUpdatedState(onDone)
    Column(
        Modifier.offset { IntOffset(0, dy.roundToInt()) }.pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragEnd = { if (-dy >= need) done(); dy = 0f },
                onDragCancel = { dy = 0f },
            ) { change, amount -> change.consume(); dy = (dy + amount).coerceIn(-need * 1.3f, 0f) }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Yukarı kaydır", color = Color(0x99FFFFFF), fontSize = 11.sp)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

private fun callTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}

/** Grup araması: ben + diğerleri, ikişerli döşeme. */
@Composable
private fun GroupGrid(modifier: Modifier) {
    val tiles: List<CallPeer?> = listOf<CallPeer?>(null) + CallManager.peers.toList()   // null = ben
    val rows = tiles.chunked(if (tiles.size <= 2) 1 else 2)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in rows) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in row) key(p?.id ?: "ben") { GroupTile(p, Modifier.weight(1f).fillMaxHeight()) }
                if (row.size == 1 && rows.size > 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GroupTile(p: CallPeer?, modifier: Modifier) {
    val name = p?.name ?: "Sen"
    val track = if (p == null) CallManager.localTrack else p.track
    val show = if (p == null) CallManager.camOn && !CallManager.screenOn else p.cam || p.screen
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF1F2C34)), contentAlignment = Alignment.Center) {
        if (track != null && show) {
            VideoView(track, mirror = p == null && CallManager.frontCamera, fit = p?.screen == true, modifier = Modifier.fillMaxSize())
        } else {
            Avatar(name, 64.dp, group = false)
        }
        Text(
            if (p != null && !p.connected) "$name · bağlanıyor" else name,
            color = Color.White, fontSize = 12.sp, maxLines = 1,
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp))
                .background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Tam ekran arama ekranı; oturum açık kök görünümünün üstünde durur. */
@Composable
fun CallOverlay(standalone: Boolean = false, onLeave: () -> Unit = {}) {
    val phase = CallManager.phase
    if (phase == CallPhase.IDLE) return
    val ctx = LocalContext.current
    val cfg = LocalConfiguration.current
    val compact = cfg.screenHeightDp < 520   // yatay / çok küçük ekran: tek sıra, etiketsiz düğmeler
    LaunchedEffect(cfg.orientation) { CallManager.onOrientation() }
    // kilit ekranındaki arama penceresi hiç küçültülmez, oradan uygulamaya geçilir
    val small = CallManager.minimized && !standalone
    val leave = { CallManager.minimized = true; onLeave() }
    BackHandler(enabled = !small && phase != CallPhase.INCOMING && phase != CallPhase.ENDED) { leave() }
    val view = LocalView.current
    val keepOn = CallPrefs.on(Opt.KEEP_ON)
    DisposableEffect(keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }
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

    if (small && phase != CallPhase.INCOMING && phase != CallPhase.ENDED) {
        // Mesajlara dönüldü: üstte küçük "aramaya dön" çubuğu
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Row(
                Modifier.statusBarsPadding().padding(top = 2.dp).clip(RoundedCornerShape(50)).background(Color(0xFF1FA855))
                    .clickable { CallManager.minimized = false }.padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ic(G.PHONE, 14.dp, Color.White)
                Spacer(Modifier.width(6.dp))
                val t = if (phase == CallPhase.ACTIVE) callTime(now - CallManager.startedAt) else CallManager.status
                Text("Aramaya dön  $t", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        return
    }

    Box(Modifier.fillMaxSize().clickable(enabled = false) { }) {
        CallBackground(Modifier.fillMaxSize())
        // uzak görüntü
        val showGrid = CallManager.group && phase != CallPhase.INCOMING && phase != CallPhase.ENDED
        val showRemote = !CallManager.group && CallManager.remoteTrack != null && (CallManager.remoteCam || CallManager.remoteScreen)
        if (showRemote) {
            VideoView(CallManager.remoteTrack, mirror = false, fit = CallManager.remoteScreen, modifier = Modifier.fillMaxSize())
        }
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(if (compact) 4.dp else if (showGrid) 8.dp else 24.dp))
            if (!showRemote && !showGrid && !compact && callAvatarSize() > 0.dp) {
                Spacer(Modifier.height(40.dp))
                Avatar(CallManager.peerName, callAvatarSize(), group = CallManager.group)
                Spacer(Modifier.height(18.dp))
            }
            Text(CallManager.peerName, color = Color.White, fontSize = callNameSize(), fontWeight = FontWeight.Bold)
            val line = when (phase) {
                CallPhase.ACTIVE -> if (CallManager.status.isNotEmpty()) CallManager.status
                    else if (CallPrefs.on(Opt.TIMER)) callTime(now - CallManager.startedAt) else ""
                else -> CallManager.status
            }
            Text(line, color = Color(0xCCFFFFFF), fontSize = 15.sp)
            if (CallManager.screenOn) {
                Spacer(Modifier.height(6.dp))
                Text("Ekranın paylaşılıyor", color = BrandOrange, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            if (showGrid) {
                Spacer(Modifier.height(10.dp))
                GroupGrid(Modifier.weight(1f).fillMaxWidth())
                Spacer(Modifier.height(12.dp))
            } else Spacer(Modifier.weight(1f))

            if (phase == CallPhase.INCOMING) {
                Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val answerIcon = if (CallManager.video) G.VIDEO else G.PHONE
                    val answer = { permLauncher.launch(neededPerms(CallManager.video)) }
                    if (CallPrefs.on(Opt.ANSWER)) {
                        SwipeUp({ CallManager.reject() }) { RoundBtn(G.PHONE_OFF, "Reddet", bg = Color(0xFFD93025)) { } }
                        SwipeUp(answer) { RoundBtn(answerIcon, "Kabul et", bg = Color(0xFF1FA855)) { } }
                    } else {
                        RoundBtn(G.PHONE_OFF, "Reddet", bg = Color(0xFFD93025)) { CallManager.reject() }
                        RoundBtn(answerIcon, "Kabul et", bg = Color(0xFF1FA855)) { answer() }
                    }
                }
            } else if (phase != CallPhase.ENDED) {
                val sm = compact
                val micB: @Composable () -> Unit = {
                    RoundBtn(if (CallManager.micOn) G.MIC else G.MIC_OFF, if (CallManager.micOn) "Sessiz" else "Sesi aç", on = !CallManager.micOn, small = sm) {
                        CallManager.toggleMic()
                    }
                }
                val audB: @Composable () -> Unit = { RoundBtn(G.SPEAKER, "Ses", small = sm) { routes = true } }
                val camB: @Composable () -> Unit = {
                    RoundBtn(if (CallManager.camOn) G.CAMERA else G.CAMERA_OFF, "Kamera", on = CallManager.camOn, small = sm) {
                        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) CallManager.toggleCam()
                        else camLauncher.launch(Manifest.permission.CAMERA)
                    }
                }
                val flipB: @Composable () -> Unit = {
                    if (CallManager.camOn && !CallManager.screenOn) RoundBtn(G.FLIP, "Çevir", small = sm) { CallManager.switchCamera() }
                }
                val scrB: @Composable () -> Unit = {
                    if (phase == CallPhase.ACTIVE) {
                        RoundBtn(G.SCREEN, if (CallManager.screenOn) "Paylaşımı durdur" else "Ekran paylaş", on = CallManager.screenOn, small = sm) {
                            if (CallManager.screenOn) CallManager.stopScreen()
                            else {
                                val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                screenLauncher.launch(mpm.createScreenCaptureIntent())
                            }
                        }
                    }
                }
                val endB: @Composable () -> Unit = { RoundBtn(G.PHONE_OFF, "Kapat", bg = Color(0xFFD93025), small = sm) { CallManager.hangUp() } }
                if (compact) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        micB(); audB(); camB(); flipB(); scrB(); endB()
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { micB(); audB(); camB() }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) { flipB(); scrB(); endB() }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
        // geri oku: mesajlara dön (arama sürer)
        if (phase != CallPhase.INCOMING && phase != CallPhase.ENDED) {
            Box(
                Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp).size(44.dp).clip(CircleShape)
                    .background(Color(0x66000000)).clickable { leave() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Mesajlara dön", tint = Color.White) }
        }
        // kendi görüntüm (küçük pencere)
        if (!CallManager.group && CallManager.localTrack != null && CallManager.camOn && !CallManager.screenOn) {
            val left = CallPrefs.on(Opt.SELF_SIDE)
            val bigSelf = CallPrefs.on(Opt.SELF_SIZE) && !compact
            Box(
                Modifier.align(if (left) Alignment.TopStart else Alignment.TopEnd).statusBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = if (left) 62.dp else 12.dp)
                    .width(if (compact) 72.dp else if (bigSelf) 136.dp else 96.dp).height(if (compact) 100.dp else if (bigSelf) 192.dp else 136.dp)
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

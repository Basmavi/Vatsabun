package com.vatsabun.app

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar
import androidx.camera.video.Recorder as CamRecorder

/** Yalnızca bu cihazda tutulan verileri çıkışta temizler. */
object Local {
    fun wipe() {
        Drafts.clear()
        Starred.clear()
        ChatLock.clear()
    }
}

// ───────────────────────── Taslaklar ─────────────────────────

object Drafts {
    private val cache = mutableStateMapOf<String, String>()
    private val loaded = HashSet<String>()

    fun get(chatId: String): String {
        if (loaded.add(chatId)) Store.getSecret("draft_$chatId")?.let { cache[chatId] = it }
        return cache[chatId] ?: ""
    }

    fun set(chatId: String, text: String) {
        val t = if (text.isBlank()) "" else text
        if (get(chatId) == t) return
        if (t.isEmpty()) cache.remove(chatId) else cache[chatId] = t
        Store.putSecret("draft_$chatId", t.ifEmpty { null })
    }

    fun clear() {
        for (c in Repo.chats) Store.putString("draft_${c.id}", null)
        cache.clear()
        loaded.clear()
    }
}

// ───────────────────────── Kod mesajı ─────────────────────────

private val CODE_TOKENS = Regex(
    "(//[^\\n]*|#[^\\n]*)|(\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*')|" +
        "\\b(fun|val|var|class|object|if|else|for|while|return|import|package|def|function|const|let|public|private|static|void|int|new|true|false|null|try|catch|when|await|async)\\b|\\b(\\d+(?:\\.\\d+)?)\\b",
)

private fun highlight(code: String): AnnotatedString = buildAnnotatedString {
    append(code)
    if (code.length > 6000) return@buildAnnotatedString
    for (m in CODE_TOKENS.findAll(code)) {
        val color = when {
            m.groups[1] != null -> Color(0xFF7F8C8D)
            m.groups[2] != null -> Color(0xFF98C379)
            m.groups[3] != null -> Color(0xFFC678DD)
            else -> Color(0xFFD19A66)
        }
        addStyle(SpanStyle(color = color), m.range.first, m.range.last + 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CodeBubble(code: String, onMenu: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    Column(Modifier.widthIn(min = 200.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF1E1E1E)).combinedClickable(onClick = {}, onLongClick = onMenu)) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Kod", color = Color(0xFF9E9E9E), fontSize = 12.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { clipboard.setText(AnnotatedString(code)); Repo.notice = "Kod kopyalandı." }) { Text("Kopyala", fontSize = 12.sp, color = BrandOrange) }
        }
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
            Text(highlight(code), color = Color(0xFFE6E6E6), fontFamily = FontFamily.Monospace, fontSize = 13.sp, softWrap = false)
        }
    }
}

@Composable
fun CodeDialog(initial: String, onSend: (String) -> Unit, onClose: () -> Unit) {
    var code by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Kod gönder") },
        text = {
            OutlinedTextField(
                code, { code = it.take(20000) }, modifier = Modifier.fillMaxWidth().height(260.dp),
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                placeholder = { Text("Kodunu yapıştır") },
            )
        },
        confirmButton = { TextButton(enabled = code.isNotBlank(), onClick = { onSend(code) }) { Text("Gönder") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Vazgeç") } },
    )
}

// ───────────────────────── Ortak liste ─────────────────────────

@Composable
fun TodoCreateDialog(onSend: (String, List<String>) -> Unit, onClose: () -> Unit) {
    var title by remember { mutableStateOf("") }
    val items = remember { mutableStateListOf("", "") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Yapılacaklar listesi") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(title, { title = it.take(80) }, label = { Text("Başlık") }, singleLine = true)
                items.forEachIndexed { i, v -> OutlinedTextField(v, { items[i] = it.take(120) }, label = { Text("Madde ${i + 1}") }, singleLine = true) }
                if (items.size < 30) TextButton(onClick = { items.add("") }) { Text("Madde ekle") }
            }
        },
        confirmButton = { TextButton(enabled = title.isNotBlank() && items.any { it.isNotBlank() }, onClick = { onSend(title, items.toList()) }) { Text("Gönder") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Vazgeç") } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TodoBubble(chatId: String, m: Msg, onMenu: () -> Unit) {
    val t = m.todo ?: return
    val me = Repo.me?.id
    var adding by remember { mutableStateOf(false) }
    val extra = (Repo.messages[chatId] ?: emptyList())
        .filter { m.id > 0 && it.todoAdd?.ref == m.id && !it.deleted && it.id > 0 }
        .sortedBy { it.id }.mapNotNull { it.todoAdd?.text }
    val all = (t.items + extra).take(100)
    val votes = Repo.votes[m.id] ?: emptyList()
    val mine = votes.firstOrNull { it.first == me }?.second ?: emptyList()
    val chat = Repo.chats.find { it.id == chatId }
    Column(Modifier.widthIn(min = 220.dp, max = 280.dp)) {
        Text(t.title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        all.forEachIndexed { i, item ->
            val by = votes.filter { i in it.second }
            val done = by.isNotEmpty()
            Row(
                Modifier.fillMaxWidth().combinedClickable(enabled = m.id > 0, onLongClick = onMenu, onClick = {
                    Repo.vote(chatId, m, (if (i in mine) mine - i else mine + i).sorted())
                }).padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(if (done) BrandOrange else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) { if (done) Ic(G.CHECK, 16.dp, Color.White) }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(item, fontSize = 15.sp, textDecoration = if (done) androidx.compose.ui.text.style.TextDecoration.LineThrough else null)
                    if (done && chat != null) Text(by.joinToString(", ") { Repo.senderName(chat, it.first) }, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (m.id > 0 && all.size < 100) Text("+ Madde ekle", color = BrandOrange, fontSize = 14.sp, modifier = Modifier.clickable { adding = true }.padding(vertical = 6.dp))
    }
    if (adding) {
        var x by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Madde ekle") },
            text = { OutlinedTextField(x, { x = it.take(120) }, singleLine = true) },
            confirmButton = { TextButton(enabled = x.isNotBlank(), onClick = { adding = false; Repo.addTodo(chatId, m.id, x) }) { Text("Ekle") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Vazgeç") } },
        )
    }
}

// ───────────────────────── Tek seferlik fotoğraf ─────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OnceBubble(chatId: String, m: Msg, onMenu: () -> Unit) {
    val scope = rememberCoroutineScope()
    val mine = m.senderId == Repo.me?.id
    var shown by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    val opened = m.openedAt > 0
    Row(
        Modifier.widthIn(min = 180.dp).combinedClickable(onLongClick = onMenu, onClick = click@{
            if (mine || opened || busy || m.id <= 0) return@click
            busy = true
            scope.launch {
                try {
                    val bytes = Repo.openOnce(chatId, m)
                    shown = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } catch (e: Exception) { Repo.notice = errorText(e) }
                busy = false
            }
        }).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ic(G.IMAGE, 26.dp)
        Spacer(Modifier.width(8.dp))
        Column {
            Text("Tek seferlik fotoğraf", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(
                when { opened -> "Açıldı"; m.id <= 0 -> "yükleniyor…"; mine -> "Henüz açılmadı"; busy -> "açılıyor…"; else -> "açmak için dokun" },
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    shown?.let { bmp ->
        // SecureOn: bu pencerede ekran görüntüsü ve ekran kaydı engellenir
        Dialog(onDismissRequest = { shown = null }, properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
            Box(Modifier.fillMaxSize().background(Color.Black).clickable { shown = null }, contentAlignment = Alignment.Center) {
                Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
            }
        }
    }
}

// ───────────────────────── Zamanlanmış mesaj ─────────────────────────

private fun fmtWhen(t: Long): String = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale("tr")).format(java.util.Date(t))

@Composable
fun ScheduleDialog(chatId: String, initial: String, onScheduled: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(initial) }
    var at by remember { mutableStateOf(System.currentTimeMillis() + 3600_000) }
    var pending by remember { mutableStateOf<List<Triple<Int, String, Long>>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) { try { pending = Repo.listScheduled(chatId) } catch (_: Exception) {} }

    fun pick() {
        val c = Calendar.getInstance().apply { timeInMillis = at }
        DatePickerDialog(ctx, { _, y, mo, d ->
            TimePickerDialog(ctx, { _, h, min ->
                at = Calendar.getInstance().apply { set(y, mo, d, h, min, 0) }.timeInMillis
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Mesajı zamanla") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(text, { text = it.take(4000) }, placeholder = { Text("Mesaj") }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { pick() }) { Text("Zaman: " + fmtWhen(at)) }
                if (pending.isNotEmpty()) Text("Bekleyenler", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                for ((id, t, time) in pending) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t, maxLines = 2, fontSize = 14.sp)
                            Text(fmtWhen(time), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { scope.launch { try { Repo.cancelScheduled(chatId, id); reload++ } catch (e: Exception) { Repo.notice = errorText(e) } } }) { Text("İptal") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                if (at <= System.currentTimeMillis() + 30_000) { Repo.notice = "İleri bir zaman seç."; return@TextButton }
                scope.launch {
                    try { Repo.schedule(chatId, text, at); Repo.notice = "Mesaj zamanlandı: " + fmtWhen(at); onScheduled() }
                    catch (e: Exception) { Repo.notice = errorText(e) }
                }
            }) { Text("Zamanla") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Kapat") } },
    )
}

// ───────────────────────── İletme ─────────────────────────

@Composable
fun ForwardDialog(fromChat: String, m: Msg, onDone: () -> Unit) {
    var picked by remember { mutableStateOf(setOf<String>()) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Kime iletilsin?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (c in Repo.chats.filter { !ChatLock.isLocked(it.id) }) {
                    PickRow(c, c.id in picked, 36.dp) { picked = togglePick(picked, c.id, 20) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = picked.isNotEmpty(),
                onClick = {
                    Repo.forwardMany(fromChat, m, picked.toList())
                    Repo.notice = "${picked.size} sohbete iletiliyor."
                    onDone()
                },
            ) { Text(if (picked.isEmpty()) "İlet" else "İlet (${picked.size})") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Vazgeç") } },
    )
}

fun togglePick(picked: Set<String>, id: String, max: Int): Set<String> {
    if (id in picked) return picked - id
    if (picked.size >= max) { Repo.notice = "En fazla $max sohbet seçebilirsin."; return picked }
    return picked + id
}

@Composable
fun PickRow(c: Chat, on: Boolean, avatar: Dp, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = on, onValueChange = { onToggle() }).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(Repo.title(c), avatar, group = c.isGroup, photo = Extra.photoOf(c))
        Spacer(Modifier.width(10.dp))
        Text(Repo.title(c), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Checkbox(checked = on, onCheckedChange = null)
    }
}

// ───────────────────────── Yuvarlak video mesajı ─────────────────────────

private const val NOTE_SECONDS = 30

@Composable
fun VideoNoteRecorder(onDone: (File) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var capture by remember { mutableStateOf<VideoCapture<CamRecorder>?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var send by remember { mutableStateOf(false) }
    val preview = remember {
        PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FILL_CENTER }
    }
    DisposableEffect(Unit) {
        val future = ProcessCameraProvider.getInstance(ctx)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val pv = Preview.Builder().build()
                pv.setSurfaceProvider(preview.surfaceProvider)
                val rec = CamRecorder.Builder()
                    .setQualitySelector(QualitySelector.from(Quality.SD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                    .build()
                val vc = VideoCapture.withOutput(rec)
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, pv, vc)
                capture = vc
            } catch (e: Exception) { Repo.notice = "Kamera açılamadı." }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            send = false
            recording?.stop()
            provider?.unbindAll()
        }
    }
    LaunchedEffect(recording) {
        seconds = 0
        while (recording != null) {
            delay(1000)
            seconds++
            if (seconds >= NOTE_SECONDS) { send = true; recording?.stop() }
        }
    }

    @Suppress("MissingPermission")
    fun start() {
        val vc = capture ?: return
        val file = File(ctx.cacheDir, "note_" + System.currentTimeMillis() + ".mp4")
        val opts = FileOutputOptions.Builder(file).setFileSizeLimit(24L * 1024 * 1024).build()
        send = false
        recording = vc.output.prepareRecording(ctx, opts).withAudioEnabled().start(ContextCompat.getMainExecutor(ctx)) { ev ->
            if (ev is VideoRecordEvent.Finalize) {
                recording = null
                if (send && file.length() > 0) onDone(file) else file.delete()
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.fillMaxWidth(0.82f).aspectRatio(1f).clip(CircleShape)) {
                AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
            }
            Text(Repo.fmtDur(seconds) + " / " + Repo.fmtDur(NOTE_SECONDS), color = Color.White, modifier = Modifier.padding(16.dp))
            Button(enabled = capture != null, onClick = { if (recording == null) start() else { send = true; recording?.stop() } }) {
                Text(if (recording == null) "Kaydı başlat" else "Bitir ve gönder")
            }
            TextButton(onClick = onClose) { Text("Vazgeç", color = Color.White) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoNoteBubble(chatId: String, f: FileInfo, onMenu: () -> Unit) {
    val scope = rememberCoroutineScope()
    var file by remember(f.id) { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    Box(
        Modifier.size(200.dp).clip(CircleShape).background(Color.Black).combinedClickable(onLongClick = onMenu, onClick = tap@{
            if (file != null) { file = null; return@tap }
            if (f.id.isEmpty() || busy) return@tap
            busy = true
            scope.launch {
                try { file = Repo.fetchFile(chatId, f) } catch (e: Exception) { Repo.notice = errorText(e) }
                busy = false
            }
        }),
        contentAlignment = Alignment.Center,
    ) {
        val v = file
        if (v == null) {
            if (busy || f.id.isEmpty()) Text("yükleniyor…", color = Color.White, fontSize = 13.sp) else Ic(G.PLAY, 48.dp, Color.White)
        } else {
            val player = remember(v) { MediaPlayer() }
            DisposableEffect(v) { onDispose { try { player.release() } catch (_: Exception) {} } }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    TextureView(c).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                try {
                                    player.setDataSource(v.absolutePath)
                                    player.setSurface(Surface(st))
                                    player.setOnPreparedListener { mp ->
                                        val vw = mp.videoWidth.toFloat()
                                        val vh = mp.videoHeight.toFloat()
                                        if (vw > 0 && vh > 0) {
                                            val s = maxOf(w / vw, h / vh)
                                            setTransform(Matrix().apply { setScale(vw * s / w, vh * s / h, w / 2f, h / 2f) })
                                        }
                                        mp.start()
                                    }
                                    player.setOnCompletionListener { file = null }
                                    player.prepareAsync()
                                } catch (e: Exception) { Repo.notice = "Video oynatılamadı." }
                            }
                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                        }
                    }
                },
            )
        }
    }
}

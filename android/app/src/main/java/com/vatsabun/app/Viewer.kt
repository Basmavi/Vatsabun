package com.vatsabun.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.widget.MediaController
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

class ViewItem(val file: File, val name: String, val mime: String)

/** Açık dosyalar; zip içinden açılan dosya üste eklenir, geri tuşu bir önceki dosyaya döner. */
object Viewer {
    val stack = mutableStateListOf<ViewItem>()
    fun open(file: File, name: String, mime: String) { stack.add(ViewItem(file, name, mime)) }
    fun back() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
    fun close() = stack.clear()
}

@Composable
fun ViewerScreen() {
    val item = Viewer.stack.lastOrNull() ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var full by remember(item) { mutableStateOf(false) }
    val kind = remember(item) {
        val k = FileKinds.of(item.name, item.mime)
        if (k == FileKind.OTHER && FileKinds.looksLikeText(item.file)) FileKind.TEXT else k
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri)!!.use { out -> item.file.inputStream().use { it.copyTo(out) } }
                }
                Repo.notice = "Kaydedildi."
            } catch (e: Exception) { Repo.notice = "Kaydedilemedi." }
        }
    }

    BackHandler { Viewer.back() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { Viewer.back() }) { Text("‹", fontSize = 28.sp, color = BrandOrange) }
                Text(item.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                if (kind == FileKind.HTML && Gecko.supported) {
                    TextButton(onClick = { full = !full }) { Text(if (full) "Güvenli mod" else "Tam mod") }
                }
                TextButton(onClick = { save.launch(item.name) }) { Text("Kaydet") }
                TextButton(onClick = { openOutside(ctx, item) }) { Text("Dışarı") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                key(item) {
                    when (kind) {
                        FileKind.HTML, FileKind.SVG -> WebFile(item, kind, full)
                        FileKind.PDF -> PdfFile(item)
                        FileKind.TEXT, FileKind.OFFICE -> TextFile(item, kind)
                        FileKind.IMAGE -> ImageFile(item)
                        FileKind.VIDEO -> VideoFile(item)
                        FileKind.AUDIO -> AudioFile(item)
                        FileKind.ZIP -> ZipList(item)
                        FileKind.OTHER -> Message("Bu dosya türü VatsaBun içinde gösterilemiyor. Kaydedebilir ya da dışarıda açabilirsin.")
                    }
                }
            }
        }
    }
}

private fun openOutside(ctx: android.content.Context, item: ViewItem) {
    try {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", item.file)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (e: Exception) {
        Repo.notice = "Bu dosyayı açacak bir uygulama yok."
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Text(text) }
}

@Composable
private fun WebFile(item: ViewItem, kind: FileKind, full: Boolean) {
    if (!Gecko.supported) {
        Column(Modifier.fillMaxSize()) {
            Text("Bu telefonda Firefox motoru çalışmıyor (32 bit). Dosyanın kaynağı gösteriliyor.", Modifier.padding(12.dp), fontSize = 13.sp)
            TextFile(item, FileKind.TEXT)
        }
        return
    }
    val page = produceState<Result<ByteArray>?>(null, item) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                require(item.file.length() <= 12_000_000) { "Sayfa çok büyük." }
                val bytes = item.file.readBytes()
                // SVG bir resim olarak gömülür: içindeki betik ve dış bağlantılar çalışmaz
                if (kind == FileKind.SVG) {
                    ("<!doctype html><meta name=viewport content=\"width=device-width,initial-scale=1\">" +
                        "<body style=\"margin:0;background:#fff\"><img style=\"width:100%\" src=\"data:image/svg+xml;base64," +
                        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP) + "\">").toByteArray()
                } else bytes
            }
        }
    }.value ?: return
    val bytes = page.getOrNull() ?: return Message(page.exceptionOrNull()?.message ?: "Açılamadı.")
    val data = remember(bytes, full) { if (full && kind == FileKind.HTML) bytes else FileKinds.lockHtml(bytes) }
    val mime = remember(bytes) { if (FileKinds.isUtf8(bytes)) "text/html;charset=utf-8" else "text/html" }
    GeckoPage(data, mime, full && kind == FileKind.HTML, Modifier.fillMaxSize())
}

@Composable
private fun TextFile(item: ViewItem, kind: FileKind) {
    var size by remember { mutableFloatStateOf(14f) }
    val lines = produceState<List<String>?>(null, item) {
        value = withContext(Dispatchers.IO) {
            try {
                val limit = 1_500_000
                val text = if (kind == FileKind.OFFICE) FileKinds.officeText(item.file, item.name)
                else FileKinds.decode(item.file.inputStream().use { FileKinds.readUpTo(it, limit) })
                // çok uzun tek satırlar parçalanır ki kaydırma takılmasın
                val out = ArrayList(text.lines().flatMap { if (it.length <= 2000) listOf(it) else it.chunked(2000) })
                if (kind != FileKind.OFFICE && item.file.length() > limit) out.add("… (dosyanın yalnız başı gösteriliyor)")
                out
            } catch (e: Exception) {
                listOf("Dosya okunamadı: ${e.message ?: ""}")
            }
        }
    }.value ?: return
    val code = kind == FileKind.TEXT && FileKinds.ext(item.name) !in listOf("txt", "md", "srt")
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (kind == FileKind.OFFICE) Text("Yalnız metin gösteriliyor", Modifier.weight(1f).padding(start = 12.dp), fontSize = 12.sp)
            TextButton(onClick = { size = (size - 2f).coerceAtLeast(10f) }) { Text("A-") }
            TextButton(onClick = { size = (size + 2f).coerceAtMost(30f) }) { Text("A+") }
        }
        SelectionContainer(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                items(lines.size) { i ->
                    Text(
                        lines[i], fontSize = size.sp, lineHeight = (size * 1.4f).sp,
                        fontFamily = if (code) FontFamily.Monospace else FontFamily.Default,
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageFile(item: ViewItem) {
    val ctx = LocalContext.current
    val loader = remember {
        ImageLoader.Builder(ctx).components {
            if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
        }.build()
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var x by remember { mutableFloatStateOf(0f) }
    var y by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 8f)
                val maxX = size.width * (scale - 1f) / 2f
                val maxY = size.height * (scale - 1f) / 2f
                x = (x + pan.x).coerceIn(-maxX, maxX)
                y = (y + pan.y).coerceIn(-maxY, maxY)
            }
        },
    ) {
        AsyncImage(
            model = item.file, imageLoader = loader, contentDescription = item.name, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = x, translationY = y),
        )
    }
}

/** PDF: Android'in kendi çizicisi; aynı anda yalnız bir sayfa açılabildiği için kilitle çizilir. */
private class Pdf(file: File) {
    private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try { PdfRenderer(fd) } catch (e: Exception) { fd.close(); throw e }
    private val lock = Mutex()
    private var closed = false
    val pages = renderer.pageCount

    suspend fun render(index: Int, width: Int): Bitmap? = lock.withLock {
        withContext(Dispatchers.IO) {
            if (closed) return@withContext null
            renderer.openPage(index).use { page ->
                val height = (width.toLong() * page.height / page.width.coerceAtLeast(1)).toInt().coerceIn(1, width * 4)
                val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        }
    }

    suspend fun close() = lock.withLock {
        if (!closed) {
            closed = true
            renderer.close()
            fd.close()
        }
    }
}

@Composable
private fun PdfFile(item: ViewItem) {
    val pdf = remember { runCatching { Pdf(item.file) }.getOrNull() } ?: return Message("PDF açılamadı (bozuk ya da parolalı olabilir).")
    DisposableEffect(pdf) { onDispose { Repo.scope.launch { pdf.close() } } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = constraints.maxWidth.coerceIn(1, 1600)
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items((0 until pdf.pages).toList()) { i ->
                val bmp = produceState<Bitmap?>(null, i, width) { value = runCatching { pdf.render(i, width) }.getOrNull() }.value
                if (bmp != null) {
                    Image(bmp.asImageBitmap(), "Sayfa ${i + 1}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                } else {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.707f).background(Color.White))
                }
            }
        }
    }
}

@Composable
private fun VideoFile(item: ViewItem) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { c ->
                android.widget.VideoView(c).apply {
                    val controls = MediaController(c)
                    controls.setAnchorView(this)
                    setMediaController(controls)
                    setOnPreparedListener { start() }
                    setOnErrorListener { _, _, _ -> Repo.notice = "Bu video oynatılamıyor."; true }
                    setVideoPath(item.file.path)
                }
            },
            onRelease = { it.stopPlayback() },
        )
    }
}

@Composable
private fun AudioFile(item: ViewItem) {
    val player = remember {
        runCatching { MediaPlayer().apply { setDataSource(item.file.path); prepare(); start() } }.getOrNull()
    } ?: return Message("Bu ses oynatılamıyor.")
    DisposableEffect(player) { onDispose { player.release() } }
    var pos by remember { mutableFloatStateOf(0f) }
    var playing by remember { mutableStateOf(true) }
    val total = remember(player) { player.duration.coerceAtLeast(1).toFloat() }
    LaunchedEffect(player) {
        while (true) {
            playing = player.isPlaying
            pos = player.currentPosition.toFloat().coerceIn(0f, total)
            delay(300)
        }
    }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Ic(G.MUSIC, 72.dp, BrandOrange)
        Spacer(Modifier.height(20.dp))
        Slider(value = pos, onValueChange = { pos = it; player.seekTo(it.toInt()) }, valueRange = 0f..total)
        Text(Repo.fmtDur((pos / 1000).toInt()) + " / " + Repo.fmtDur((total / 1000).toInt()), fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        Button(onClick = { if (player.isPlaying) player.pause() else player.start(); playing = player.isPlaying }) {
            Text(if (playing) "Duraklat" else "Oynat")
        }
    }
}

@Composable
private fun ZipList(item: ViewItem) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries = produceState<Result<List<Pair<String, Long>>>?>(null, item) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(item.file).use { z -> z.entries().asSequence().filter { !it.isDirectory }.take(2000).map { it.name to it.size }.toList() }
            }
        }
    }.value ?: return
    val list = entries.getOrNull() ?: return Message("Zip açılamadı.")

    fun openEntry(name: String) {
        scope.launch {
            try {
                val out = withContext(Dispatchers.IO) {
                    // yalnız dosya adı kullanılır: zip içindeki yol klasör dışına yazamaz
                    val base = name.substringAfterLast('/').replace(Regex("[^\\p{L}\\p{N}._-]"), "_").takeLast(60).ifEmpty { "dosya" }
                    val dir = File(ctx.cacheDir, "dl/zip").apply { mkdirs() }
                    val target = File(dir, "${System.currentTimeMillis()}_$base")
                    ZipFile(item.file).use { z ->
                        z.getInputStream(z.getEntry(name)).use { input ->
                            target.outputStream().use { o ->
                                val buf = ByteArray(64 * 1024)
                                var total = 0L
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    total += n
                                    check(total <= 200_000_000) { "Dosya çok büyük." }
                                    o.write(buf, 0, n)
                                }
                            }
                        }
                    }
                    target
                }
                val base = name.substringAfterLast('/')
                val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(FileKinds.ext(base)) ?: "application/octet-stream"
                Viewer.open(out, base, mime)
            } catch (e: Exception) { Repo.notice = e.message ?: "Açılamadı (parolalı olabilir)." }
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        items(list) { (name, size) ->
            Column(Modifier.fillMaxWidth().clickable { openEntry(name) }.padding(16.dp, 10.dp)) {
                Text(name, fontSize = 15.sp)
                if (size >= 0) Text(fmtSize(size), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

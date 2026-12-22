package com.vatsabun.app

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

class GifItem(val preview: String, val full: String)

/** KLIPY GIF arama (Tenor API'si Haziran 2026'da kapandı). Anahtar derlemede KLIPY_KEY olarak verilir. */
object GifApi {
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    val enabled: Boolean get() = BuildConfig.KLIPY_KEY.isNotBlank()

    /** Bir nesnedeki tüm https .gif/.webp adreslerini (anahtar yoluyla birlikte) toplar. */
    private fun collect(o: Any?, path: String, out: MutableList<Pair<String, String>>) {
        when (o) {
            is JSONObject -> for (k in o.keys()) collect(o.opt(k), "$path/$k", out)
            is JSONArray -> for (i in 0 until o.length()) collect(o.opt(i), "$path/$i", out)
            is String -> if (o.startsWith("https://") && (o.contains(".gif") || o.contains(".webp"))) out.add(path.lowercase() to o)
        }
    }

    private fun gifUrl(file: JSONObject?, vararg sizes: String): String? {
        if (file == null) return null
        for (sz in sizes) {
            val u = file.optJSONObject(sz)?.optJSONObject("gif")?.optString("url", "") ?: ""
            if (u.startsWith("https://")) return u
        }
        return null
    }

    private fun parse(body: String): List<GifItem> {
        val j = JSONObject(body)
        val arr = j.optJSONObject("data")?.optJSONArray("data") ?: j.optJSONArray("data") ?: JSONArray()
        val items = ArrayList<GifItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val file = o.optJSONObject("file") ?: o.optJSONObject("files")
            val preview = gifUrl(file, "sm", "xs", "md", "hd")
            val full = gifUrl(file, "md", "sm", "hd", "xs")
            if (preview != null && full != null) {
                items.add(GifItem(preview, if (Store.dataSaver) (gifUrl(file, "sm", "xs", "md") ?: full) else full))
                continue
            }
            val urls = ArrayList<Pair<String, String>>()
            collect(o, "", urls)
            val g = urls.firstOrNull { it.second.contains(".gif") }?.second ?: continue
            items.add(GifItem(g, g))
        }
        return items
    }

    suspend fun search(q: String): List<GifItem> = withContext(Dispatchers.IO) {
        val key = Uri.encode(BuildConfig.KLIPY_KEY.trim())
        var lastErr = ""
        // belgelerde iki alan adı geçiyor; sırayla dener
        for (host in listOf("api.klipy.com", "api.klipy.co")) {
            val base = "https://$host/api/v1/$key/gifs/"
            val url = (if (q.isBlank()) base + "trending?" else base + "search?q=" + Uri.encode(q) + "&") +
                "page=1&per_page=24&customer_id=vatsabun"
            try {
                client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val body = r.body?.string() ?: ""
                    if (!r.isSuccessful) {
                        lastErr = "GIF servisi hata verdi (${r.code}) $host: " + body.take(120).replace("\n", " ")
                    } else {
                        val items = try { parse(body) } catch (e: Exception) { lastErr = "Yanıt okunamadı ($host): " + body.take(120); null }
                        if (items != null) {
                            if (items.isEmpty() && body.isNotBlank()) lastErr = "Sonuç boş ($host). Yanıt: " + body.take(160)
                            else return@withContext items
                        }
                    }
                }
            } catch (e: Exception) {
                lastErr = "Bağlanılamadı ($host): ${e.javaClass.simpleName} ${e.message ?: ""}"
            }
        }
        throw IllegalStateException(lastErr.ifEmpty { "GIF yüklenemedi." })
    }

    /** GIF'i indirip önbelleğe yazar; Repo.sendFile ile şifreli dosya olarak gönderilir. */
    suspend fun download(ctx: Context, item: GifItem): File = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(item.full).build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("GIF indirilemedi.")
            val bytes = r.body?.bytes() ?: throw IllegalStateException("GIF boş geldi.")
            if (bytes.size > Repo.MAX_FILE_BYTES) throw IllegalStateException("GIF çok büyük.")
            File(ctx.cacheDir, "gif_${System.currentTimeMillis()}.gif").also { it.writeBytes(bytes) }
        }
    }
}

@Composable
fun gifLoader(): ImageLoader {
    val ctx = LocalContext.current
    return remember {
        ImageLoader.Builder(ctx).components {
            if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
        }.build()
    }
}

/** Tam ekran GIF seçici: arama kutusu + ızgara. */
@Composable
fun GifPicker(onPick: (File) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val loader = gifLoader()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var gifs by remember { mutableStateOf<List<GifItem>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    fun load(q: String) {
        scope.launch {
            busy = true; err = null
            try {
                gifs = GifApi.search(q)
                if (gifs.isEmpty()) err = "GIF bulunamadı."
            } catch (e: Exception) { err = e.message ?: "GIF yüklenemedi." }
            busy = false
        }
    }
    LaunchedEffect(Unit) { if (GifApi.enabled) load("") }
    // yazdıkça kısa bekleyip ara
    LaunchedEffect(query) {
        if (!GifApi.enabled) return@LaunchedEffect
        delay(450)
        load(query.trim())
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        placeholder = { Text("GIF ara") }, singleLine = true,
                        modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { load(query.trim()) }),
                    )
                    TextButton(onClick = onClose) { Ic(G.CLOSE, 22.dp) }
                }
                if (!GifApi.enabled) {
                    Text(
                        "GIF anahtarı eklenmemiş. GitHub depo ayarlarına KLIPY_KEY adlı bir gizli anahtar ekleyip yeniden derle.",
                        modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    if (busy) Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                    err?.let { Text(it, modifier = Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error, fontSize = 14.sp) }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        contentPadding = PaddingValues(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(gifs) { g ->
                            AsyncImage(
                                model = ImageRequest.Builder(ctx).data(g.preview).crossfade(true).build(),
                                imageLoader = loader, contentDescription = "GIF",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable {
                                        scope.launch {
                                            try { onPick(GifApi.download(ctx, g)) }
                                            catch (e: Exception) { Repo.notice = e.message ?: "GIF indirilemedi." }
                                        }
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Sohbet içinde görsel/GIF: şifreyi çözüp küçük resim olarak gösterir, dokununca açar. */
@Composable
fun ImageBubble(chatId: String, f: FileInfo, onOpen: () -> Unit, onLong: () -> Unit, box: androidx.compose.ui.unit.Dp = 220.dp) {
    val ctx = LocalContext.current
    val loader = gifLoader()
    var file by remember(f.id) { mutableStateOf<File?>(null) }
    var failed by remember(f.id) { mutableStateOf(false) }
    var allowed by remember(f.id) { mutableStateOf(!Store.dataSaver) }
    LaunchedEffect(f.id, allowed) {
        if (!allowed) return@LaunchedEffect
        try { if (f.size <= 10L * 1024 * 1024) file = Repo.fetchFile(chatId, f) else failed = true }
        catch (e: Exception) { failed = true }
    }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
    val mod = Modifier.size(width = box, height = box).clip(shape)
        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
        .combinedClickableCompat({ if (allowed) onOpen() else allowed = true }, onLong)
    Box(mod, contentAlignment = Alignment.Center) {
        val fl = file
        when {
            fl != null -> AsyncImage(
                model = ImageRequest.Builder(ctx).data(fl).build(), imageLoader = loader,
                contentDescription = f.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
            !allowed -> Text("Dokunarak yükle", fontSize = 13.sp)
            failed -> Text("Görsel açılamadı", fontSize = 13.sp)
            else -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit, onLong: () -> Unit): Modifier =
    this.then(Modifier.combinedClickable(onClick = onClick, onLongClick = onLong))

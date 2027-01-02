package com.vatsabun.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Tam ekran kaplamalar (kanallar, yıldızlılar, QR). */
object Nav {
    var overlay by mutableStateOf<String?>(null)
    /** "Bilgiler" sekmesinde açık olan ayar sayfası. */
    var settings by mutableStateOf<String?>(null)
}

// ───────────────────────── Anket ─────────────────────────

@Composable
fun PollCreateDialog(onSend: (String, List<String>, Boolean) -> Unit, onClose: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val opts = remember { mutableStateListOf("", "") }
    var multi by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Anket oluştur") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(q, { q = it.take(200) }, label = { Text("Soru") })
                opts.forEachIndexed { i, v ->
                    OutlinedTextField(v, { opts[i] = it.take(80) }, label = { Text("Seçenek ${i + 1}") }, singleLine = true)
                }
                if (opts.size < 10) TextButton(onClick = { opts.add("") }) { Text("Seçenek ekle") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Birden çok seçenek", Modifier.weight(1f))
                    Switch(multi, { multi = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = q.isNotBlank() && opts.count { it.isNotBlank() } >= 2,
                onClick = { onSend(q.trim(), opts.toList(), multi) },
            ) { Text("Gönder") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Vazgeç") } },
    )
}

@Composable
fun PollBubble(chatId: String, m: Msg) {
    val p = m.poll ?: return
    val me = Repo.me?.id
    val votes = Repo.votes[m.id] ?: emptyList()
    val mine = votes.firstOrNull { it.first == me }?.second ?: emptyList()
    val total = votes.count { it.second.isNotEmpty() }
    Column(Modifier.widthIn(min = 220.dp, max = 280.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Ic(G.POLL, 18.dp); Spacer(Modifier.width(6.dp)); Text("Anket", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(p.q, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 2.dp))
        Text(if (p.multi) "Birden çok seçenek seçebilirsin" else "Tek seçenek", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        p.options.forEachIndexed { i, o ->
            val n = votes.count { i in it.second }
            val sel = i in mine
            val frac = if (total == 0) 0f else n.toFloat() / total
            Box(
                Modifier.padding(top = 6.dp).fillMaxWidth().height(38.dp).clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                    .clickable(enabled = m.id > 0) {
                        val next = if (p.multi) { if (sel) mine - i else mine + i } else { if (sel) emptyList() else listOf(i) }
                        Repo.vote(chatId, m, next.sorted())
                    },
            ) {
                if (frac > 0f) Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(BrandOrange.copy(alpha = 0.35f)))
                Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (sel) { Ic(G.CHECK, 16.dp); Spacer(Modifier.width(6.dp)) }
                    Text(o, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$n", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Text("$total oy", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
    }
}

// ───────────────────────── Konum ─────────────────────────

object Loc {
    /** Son bilinen konumu ya da tek seferlik güncellemeyi verir. İzin önceden alınmış olmalı. */
    @Suppress("DEPRECATION", "MissingPermission")
    fun fetch(ctx: Context, cb: (Location?) -> Unit) {
        try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val provs = lm.getProviders(true)
            var best: Location? = null
            for (p in provs) {
                val l = try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } ?: continue
                if (best == null || l.time > best!!.time) best = l
            }
            if (best != null && System.currentTimeMillis() - best!!.time < 10 * 60 * 1000) { cb(best); return }
            val prov = when {
                provs.contains(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                provs.contains(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> { cb(best); return }
            }
            var done = false
            val h = android.os.Handler(Looper.getMainLooper())
            val lis = object : LocationListener {
                override fun onLocationChanged(l: Location) { if (!done) { done = true; cb(l) } }
                @Deprecated("old") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            }
            lm.requestSingleUpdate(prov, lis, Looper.getMainLooper())
            h.postDelayed({ if (!done) { done = true; try { lm.removeUpdates(lis) } catch (_: Exception) {}; cb(best) } }, 20000)
        } catch (e: Exception) { cb(null) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LocBubble(m: Msg, onMenu: () -> Unit) {
    val l = m.loc ?: return
    val ctx = LocalContext.current
    Column(
        Modifier.widthIn(min = 200.dp).combinedClickable(onClick = {
            val geo = Uri.parse("geo:${l.lat},${l.lon}?q=${l.lat},${l.lon}")
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, geo)) }
            catch (_: ActivityNotFoundException) {
                try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=${l.lat},${l.lon}"))) }
                catch (_: Exception) { Repo.notice = "Haritayı açacak uygulama yok." }
            }
        }, onLongClick = onMenu).padding(vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Ic(G.LOC, 28.dp); Spacer(Modifier.width(8.dp))
            Column {
                val live = l.until > System.currentTimeMillis()
                Text(if (l.until <= 0) "Konum" else if (live) "Canlı konum · " + fmtListTime(l.until) + " saatine kadar" else "Canlı konum (bitti)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("%.5f, %.5f".format(l.lat, l.lon), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("Haritada aç", fontSize = 13.sp, color = BrandOrange, modifier = Modifier.padding(top = 4.dp))
        if (m.id > 0 && LiveLocationService.activeMsgId == m.id) {
            TextButton(onClick = { LiveLocationService.stop(ctx) }) { Text("Paylaşımı durdur") }
        }
    }
}

// ───────────────────────── Kaybolan mesajlar ─────────────────────────

fun ttlName(s: Int): String = when (s) { 86400 -> "24 saat"; 604800 -> "7 gün"; 2592000 -> "30 gün"; else -> "Kapalı" }

@Composable
fun TtlSection(chat: Chat, canEdit: Boolean) {
    SectionTitle("KAYBOLAN MESAJLAR")
    for (s in listOf(0, 86400, 604800, 2592000)) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = canEdit) { Repo.setTtl(chat.id, s) }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = chat.ttl == s, onClick = null, enabled = canEdit)
            Spacer(Modifier.width(10.dp))
            Text(ttlName(s), fontSize = 16.sp, modifier = Modifier.padding(vertical = 10.dp))
        }
    }
    Text(
        if (canEdit) "Açıkken bundan sonra gönderilen mesajlar seçilen süre sonunda herkesten silinir. Süre mesajın gönderildiği andan başlar; alıcı ekran görüntüsü alabilir."
        else "Bu ayarı yalnızca grup yöneticisi değiştirebilir.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp),
    )
}

// ───────────────────────── Sohbet kilidi ─────────────────────────

object ChatLock {
    var locked by mutableStateOf<Set<String>>(emptySet())
    private var loaded = false

    private fun load() {
        if (loaded) return
        loaded = true
        locked = (Store.getString("locked_chats") ?: "").split(',').filter { it.isNotBlank() }.toSet()
    }

    fun isLocked(id: String): Boolean { load(); return id in locked }
    fun clear() { locked = emptySet(); loaded = false; Store.putString("locked_chats", null); Store.putString("lock_pin", null) }

    fun hasPin(): Boolean = !Store.getString("lock_pin").isNullOrEmpty()

    private fun hash(pin: String, salt: String): String =
        MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray()).joinToString("") { "%02x".format(it) }

    fun setPin(pin: String) {
        val salt = java.util.UUID.randomUUID().toString()
        Store.putString("lock_pin", salt + ":" + hash(pin, salt))
    }

    fun check(pin: String): Boolean {
        val s = Store.getString("lock_pin") ?: return false
        val salt = s.substringBefore(':')
        return hash(pin, salt) == s.substringAfter(':')
    }

    fun set(id: String, on: Boolean) {
        load()
        locked = if (on) locked + id else locked - id
        Store.putString("locked_chats", locked.joinToString(","))
        if (on) Media.hideChat(id)
    }
}

@Composable
fun PinDialog(title: String, hint: String, onOk: (String) -> Unit, onClose: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column {
                Text(hint, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    pin, { pin = it.filter { c -> c.isDigit() }.take(8) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
            }
        },
        confirmButton = { TextButton(enabled = pin.length >= 4, onClick = { onOk(pin) }) { Text("Tamam") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Vazgeç") } },
    )
}

@Composable
fun LockSwitchRow(chatId: String) {
    var askNew by remember { mutableStateOf(false) }
    val on = ChatLock.isLocked(chatId)
    SectionTitle("GİZLİLİK")
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Sohbeti kilitle", fontSize = 16.sp)
            Text("Sohbet listeden gizlenir; \"Kilitli sohbetler\" bölümünden PIN ile açılır.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, { v -> if (v && !ChatLock.hasPin()) askNew = true else ChatLock.set(chatId, v) })
    }
    if (askNew) PinDialog("PIN belirle", "4-8 haneli bir PIN seç. Unutursan kilitli sohbetlere erişemezsin.", onOk = { ChatLock.setPin(it); ChatLock.set(chatId, true); askNew = false }, onClose = { askNew = false })
}

/** Ana listenin sonunda: kilitli sohbetler satırı + PIN sorusu + liste. */
@Composable
fun LockedChatsRow(onOpenChat: (String) -> Unit) {
    if (ChatLock.locked.none { id -> Repo.chats.any { it.id == id } }) return
    var askPin by remember { mutableStateOf(false) }
    var showList by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { askPin = true }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Ic(G.LOCK, 22.dp); Spacer(Modifier.width(14.dp)); Text("Kilitli sohbetler", fontSize = 16.sp)
    }
    if (askPin) PinDialog("Kilitli sohbetler", if (wrong) "PIN yanlış, tekrar dene." else "PIN'ini gir.", onOk = { if (ChatLock.check(it)) { askPin = false; wrong = false; showList = true } else wrong = true }, onClose = { askPin = false; wrong = false })
    if (showList) {
        AlertDialog(
            onDismissRequest = { showList = false },
            title = { Text("Kilitli sohbetler") },
            text = {
                Column {
                    for (c in Repo.chats.filter { it.id in ChatLock.locked }) {
                        Text(Repo.title(c), fontSize = 17.sp, modifier = Modifier.fillMaxWidth().clickable { showList = false; onOpenChat(c.id) }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showList = false }) { Text("Kapat") } },
        )
    }
}

// ───────────────────────── Yıldızlı mesajlar (yalnızca bu cihazda) ─────────────────────────

data class StarItem(val chatId: String, val msgId: Int, val chatName: String, val sender: String, val text: String, val at: Long)

object Starred {
    val items = mutableStateListOf<StarItem>()
    private var loaded = false

    private fun load() {
        if (loaded) return
        loaded = true
        try {
            val a = JSONArray(Store.getString("starred") ?: "[]")
            for (i in 0 until a.length()) a.getJSONObject(i).let {
                items.add(StarItem(it.getString("c"), it.getInt("m"), it.optString("n"), it.optString("s"), it.optString("t"), it.optLong("a")))
            }
        } catch (_: Exception) {}
    }

    private fun save() {
        val a = JSONArray()
        for (s in items) a.put(JSONObject().put("c", s.chatId).put("m", s.msgId).put("n", s.chatName).put("s", s.sender).put("t", s.text).put("a", s.at))
        Store.putString("starred", a.toString())
    }

    fun has(chatId: String, msgId: Int): Boolean { load(); return items.any { it.chatId == chatId && it.msgId == msgId } }

    fun toggle(chat: Chat, m: Msg) {
        load()
        val ex = items.firstOrNull { it.chatId == chat.id && it.msgId == m.id }
        if (ex != null) items.remove(ex)
        else items.add(0, StarItem(chat.id, m.id, Repo.title(chat), Repo.senderName(chat, m.senderId), (m.text ?: "").take(500), m.createdAt))
        save()
    }

    fun ensureLoaded() = load()

    fun clear() { items.clear(); loaded = false; Store.putString("starred", null) }
}

@Composable
fun StarredScreen(onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    androidx.activity.compose.BackHandler { onBack() }
    Starred.ensureLoaded()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
        BackBar("Yıldızlı mesajlar", null, onBack)
        if (Starred.items.isEmpty()) Text("Henüz yıldızlı mesajın yok. Bir mesaja uzun basıp \"Yıldızla\"yı seç. Yıldızlar yalnızca bu cihazda saklanır.", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.fillMaxSize()) {
            items(Starred.items.toList(), key = { it.chatId + "#" + it.msgId }) { s ->
                Column(Modifier.fillMaxWidth().clickable { onOpenChat(s.chatId) }.padding(16.dp, 10.dp)) {
                    Row {
                        Text("${s.sender} · ${s.chatName}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BrandOrange, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(fmtListTime(s.at), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(s.text, fontSize = 15.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
}

// ───────────────────────── QR ile kişi ekle ─────────────────────────

private suspend fun fetchUser(id: String): UserLite = withContext(Dispatchers.IO) {
    val r = Api.request("GET", "/api/users/" + java.net.URLEncoder.encode(id, "UTF-8"))
    val u = JSONObject(r.text).getJSONObject("user")
    UserLite(u.getString("id"), u.optString("name", "?"), u.optString("about", ""), u.getString("publicKey"), u.optDouble("avatarV", 0.0).toLong())
}

private fun qrBitmap(text: String): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 512, 512)
    val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
    for (x in 0 until 512) for (y in 0 until 512) bmp.setPixel(x, y, if (m.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
    return bmp
}

@Composable
fun QrScreen(onBack: () -> Unit, onOpened: (String) -> Unit) {
    androidx.activity.compose.BackHandler { onBack() }
    val me = Repo.me
    val scope = rememberCoroutineScope()
    val bmp = remember(me?.id) { me?.let { qrBitmap("vatsabun://u/" + it.id) } }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r ->
        val txt = r.contents ?: return@rememberLauncherForActivityResult
        val id = txt.removePrefix("vatsabun://u/").takeIf { txt.startsWith("vatsabun://u/") && it.isNotBlank() }
        if (id == null) { Repo.notice = "Bu bir VatsaBun kişi kodu değil."; return@rememberLauncherForActivityResult }
        scope.launch {
            try { onOpened(Repo.openDirect(fetchUser(id))) } catch (e: Exception) { Repo.notice = errorText(e) }
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
        BackBar("QR kodum", null, onBack)
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (bmp != null) Image(bmp.asImageBitmap(), "QR", Modifier.size(260.dp))
            Spacer(Modifier.height(10.dp))
            Text(me?.name ?: "", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Arkadaşın bu kodu \"QR tara\" ile okutunca seninle sohbet açabilir.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
            Button(onClick = {
                scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setBeepEnabled(false).setPrompt("Arkadaşının QR kodunu okut"))
            }) { Text("QR tara") }
        }
    }
}

// ───────────────────────── Çıkartma ─────────────────────────

object Sticker {
    /** Seçilen resmi ortadan kare kırpıp 512x512 PNG yapar, önbellekte bir dosyaya yazar. */
    suspend fun make(uri: Uri): File = withContext(Dispatchers.Default) {
        val bytes = Extra.prepareImage(uri, 1024, 92)
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalStateException("Resim okunamadı")
        val side = minOf(src.width, src.height)
        val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = Bitmap.createScaledBitmap(sq, 512, 512, true)
        val f = File(Repo.app.cacheDir, "sticker_" + System.currentTimeMillis() + ".png")
        f.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        f
    }
}

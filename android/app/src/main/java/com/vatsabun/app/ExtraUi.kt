package com.vatsabun.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Sunucudan (Authorization başlığıyla) bir fotoğraf yükler. Yüklenemezse hiçbir şey çizmez. */
@Composable
fun PhotoImage(url: String, modifier: Modifier = Modifier, crop: Boolean = true) {
    val ctx = LocalContext.current
    val req = remember(url, Api.token) {
        ImageRequest.Builder(ctx).data(url).apply { Api.token?.let { addHeader("Authorization", "Bearer $it") } }.build()
    }
    AsyncImage(req, null, modifier, contentScale = if (crop) ContentScale.Crop else ContentScale.Fit)
}

private fun friendlyTime(ms: Long): String = fmtTime(ms)

// =====================================================================
// Durumlar
// =====================================================================
private val StatusColors = listOf("#18B764", "#FF8A00", "#1E88E5", "#8E24AA", "#E53935", "#37474F")

private fun parseColor(s: String): Color = try { Color(android.graphics.Color.parseColor(s)) } catch (_: Exception) { Color(0xFF18B764) }

@Composable
fun StatusTab() {
    val scope = rememberCoroutineScope()
    var viewer by remember { mutableStateOf<StatusGroup?>(null) }
    var composeText by remember { mutableStateOf(false) }
    var photo by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { photo = Extra.prepareImage(uri, 1280, 80) } catch (e: Exception) { Repo.notice = "Resim okunamadı." }
        }
    }
    LaunchedEffect(Unit) { try { Extra.refreshStatuses() } catch (_: Exception) { } }
    val me = Repo.me

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            val mine = Extra.statusMine
            Row(
                Modifier.fillMaxWidth().clickable(enabled = mine != null) { viewer = mine }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.then(if (mine != null) Modifier.border(BorderStroke(2.dp, BrandGreen), CircleShape).padding(3.dp) else Modifier)) {
                    Avatar(me?.name ?: "?", 52.dp, photo = me?.let { Extra.userPhoto(it.id, it.avatarV) })
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Durumum", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(
                        if (mine == null) "24 saat görünen bir durum ekle" else "${mine.items.size} durum - ${friendlyTime(mine.items.last().createdAt)}",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = { composeText = true }, enabled = !busy) { Ic(G.EDIT, 18.dp); Spacer(Modifier.width(4.dp)); Text("Yazı") }
                Spacer(Modifier.width(6.dp))
                OutlinedButton(onClick = { picker.launch("image/*") }, enabled = !busy) { Ic(G.IMAGE, 18.dp); Spacer(Modifier.width(4.dp)); Text("Foto") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            Text(
                "Durumlar uçtan uca şifreli değildir; sunucuda 24 saat saklanıp silinir. Yalnız ortak sohbetin olan ve gizlilik ayarının izin verdiği kişiler görür.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(14.dp, 8.dp),
            )
            Text("Son güncellemeler", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BrandOrange, modifier = Modifier.padding(14.dp, 4.dp))
            if (Extra.statusOthers.isEmpty()) {
                Text("Henüz kimsenin durumu yok.", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(14.dp))
            }
        }
        items(Extra.statusOthers, key = { it.userId }) { g ->
            val unseen = g.items.any { !it.viewed }
            val v = Repo.chats.flatMap { it.members }.find { it.id == g.userId }?.avatarV ?: 0L
            Row(
                Modifier.fillMaxWidth().clickable { viewer = g }.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.border(BorderStroke(2.dp, if (unseen) BrandGreen else MaterialTheme.colorScheme.outline), CircleShape).padding(3.dp)) {
                    Avatar(g.name, 48.dp, photo = Extra.userPhoto(g.userId, v))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(g.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Text(friendlyTime(g.items.last().createdAt), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (composeText) TextStatusDialog(onClose = { composeText = false }) { text, bg ->
        scope.launch {
            busy = true
            try { Extra.postTextStatus(text, bg) } catch (e: Exception) { Repo.notice = errorText(e) }
            busy = false
        }
    }
    photo?.let { bytes ->
        var caption by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { photo = null },
            title = { Text("Fotoğraf durumu") },
            text = {
                OutlinedTextField(caption, { caption = it.take(300) }, label = { Text("Açıklama (isteğe bağlı)") }, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(onClick = {
                    photo = null
                    scope.launch {
                        busy = true
                        try { Extra.postPhotoStatus(bytes, caption.trim()) } catch (e: Exception) { Repo.notice = errorText(e) }
                        busy = false
                    }
                }) { Text("Paylaş") }
            },
            dismissButton = { TextButton(onClick = { photo = null }) { Text("Vazgeç") } },
        )
    }
    viewer?.let { StatusViewer(it) { viewer = null } }
}

@Composable
private fun TextStatusDialog(onClose: () -> Unit, onPost: (String, String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var bg by remember { mutableStateOf(StatusColors[0]) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Yazılı durum") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(12.dp)).background(parseColor(bg)), contentAlignment = Alignment.Center) {
                    Text(text.ifEmpty { "Bir şeyler yaz" }, color = Color.White, fontSize = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(12.dp))
                }
                OutlinedTextField(text, { text = it.take(700) }, label = { Text("Metin") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (c in StatusColors) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(parseColor(c))
                                .border(BorderStroke(if (c == bg) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface), CircleShape)
                                .clickable { bg = c },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) { onPost(text.trim(), bg); onClose() } }) { Text("Paylaş") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Vazgeç") } },
    )
}

@Composable
private fun StatusViewer(group: StatusGroup, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val mine = group.userId == Repo.me?.id
    var idx by remember { mutableIntStateOf(group.items.indexOfFirst { !it.viewed }.coerceAtLeast(0)) }
    var paused by remember { mutableStateOf(false) }
    var viewers by remember { mutableStateOf<List<Pair<String, Long>>?>(null) }
    val item = group.items.getOrNull(idx)

    fun next() { if (idx + 1 < group.items.size) idx++ else onClose() }
    fun prev() { if (idx > 0) idx-- }

    LaunchedEffect(item?.id) {
        val it = item ?: return@LaunchedEffect
        if (!mine) Extra.markViewed(it.id)
    }
    LaunchedEffect(idx, paused) {
        if (!paused) { delay(5000); next() }
    }
    BackHandler { onClose() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black).pointerInput(idx) {
                detectTapGestures(
                    onTap = { o -> if (o.x < size.width / 3f) prev() else next() },
                    onPress = { paused = true; tryAwaitRelease(); paused = false },
                )
            },
        ) {
            if (item != null) {
                if (item.kind == "image") {
                    PhotoImage(Extra.statusMedia(item.id), Modifier.fillMaxSize(), crop = false)
                    if (item.caption.isNotEmpty()) {
                        Text(
                            item.caption, color = Color.White, fontSize = 16.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0x99000000)).padding(12.dp).navigationBarsPadding().padding(bottom = if (mine) 56.dp else 0.dp),
                        )
                    }
                } else {
                    Box(Modifier.fillMaxSize().background(parseColor(item.bg)), contentAlignment = Alignment.Center) {
                        Text(item.text, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.padding(28.dp))
                    }
                }
            }
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (i in group.items.indices) {
                        Box(Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(if (i <= idx) Color.White else Color(0x55FFFFFF)))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(group.name, 34.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (mine) "Durumum" else group.name, color = Color.White, fontWeight = FontWeight.Bold)
                        if (item != null) Text(friendlyTime(item.createdAt), color = Color(0xCCFFFFFF), fontSize = 12.sp)
                    }
                    TextButton(onClick = onClose) { Text("Kapat", color = Color.White) }
                }
            }
            if (mine && item != null) {
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = {
                        paused = true
                        scope.launch { viewers = try { Extra.statusViewers(item.id) } catch (_: Exception) { emptyList() } }
                    }) { Ic(G.INFO, 18.dp, Color.White); Spacer(Modifier.width(6.dp)); Text("Görüntülenme: ${item.views}", color = Color.White) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        scope.launch {
                            try { Extra.deleteStatus(item.id) } catch (e: Exception) { Repo.notice = errorText(e) }
                            onClose()
                        }
                    }) { Ic(G.TRASH, 18.dp, Color.White); Spacer(Modifier.width(6.dp)); Text("Sil", color = Color.White) }
                }
            }
        }
    }
    viewers?.let { list ->
        AlertDialog(
            onDismissRequest = { viewers = null; paused = false },
            title = { Text("Görenler") },
            text = {
                Column {
                    if (list.isEmpty()) Text("Henüz kimse görmedi.")
                    for ((n, t) in list) Text("$n  -  ${friendlyTime(t)}", modifier = Modifier.padding(vertical = 4.dp))
                }
            },
            confirmButton = { TextButton(onClick = { viewers = null; paused = false }) { Text("Tamam") } },
        )
    }
}

// =====================================================================
// Topluluklar
// =====================================================================
@Composable
fun CommunitiesTab(onOpenChat: (String) -> Unit) {
    var open by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { try { Extra.refreshCommunities() } catch (_: Exception) { } }
    val cur = Extra.communities.find { it.id == open }
    if (cur != null) {
        BackHandler { open = null }
        CommunityDetail(cur, onBack = { open = null }, onOpenChat = onOpenChat)
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { creating = true }, modifier = Modifier.fillMaxWidth()) { Ic(G.PLUS, 18.dp, Color.White); Spacer(Modifier.width(6.dp)); Text("Topluluk oluştur") }
                Button(onClick = { Nav.overlay = "channels" }, modifier = Modifier.fillMaxWidth()) { Ic(G.COMMUNITY, 18.dp, Color.White); Spacer(Modifier.width(6.dp)); Text("Kanallar") }
                Text(
                    "Topluluk, ilgili grupları tek çatı altında toplar ve bir Duyurular grubu içerir. Gruplara katılma, şifreli anahtar gerektiği için ilgili grubun yöneticisinin onayıyla olur.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (Extra.requests.isNotEmpty()) {
                Text("Bekleyen katılma istekleri", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BrandOrange, modifier = Modifier.padding(14.dp, 4.dp))
            }
        }
        items(Extra.requests, key = { it.communityId + it.chatId + it.userId }) { r ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.name, fontWeight = FontWeight.SemiBold)
                    Text("${r.chatName} grubuna katılmak istiyor", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { scope.launch { try { Extra.approve(r) } catch (e: Exception) { Repo.notice = errorText(e) } } }) { Text("Onayla") }
                TextButton(onClick = { scope.launch { try { Extra.reject(r) } catch (e: Exception) { Repo.notice = errorText(e) } } }) { Text("Reddet") }
            }
        }
        item {
            if (Extra.requests.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            if (Extra.communities.isEmpty()) {
                Text("Henüz bir topluluğun yok.", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(14.dp))
            }
        }
        items(Extra.communities, key = { it.id }) { c ->
            Row(Modifier.fillMaxWidth().clickable { open = c.id }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(BrandGreen), contentAlignment = Alignment.Center) { Ic(G.COMMUNITY, 28.dp, Color.White) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${c.groups.size} grup - ${c.members} üye", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider(Modifier.padding(start = 76.dp), color = MaterialTheme.colorScheme.surfaceVariant)
        }
    }
    if (creating) CreateCommunityDialog { creating = false }
}

@Composable
private fun CreateCommunityDialog(onClose: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val contacts = remember { Extra.contacts() }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Yeni topluluk") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Topluluk adı") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(desc, { desc = it.take(300) }, label = { Text("Açıklama (isteğe bağlı)") }, modifier = Modifier.fillMaxWidth())
                Text("Duyurular grubuna eklenecek kişiler (en az 1):", fontSize = 13.sp)
                Column(Modifier.height(170.dp).androidxScroll()) {
                    if (contacts.isEmpty()) Text("Önce birkaç kişiyle sohbet başlat.", fontSize = 13.sp)
                    for (m in contacts) {
                        Row(Modifier.fillMaxWidth().clickable { chosen = if (m.id in chosen) chosen - m.id else chosen + m.id }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(m.id in chosen, { chosen = if (it) chosen + m.id else chosen - m.id })
                            Text(m.name)
                        }
                    }
                }
                err?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                if (name.isBlank()) { err = "Bir ad yaz."; return@TextButton }
                if (chosen.isEmpty()) { err = "En az bir kişi seç."; return@TextButton }
                scope.launch {
                    busy = true; err = null
                    try {
                        val users = contacts.filter { it.id in chosen }.map { UserLite(it.id, it.name, it.about, it.publicKey) }
                        Extra.createCommunity(name, desc, users)
                        onClose()
                    } catch (e: Exception) { err = errorText(e) }
                    busy = false
                }
            }) { Text(if (busy) "..." else "Oluştur") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Vazgeç") } },
    )
}

@Composable
private fun Modifier.androidxScroll(): Modifier =
    this.then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()))

@Composable
private fun CommunityDetail(c: Community, onBack: () -> Unit, onOpenChat: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val admin = c.role == "admin"
    var editing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("< Geri") }
            Spacer(Modifier.weight(1f))
            if (admin) TextButton(onClick = { editing = true }) { Text("Düzenle") }
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(c.name, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            if (c.description.isNotEmpty()) Text(c.description, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("${c.members} üye", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().clickable { onOpenChat(c.announceChatId) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(BrandOrange), contentAlignment = Alignment.Center) { Ic(G.CHAT, 24.dp, Color.White) }
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Duyurular", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(if (admin) "Üye eklemek için bu grubun bilgi ekranından kişi ekle" else "Topluluk duyuruları", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        Text("Gruplar", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = BrandOrange, modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp))
        if (c.groups.isEmpty()) Text("Henüz grup eklenmedi.", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (g in c.groups) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(g.name, 44.dp, group = true, photo = Extra.chatPhoto(g.chatId, g.avatarV))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(g.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${g.members} üye", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when {
                    g.joined -> TextButton(onClick = { onOpenChat(g.chatId) }) { Text("Aç") }
                    g.requested -> Text("İstek gönderildi", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> OutlinedButton(onClick = {
                        scope.launch { try { Extra.requestJoin(c.id, g.chatId) } catch (e: Exception) { Repo.notice = errorText(e) } }
                    }) { Text("Katıl") }
                }
                if (admin) TextButton(onClick = {
                    scope.launch { try { Extra.unlinkGroup(c.id, g.chatId) } catch (e: Exception) { Repo.notice = errorText(e) } }
                }) { Ic(G.TRASH, 18.dp) }
            }
        }
        if (admin) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Ic(G.PLUS, 18.dp, Color.White); Spacer(Modifier.width(6.dp)); Text("Gruba ekle") }
                OutlinedButton(onClick = { deleting = true }, modifier = Modifier.fillMaxWidth()) { Text("Topluluğu sil (gruplar silinmez)") }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (editing) {
        var n by remember { mutableStateOf(c.name) }
        var d by remember { mutableStateOf(c.description) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Topluluğu düzenle") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(n, { n = it.take(60) }, label = { Text("Ad") }, singleLine = true)
                    OutlinedTextField(d, { d = it.take(300) }, label = { Text("Açıklama") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    editing = false
                    scope.launch { try { Extra.editCommunity(c.id, n, d) } catch (e: Exception) { Repo.notice = errorText(e) } }
                }) { Text("Kaydet") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Vazgeç") } },
        )
    }
    if (adding) {
        val me = Repo.me?.id
        val linked = c.groups.map { it.chatId }.toSet()
        val cand = Repo.chats.filter { it.isGroup && it.id != c.announceChatId && it.id !in linked && it.members.any { m -> m.id == me && m.role == "admin" } }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Hangi grup eklensin?") },
            text = {
                Column(Modifier.height(220.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    if (cand.isEmpty()) Text("Yöneticisi olduğun, henüz bağlı olmayan grup yok.")
                    for (g in cand) {
                        Text(
                            Repo.title(g),
                            modifier = Modifier.fillMaxWidth().clickable {
                                adding = false
                                scope.launch { try { Extra.linkGroup(c.id, g.id) } catch (e: Exception) { Repo.notice = errorText(e) } }
                            }.padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { adding = false }) { Text("Kapat") } },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Topluluk silinsin mi?") },
            text = { Text("Duyurular grubu ve diğer gruplar silinmez, yalnız topluluk bağı kalkar.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    scope.launch { try { Extra.deleteCommunity(c.id); onBack() } catch (e: Exception) { Repo.notice = errorText(e) } }
                }) { Text("Sil") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Vazgeç") } },
        )
    }
}

// =====================================================================
// Ayarlar: fotoğraf, gizlilik, doğrulama
// =====================================================================
@Composable
fun ProfileExtras() {
    val me = Repo.me ?: return
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { Extra.setMyPhoto(Extra.prepareImage(uri, 512, 85)) } catch (e: Exception) { Repo.notice = errorText(e) }
        }
    }
    SectionTitle("PROFİL FOTOĞRAFI")
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(me.name, 72.dp, photo = Extra.userPhoto(me.id, me.avatarV))
        Spacer(Modifier.width(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = { picker.launch("image/*") }) { Text("Fotoğraf seç") }
            if (me.avatarV > 0) TextButton(onClick = {
                scope.launch { try { Extra.removeMyPhoto() } catch (e: Exception) { Repo.notice = errorText(e) } }
            }) { Text("Fotoğrafı kaldır") }
        }
    }

    SectionTitle("PROFİLİMİ KİM GÖREBİLİR")
    var vis by remember { mutableStateOf(me.visibility) }
    var allow by remember { mutableStateOf<List<String>>(emptyList()) }
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try { Extra.loadPrivacy().let { vis = it.visibility; allow = it.allow.map { p -> p.first } } } catch (_: Exception) { }
    }
    fun save(v: String, a: List<String>) {
        scope.launch { try { Extra.savePrivacy(v, a) } catch (e: Exception) { Repo.notice = errorText(e) } }
    }
    val opts = listOf(
        "everyone" to "Herkes",
        "contacts" to "Kayıtlı kişilerim (ortak sohbetim olanlar)",
        "selected" to "Yalnız seçtiğim kişiler",
    )
    for ((v, label) in opts) {
        Row(Modifier.fillMaxWidth().clickable { vis = v; save(v, allow) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(vis == v, { vis = v; save(v, allow) })
            Text(label, fontSize = 15.sp)
        }
    }
    if (vis == "selected") {
        TextButton(onClick = { picking = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Kişileri seç (${allow.size})") }
    }
    Text(
        "Profil fotoğrafın, hakkında yazın ve durumların bu ayara göre görünür.",
        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
    )
    if (picking) {
        val contacts = remember { Extra.contacts() }
        var sel by remember { mutableStateOf(allow.toSet()) }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Kimler görebilsin?") },
            text = {
                Column(Modifier.height(280.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    if (contacts.isEmpty()) Text("Henüz kişin yok.")
                    for (m in contacts) {
                        Row(Modifier.fillMaxWidth().clickable { sel = if (m.id in sel) sel - m.id else sel + m.id }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(m.id in sel, { sel = if (it) sel + m.id else sel - m.id })
                            Text(m.name)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { allow = sel.toList(); picking = false; save(vis, allow) }) { Text("Kaydet") } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Vazgeç") } },
        )
    }

    SectionTitle("İKİ / ÜÇ ADIMLI DOĞRULAMA")
    var asking by remember { mutableStateOf<Boolean?>(null) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Girişte ek kod iste", fontSize = 15.sp)
            Text(
                if (me.phone != null && me.smsAvailable) "Parolanın yanında e-postana ve telefonuna birer kod gelir (3 adım)."
                else if (me.phone != null) "Parolanın yanında e-postana kod gelir. Telefon kodu için sunucuda SMS hizmeti (Twilio) kurulmalı."
                else "Parolanın yanında e-postana kod gelir (2 adım). Telefon eklersen ve SMS hizmeti varsa ikinci bir kod da gelir.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = me.twoFactor, onCheckedChange = { asking = it })
    }
    asking?.let { on ->
        var pw by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(if (on) "Doğrulamayı aç" else "Doğrulamayı kapat") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Onaylamak için parolanı gir.")
                    OutlinedTextField(pw, { pw = it }, label = { Text("Parola") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    err?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try { Extra.setTwoFactor(on, pw); asking = null } catch (e: Exception) { err = errorText(e) }
                    }
                }) { Text("Onayla") }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("Vazgeç") } },
        )
    }
}

/** Grup bilgi ekranı: yöneticiler için grup fotoğrafı değiştir / kaldır. */
@Composable
fun GroupPhotoActions(chat: Chat) {
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { Extra.setGroupPhoto(chat.id, Extra.prepareImage(uri, 512, 85)) } catch (e: Exception) { Repo.notice = errorText(e) }
        }
    }
    Row {
        TextButton(onClick = { picker.launch("image/*") }) { Text("Grup fotoğrafı değiştir") }
        if (chat.avatarV > 0) TextButton(onClick = {
            scope.launch { try { Extra.removeGroupPhoto(chat.id) } catch (e: Exception) { Repo.notice = errorText(e) } }
        }) { Text("Kaldır") }
    }
}

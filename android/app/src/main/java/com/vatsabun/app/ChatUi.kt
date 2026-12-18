package com.vatsabun.app

import android.content.ActivityNotFoundException
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(chatId: String, onBack: () -> Unit, onInfo: () -> Unit) {
    val chat = Repo.chats.find { it.id == chatId }
    if (chat == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val self = Repo.me
    val msgs = Repo.messages[chatId] ?: emptyList()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    DisposableEffect(chatId) {
        Repo.openChatId = chatId
        onDispose { if (Repo.openChatId == chatId) Repo.openChatId = null }
    }
    LaunchedEffect(chatId) { Repo.loadMessages(chatId) }
    LaunchedEffect(msgs.size, chat.unread) { Repo.markReadIfNeeded(chatId) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }
    val last = msgs.lastOrNull()
    LaunchedEffect(last?.key) {
        if (last != null && (last.senderId == self?.id || listState.firstVisibleItemIndex <= 1)) {
            listState.animateScrollToItem(0)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) Repo.sendFile(chatId, uri)
    }
    val clipboard = LocalClipboardManager.current
    var replyTo by remember { mutableStateOf<Msg?>(null) }
    var editing by remember { mutableStateOf<Msg?>(null) }
    var menuFor by remember { mutableStateOf<Msg?>(null) }
    var confirmDelete by remember { mutableStateOf<Msg?>(null) }
    var showAttach by remember { mutableStateOf(false) }

    fun finishRecording() {
        val r = Recorder.stop()
        if (r == null) Repo.notice = "Kayıt çok kısa, gönderilmedi."
        else Repo.sendFile(chatId, Uri.fromFile(r.first), dur = r.second, nameOverride = "Sesli mesaj.m4a", mimeOverride = "audio/mp4")
    }
    fun startRecording() {
        if (!Recorder.start(ctx)) Repo.notice = "Mikrofon başlatılamadı."
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startRecording() else Repo.notice = "Sesli mesaj için mikrofon izni gerekli."
    }
    DisposableEffect(chatId) {
        Recorder.onLimit = { if (Recorder.active) finishRecording() }
        onDispose {
            Recorder.onLimit = null
            if (Recorder.active) Recorder.cancel()
            Player.stop()
        }
    }
    LaunchedEffect(Recorder.active) {
        while (Recorder.active) {
            Recorder.tick()
            delay(250)
        }
    }

    fun playVoice(f: FileInfo) {
        if (Player.playingKey == f.id) { Player.stop(); return }
        scope.launch {
            try { Player.toggle(f.id, Repo.fetchFile(chatId, f)) }
            catch (e: Exception) { Repo.notice = e.message ?: "Ses oynatılamadı." }
        }
    }

    fun openFile(f: FileInfo) {
        scope.launch {
            Repo.notice = "Dosya indiriliyor…"
            try {
                val file = Repo.fetchFile(chatId, f)
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
                val i = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, f.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(i)
                Repo.notice = null
            } catch (e: ActivityNotFoundException) {
                Repo.notice = "Bu dosyayı açacak bir uygulama yok."
            } catch (e: Exception) {
                Repo.notice = e.message ?: "Dosya açılamadı."
            }
        }
    }

    val typers = Repo.typing.entries
        .filter { it.key.startsWith("$chatId|") && now - it.value < 4000 }
        .map { it.key.substringAfter('|') }
    val other = Repo.otherMember(chat)
    val subtitle: String = when {
        typers.isNotEmpty() && chat.isGroup -> Repo.senderName(chat, typers.first()).substringBefore(' ') + " yazıyor…"
        typers.isNotEmpty() -> "yazıyor…"
        chat.isGroup -> chat.members.joinToString(", ") { it.name.substringBefore(' ') }
        other?.online == true -> "çevrimiçi"
        else -> ""
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(chatBackground())
            .navigationBarsPadding()
            .imePadding()
    ) {
        GradientBar {
            Row(Modifier.fillMaxWidth().padding(end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri", tint = Color.White)
                }
                Row(Modifier.weight(1f).clickable { onInfo() }, verticalAlignment = Alignment.CenterVertically) {
                    Avatar(Repo.title(chat), 40.dp, group = chat.isGroup)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(Repo.title(chat), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle.isNotEmpty()) {
                            Text(subtitle, color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        val pinned = chat.pinnedMessageId?.let { pid -> msgs.find { it.id == pid && !it.deleted } }
        val rev = remember(msgs) { msgs.asReversed() }
        fun jumpTo(id: Int) {
            val i = rev.indexOfFirst { it.id == id }
            if (i >= 0) scope.launch { listState.animateScrollToItem(i) }
        }
        if (pinned != null) {
            Surface(color = bubbleIn(), shadowElevation = 1.dp) {
                Row(
                    Modifier.fillMaxWidth().clickable { jumpTo(pinned.id) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("📌", fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Sabitlenmiş mesaj", fontSize = 11.sp, color = BrandOrange, fontWeight = FontWeight.Bold)
                        Text(
                            pinned.file?.let { Repo.fileLabel(it) } ?: (pinned.text ?: ""),
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = { Repo.pinMessage(chatId, null) }) { Text("✕") }
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        ) {
            items(rev, key = { it.key }) { m ->
                MsgBubble(
                    chat, m,
                    onFile = { if (it.dur > 0) playVoice(it) else openFile(it) },
                    onRetry = { Repo.retry(chatId, m) },
                    onMenu = { menuFor = m },
                    onJump = { jumpTo(it) },
                )
            }
            item {
                if (Repo.hasMore[chatId] == true) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = { scope.launch { Repo.loadMessages(chatId, older = true) } }) {
                            Text("Eski mesajları yükle")
                        }
                    }
                } else {
                    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                        Surface(shape = RoundedCornerShape(10.dp), color = bubbleIn()) {
                            Text(
                                "🔒 Mesajlar uçtan uca şifrelidir (AES-256). Sunucu içeriği okuyamaz.",
                                fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Yanıt / düzenleme çubuğu
        val bar = editing ?: replyTo
        if (bar != null && !Recorder.active) {
            Surface(color = bubbleIn()) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (editing != null) "✏️ Mesajı düzenle" else "↩ " + Repo.senderName(chat, bar.senderId),
                            fontSize = 12.sp, color = BrandOrange, fontWeight = FontWeight.Bold,
                        )
                        Text(
                            bar.file?.let { Repo.fileLabel(it) } ?: (bar.text ?: ""),
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { if (editing != null) { editing = null; input = "" }; replyTo = null }) { Text("✕") }
                }
            }
        }

        if (Recorder.active) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { Recorder.cancel() }) { Text("🗑", fontSize = 22.sp) }
                Text("🔴", fontSize = 14.sp)
                Spacer(Modifier.width(8.dp))
                Text(
                    Repo.fmtDur(Recorder.seconds) + " / " + Repo.fmtDur(Recorder.MAX_SECONDS),
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(BrandBrush).clickable { finishRecording() },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gönder", tint = Color.White) }
            }
        } else Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
            if (editing == null) TextButton(onClick = { showAttach = true }) { Text("📎", fontSize = 22.sp) }
            OutlinedTextField(
                value = input,
                onValueChange = {
                    input = it
                    if (it.isNotEmpty()) Repo.sendTyping(chatId)
                },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Mesaj yaz") },
                shape = RoundedCornerShape(24.dp),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            Spacer(Modifier.width(6.dp))
            val hasText = input.isNotBlank()
            Box(
                Modifier
                    .padding(bottom = 4.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(BrandBrush)
                    .clickable {
                        val ed = editing
                        when {
                            hasText && ed != null -> {
                                Repo.editMessage(chatId, ed, input)
                                editing = null; input = ""
                            }
                            hasText -> {
                                Repo.sendText(chatId, input, replyTo?.let { Repo.replyRefFor(chat, it) })
                                input = ""; replyTo = null
                            }
                            ed != null -> {}
                            else -> {
                                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startRecording()
                                else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (hasText || editing != null) Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gönder", tint = Color.White)
                else Text("🎤", fontSize = 22.sp)
            }
        }
    }

    // Ek menüsü
    if (showAttach) {
        AlertDialog(
            onDismissRequest = { showAttach = false },
            title = { Text("Ne göndermek istersin?") },
            text = {
                Column {
                    for ((label, mime) in listOf(
                        "🖼  Fotoğraf" to "image/*", "🎬  Video" to "video/*",
                        "🎵  Müzik / ses" to "audio/*", "📄  Belge / diğer dosya" to "*/*",
                    )) {
                        Text(
                            label, fontSize = 17.sp,
                            modifier = Modifier.fillMaxWidth().clickable { showAttach = false; picker.launch(mime) }.padding(vertical = 12.dp),
                        )
                    }
                    Text("Dosya sınırı 25 MB · sesli mesaj için 🎤 düğmesi (en fazla 5 dk)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showAttach = false }) { Text("Vazgeç") } },
        )
    }

    // Mesaj menüsü (uzun bas)
    menuFor?.let { m ->
        val mine = m.senderId == self?.id
        val pinnedNow = chat.pinnedMessageId == m.id
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text("Mesaj") },
            text = {
                Column {
                    @Composable
                    fun item(label: String, onClick: () -> Unit) {
                        Text(label, fontSize = 17.sp, modifier = Modifier.fillMaxWidth().clickable { menuFor = null; onClick() }.padding(vertical = 12.dp))
                    }
                    if (m.id > 0) item("↩  Yanıtla") { editing = null; replyTo = m }
                    if (m.text != null) item("📋  Kopyala") { clipboard.setText(AnnotatedString(m.text)); Repo.notice = "Kopyalandı." }
                    if (mine && m.id > 0 && m.text != null) item("✏️  Düzenle") { replyTo = null; editing = m; input = m.text }
                    if (m.id > 0) item(if (pinnedNow) "📌  Sabitlemeyi kaldır" else "📌  Sabitle") { Repo.pinMessage(chatId, if (pinnedNow) null else m.id) }
                    if (mine && m.id > 0) item("🗑  Herkesten sil") { confirmDelete = m }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { menuFor = null }) { Text("Kapat") } },
        )
    }
    confirmDelete?.let { m ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Mesaj silinsin mi?") },
            text = { Text("Mesaj herkesten silinir. Bu geri alınamaz.") },
            confirmButton = { TextButton(onClick = { confirmDelete = null; Repo.deleteMessage(chatId, m) }) { Text("Sil") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Vazgeç") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MsgBubble(c: Chat, m: Msg, onFile: (FileInfo) -> Unit, onRetry: () -> Unit, onMenu: () -> Unit, onJump: (Int) -> Unit) {
    val mine = m.senderId == Repo.me?.id
    val file = m.file
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (mine) bubbleOut() else bubbleIn(),
            shape = RoundedCornerShape(12.dp, 12.dp, if (mine) 2.dp else 12.dp, if (mine) 12.dp else 2.dp),
            shadowElevation = 1.dp,
            modifier = Modifier.widthIn(max = 300.dp).combinedClickable(
                enabled = !m.deleted && m.id > 0, onClick = {}, onLongClick = onMenu,
            ),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                if (!mine && c.isGroup) {
                    Text(
                        Repo.senderName(c, m.senderId), fontWeight = FontWeight.Bold, fontSize = 13.sp,
                        color = BrandOrange,
                    )
                }
                val textColor = MaterialTheme.colorScheme.onSurface
                m.reply?.let { re ->
                    Surface(
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.padding(bottom = 4.dp).fillMaxWidth().combinedClickable(onClick = { onJump(re.id) }, onLongClick = onMenu),
                    ) {
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                            Text("↩ " + re.who, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BrandOrange)
                            Text(re.text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                when {
                    m.deleted -> Text("🚫 Bu mesaj silindi", fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    m.undecryptable -> Text("🔒 Bu mesaj çözülemedi", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    file != null && file.dur > 0 -> Row(
                        Modifier.combinedClickable(enabled = file.id.isNotEmpty(), onClick = { onFile(file) }, onLongClick = onMenu).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (Player.playingKey == file.id) "⏸" else "▶️", fontSize = 28.sp)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("🎤 Sesli mesaj", color = textColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                Repo.fmtDur(file.dur) + if (file.id.isEmpty()) " · yükleniyor…" else "",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                            )
                        }
                    }
                    file != null -> Row(
                        Modifier.combinedClickable(enabled = file.id.isNotEmpty(), onClick = { onFile(file) }, onLongClick = onMenu).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            when {
                                file.mime.startsWith("image/") -> "🖼"
                                file.mime.startsWith("video/") -> "🎬"
                                file.mime.startsWith("audio/") -> "🎵"
                                else -> "📎"
                            }, fontSize = 26.sp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(file.name, color = textColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                fmtSize(file.size) + if (file.id.isEmpty()) " · yükleniyor…" else " · açmak için dokun",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                            )
                        }
                    }
                    else -> Text(m.text ?: "", color = textColor, fontSize = 16.sp)
                }
                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    if (m.status == 2) {
                        Text(
                            "⚠ Gönderilemedi" + if (m.text != null) " · tekrar dene" else "",
                            color = MaterialTheme.colorScheme.error, fontSize = 11.sp,
                            modifier = Modifier.clickable(enabled = m.text != null) { onRetry() },
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    if (m.edited && !m.deleted) {
                        Text("düzenlendi · ", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(fmtTime(m.createdAt), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (mine) {
                        Spacer(Modifier.width(4.dp))
                        when {
                            m.status == 0 -> Text("🕓", fontSize = 11.sp)
                            m.status == 1 && Repo.readByAll(c, m) -> Text("✓✓", fontSize = 12.sp, color = Color(0xFF34B7F1), fontWeight = FontWeight.Bold)
                            m.status == 1 -> Text("✓", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

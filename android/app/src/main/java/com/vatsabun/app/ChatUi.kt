package com.vatsabun.app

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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var input by remember(chatId) { mutableStateOf(Drafts.get(chatId)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val msgs = (Repo.messages[chatId] ?: emptyList()).filter { it.expiresAt == 0L || it.expiresAt > now }
    var showCode by remember { mutableStateOf(false) }
    var showTodo by remember { mutableStateOf(false) }
    var showSchedule by remember { mutableStateOf(false) }
    var showVideoNote by remember { mutableStateOf(false) }
    var showLocMenu by remember { mutableStateOf(false) }
    var forwardMsg by remember { mutableStateOf<Msg?>(null) }
    var liveMinutes by remember { mutableStateOf(0) }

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
    val download = rememberDownloader()
    var showAttach by remember { mutableStateOf(false) }
    var showGif by remember { mutableStateOf(false) }
    var showPoll by remember { mutableStateOf(false) }
    val stickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { val f = Sticker.make(uri); Repo.sendFile(chatId, Uri.fromFile(f), nameOverride = "sticker.png", mimeOverride = "image/png") }
            catch (e: Exception) { Repo.notice = errorText(e) }
        }
    }
    // Taslak: yazdıkça (kısa gecikmeyle) ve sohbetten çıkarken kaydedilir; mesaj düzenlerken kaydedilmez
    val draftNow = androidx.compose.runtime.rememberUpdatedState(input)
    val editingNow = androidx.compose.runtime.rememberUpdatedState(editing != null)
    LaunchedEffect(chatId, input) { delay(400); if (editing == null) Drafts.set(chatId, input) }
    DisposableEffect(chatId) { onDispose { if (!editingNow.value) Drafts.set(chatId, draftNow.value) } }

    val oncePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val bytes = Extra.prepareImage(uri, 1600, 85)
                val f = java.io.File(ctx.cacheDir, "once_" + System.currentTimeMillis() + ".jpg").apply { writeBytes(bytes) }
                Repo.sendFile(chatId, Uri.fromFile(f), nameOverride = "Tek seferlik.jpg", mimeOverride = "image/jpeg", once = true)
            } catch (e: Exception) { Repo.notice = errorText(e) }
        }
    }
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) showVideoNote = true else Repo.notice = "Görüntülü mesaj için kamera ve mikrofon izni gerekli."
    }
    val sendLoc = {
        val minutes = liveMinutes
        Repo.notice = "Konum alınıyor…"
        Loc.fetch(ctx) { l ->
            if (l == null) Repo.notice = "Konum alınamadı. Konum servisini açıp tekrar dene."
            else {
                Repo.notice = null
                if (minutes == 0) Repo.sendLocation(chatId, l.latitude, l.longitude)
                else scope.launch {
                    val until = System.currentTimeMillis() + minutes * 60_000L
                    val id = Repo.sendLiveLocation(chatId, l.latitude, l.longitude, until)
                    if (id > 0) LiveLocationService.start(ctx.applicationContext, chatId, id, until)
                }
            }
        }
    }
    val locPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) sendLoc() else Repo.notice = "Konum izni verilmedi."
    }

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
                Viewer.open(file, f.name, f.mime)
                Repo.notice = null
            } catch (e: Exception) {
                Repo.notice = e.message ?: "Dosya açılamadı."
            }
        }
    }

    val typers = Repo.typing.entries
        .filter { it.key.startsWith("$chatId|") && now - it.value < 4000 }
        .map { it.key.substringAfter('|') }
    val other = Repo.otherMember(chat)
    val subtitle0: String = when {
        typers.isNotEmpty() && chat.isGroup -> Repo.senderName(chat, typers.first()).substringBefore(' ') + " yazıyor…"
        typers.isNotEmpty() -> "yazıyor…"
        chat.isGroup -> chat.members.joinToString(", ") { it.name.substringBefore(' ') }
        other?.online == true -> "çevrimiçi"
        else -> ""
    }
    val subtitle = if (chat.ttl > 0) (if (subtitle0.isEmpty()) "" else "$subtitle0 · ") + "kaybolan mesajlar: " + ttlName(chat.ttl) else subtitle0

    val startCall = rememberCallStarter()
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
                    Avatar(Repo.title(chat), 40.dp, group = chat.isGroup, photo = Extra.photoOf(chat))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(Repo.title(chat), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (isOfficialChat(chat)) { Spacer(Modifier.width(5.dp)); VerifiedBadge(16.dp) }
                        }
                        if (subtitle.isNotEmpty()) {
                            Text(subtitle, color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                IconButton(onClick = { startCall(chat, false) }) { Ic(G.PHONE, 24.dp, Color.White) }
                IconButton(onClick = { startCall(chat, true) }) { Ic(G.VIDEO, 24.dp, Color.White) }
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
                    Ic(G.PIN, 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Sabitlenmiş mesaj", fontSize = 11.sp, color = BrandOrange, fontWeight = FontWeight.Bold)
                        Text(
                            pinned.file?.let { Repo.fileLabel(it) } ?: (pinned.text ?: ""),
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = { Repo.pinMessage(chatId, null) }) { Ic(G.CLOSE, 18.dp) }
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        ) {
            itemsIndexed(rev, key = { _, m -> m.key }) { i, m ->
                // Column şart: ters listede aynı öğenin parçaları da ters dizilir
                Column(Modifier.fillMaxWidth()) {
                    // liste ters: i + 1 bir önceki (daha eski) mesajdır
                    if (i == rev.lastIndex || !sameDay(rev[i + 1].createdAt, m.createdAt)) DayChip(m.createdAt)
                    MsgBubble(
                        chat, m,
                        onFile = { if (it.dur > 0) playVoice(it) else openFile(it) },
                        onRetry = { Repo.retry(chatId, m) },
                        onMenu = { menuFor = m },
                        onJump = { jumpTo(it) },
                    )
                }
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
                                "Mesajlar uçtan uca şifrelidir (AES-256). Sunucu içeriği okuyamaz.",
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
                            if (editing != null) "Mesajı düzenle" else "Yanıt: " + Repo.senderName(chat, bar.senderId),
                            fontSize = 12.sp, color = BrandOrange, fontWeight = FontWeight.Bold,
                        )
                        Text(
                            bar.file?.let { Repo.fileLabel(it) } ?: (bar.text ?: ""),
                            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { if (editing != null) { editing = null; input = "" }; replyTo = null }) { Ic(G.CLOSE, 18.dp) }
                }
            }
        }

        if (Recorder.active) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { Recorder.cancel() }) { Ic(G.TRASH, 24.dp) }
                Ic(G.REC, 16.dp, Color(0xFFD32F2F))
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
            Surface(
                modifier = Modifier.weight(1f), shape = RoundedCornerShape(26.dp),
                color = if (androidx.compose.foundation.isSystemInDarkTheme()) Color(0xFF1F2C34) else Color(0xFFF0F2F5),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (editing == null) {
                        Box(Modifier.padding(start = 6.dp).size(38.dp).clip(CircleShape).clickable { picker.launch("image/*") }, contentAlignment = Alignment.Center) { Ic(G.IMAGE, 22.dp) }
                        Box(
                            Modifier.size(38.dp).clip(CircleShape).clickable { showGif = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(shape = RoundedCornerShape(5.dp), color = Color.Transparent, border = androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface)) {
                                Text("GIF", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp))
                            }
                        }
                    }
                    androidx.compose.material3.TextField(
                        value = input,
                        onValueChange = {
                            input = it
                            if (it.isNotEmpty()) Repo.sendTyping(chatId)
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Mesaj") },
                        maxLines = 4,
                        colors = androidx.compose.material3.TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                        ),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                    if (editing == null) Box(Modifier.padding(end = 6.dp).size(38.dp).clip(CircleShape).clickable { showAttach = true }, contentAlignment = Alignment.Center) { Ic(G.CLIP, 22.dp) }
                }
            }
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
                else Ic(G.MIC, 24.dp, Color.White)
            }
        }
    }

    if (showGif) GifPicker(
        onPick = { f -> showGif = false; Repo.sendFile(chatId, Uri.fromFile(f), nameOverride = "GIF.gif", mimeOverride = "image/gif") },
        onClose = { showGif = false },
    )

    if (showPoll) PollCreateDialog(
        onSend = { q, o, multi -> showPoll = false; Repo.sendPoll(chatId, q, o, multi) },
        onClose = { showPoll = false },
    )

    if (showCode) CodeDialog(input, onSend = { showCode = false; input = ""; Repo.sendCode(chatId, it) }, onClose = { showCode = false })
    if (showTodo) TodoCreateDialog(onSend = { t, l -> showTodo = false; Repo.sendTodo(chatId, t, l) }, onClose = { showTodo = false })
    if (showSchedule) ScheduleDialog(chatId, input, onScheduled = { showSchedule = false; input = "" }, onClose = { showSchedule = false })
    if (showVideoNote) VideoNoteRecorder(
        onDone = { f -> showVideoNote = false; Repo.sendFile(chatId, Uri.fromFile(f), nameOverride = Repo.VIDEO_NOTE, mimeOverride = "video/mp4") },
        onClose = { showVideoNote = false },
    )
    forwardMsg?.let { fm -> ForwardDialog(chatId, fm) { forwardMsg = null } }
    if (showLocMenu) AlertDialog(
        onDismissRequest = { showLocMenu = false },
        title = { Text("Konum paylaş") },
        text = {
            Column {
                for ((label, min) in listOf("Şimdiki konumum" to 0, "Canlı konum · 15 dakika" to 15, "Canlı konum · 1 saat" to 60)) {
                    Text(label, fontSize = 17.sp, modifier = Modifier.fillMaxWidth().clickable {
                        showLocMenu = false
                        liveMinutes = min
                        val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        if (ok) sendLoc() else locPerm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }.padding(vertical = 12.dp))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { showLocMenu = false }) { Text("Vazgeç") } },
    )

    // Ek menüsü
    if (showAttach) {
        AlertDialog(
            onDismissRequest = { showAttach = false },
            title = { Text("Ne göndermek istersin?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for ((ic, label, mime) in listOf(
                        Triple(G.IMAGE, "Fotoğraf", "image/*"), Triple(G.VIDEO, "Video", "video/*"),
                        Triple(G.MUSIC, "Müzik / ses", "audio/*"), Triple(G.DOC, "Belge / diğer dosya", "*/*"),
                    )) {
                        Row(
                            Modifier.fillMaxWidth().clickable { showAttach = false; picker.launch(mime) }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Ic(ic, 24.dp)
                            Spacer(Modifier.width(14.dp))
                            Text(label, fontSize = 17.sp)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { showAttach = false; showGif = true }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("GIF", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(24.dp))
                        Spacer(Modifier.width(14.dp))
                        Text("GIF ara", fontSize = 17.sp)
                    }
                    for ((ic, label, act) in listOf(
                        Triple(G.POLL, "Anket", { showPoll = true }),
                        Triple(G.LOC, "Konum", { showLocMenu = true }),
                        Triple(G.IMAGE, "Tek seferlik fotoğraf", { if (chat.isGroup) { Repo.notice = "Tek seferlik fotoğraf yalnızca birebir sohbette." } else { oncePicker.launch("image/*") }; Unit }),
                        Triple(G.VIDEO, "Görüntülü mesaj", { camPerm.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }),
                        Triple(G.DOC, "Kod", { showCode = true }),
                        Triple(G.CHECK, "Yapılacaklar listesi", { showTodo = true }),
                        Triple(G.CLOCK, "Mesajı zamanla", { showSchedule = true }),
                        Triple(G.IMAGE, "Çıkartma yap", { stickerPicker.launch("image/*") }),
                    )) {
                        Row(
                            Modifier.fillMaxWidth().clickable { showAttach = false; act() }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Ic(ic, 24.dp)
                            Spacer(Modifier.width(14.dp))
                            Text(label, fontSize = 17.sp)
                        }
                    }
                    Text("Dosya sınırı 25 MB · sesli mesaj için mikrofon düğmesi (en fazla 5 dk)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    if (m.id > 0 && !m.deleted) {
                        val mineE = Repo.reactions[m.id]?.firstOrNull { it.first == self?.id }?.second
                        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            for (e in listOf("\u2764\uFE0F", "\uD83D\uDC4D", "\uD83D\uDE02", "\uD83D\uDE2E", "\uD83D\uDE22", "\uD83D\uDE4F")) {
                                Text(
                                    e, fontSize = 26.sp,
                                    modifier = Modifier.clip(CircleShape)
                                        .background(if (e == mineE) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f) else Color.Transparent)
                                        .clickable { menuFor = null; Repo.react(chatId, m, if (e == mineE) null else e) }
                                        .padding(5.dp),
                                )
                            }
                        }
                    }
                    @Composable
                    fun item(ic: G, label: String, onClick: () -> Unit) {
                        Row(
                            Modifier.fillMaxWidth().clickable { menuFor = null; onClick() }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Ic(ic, 22.dp)
                            Spacer(Modifier.width(14.dp))
                            Text(label, fontSize = 17.sp)
                        }
                    }
                    if (m.id > 0) item(G.REPLY, "Yanıtla") { editing = null; replyTo = m }
                    val f = m.file
                    if (f != null && f.id.isNotEmpty() && !m.deleted && !m.once && !m.undecryptable) {
                        item(G.DOWNLOAD, "İndir") {
                            Repo.scope.launch {
                                Repo.notice = "İndiriliyor…"
                                try { download(Repo.fetchFile(chatId, f), f.name, f.mime) }
                                catch (e: Exception) { Repo.notice = errorText(e) }
                            }
                        }
                    }
                    if (m.text != null) item(G.COPY, "Kopyala") { clipboard.setText(AnnotatedString(m.text)); Repo.notice = "Kopyalandı." }
                    if (mine && m.id > 0 && m.text != null && !m.special) item(G.EDIT, "Düzenle") { replyTo = null; editing = m; input = m.text }
                    if (m.id > 0 && m.text != null && !m.deleted) {
                        val st = Starred.has(chatId, m.id)
                        item(if (st) G.STAR_ON else G.STAR, if (st) "Yıldızı kaldır" else "Yıldızla") { Starred.toggle(chat, m) }
                    }
                    if (m.id > 0 && !m.deleted && !m.undecryptable && !m.once && m.todoAdd == null) {
                        item(G.REPLY, "İlet") { forwardMsg = m }
                    }
                    if (m.id > 0) item(G.PIN, if (pinnedNow) "Sabitlemeyi kaldır" else "Sabitle") { Repo.pinMessage(chatId, if (pinnedNow) null else m.id) }
                    if (mine && m.id > 0 && m.todoAdd == null) item(G.TRASH, "Herkesten sil") { confirmDelete = m }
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
    val bg = if (m.senderId == Repo.me?.id) bubbleOut() else bubbleIn()
    val fg = readableOn(bg)
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(onSurface = fg, onSurfaceVariant = fg.copy(alpha = 0.65f))) {
        MsgBubbleBody(c, m, bg, onFile, onRetry, onMenu, onJump)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MsgBubbleBody(c: Chat, m: Msg, bg: Color, onFile: (FileInfo) -> Unit, onRetry: () -> Unit, onMenu: () -> Unit, onJump: (Int) -> Unit) {
    val mine = m.senderId == Repo.me?.id
    val file = m.file
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
      Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
        Surface(
            color = bg,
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
                            Text(re.who, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = BrandOrange)
                            Text(re.text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                when {
                    m.deleted -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Ic(G.BLOCK, 16.dp, MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(6.dp))
                        Text("Bu mesaj silindi", fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    }
                    m.undecryptable -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Ic(G.LOCK, 16.dp, MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(6.dp))
                        Text("Bu mesaj çözülemedi", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    }
                    m.once -> OnceBubble(c.id, m, onMenu)
                    m.code != null -> CodeBubble(m.code, onMenu)
                    m.todo != null -> TodoBubble(c.id, m, onMenu)
                    file != null && file.name == Repo.VIDEO_NOTE -> VideoNoteBubble(c.id, file, onMenu)
                    m.poll != null -> PollBubble(c.id, m)
                    m.loc != null -> LocBubble(m, onMenu)
                    file != null && file.id.isNotEmpty() && file.mime.startsWith("image/") ->
                        ImageBubble(c.id, file, onOpen = { onFile(file) }, onLong = onMenu, box = if (file.name == "sticker.png") 150.dp else 220.dp)
                    file != null && file.dur > 0 -> Row(
                        Modifier.combinedClickable(enabled = file.id.isNotEmpty(), onClick = { onFile(file) }, onLongClick = onMenu).padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Ic(if (Player.playingKey == file.id) G.PAUSE else G.PLAY, 30.dp)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Sesli mesaj", color = textColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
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
                        Ic(
                            when {
                                file.mime.startsWith("image/") -> G.IMAGE
                                file.mime.startsWith("video/") -> G.VIDEO
                                file.mime.startsWith("audio/") -> G.MUSIC
                                else -> G.DOC
                            }, 28.dp,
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
                    else -> LinkText(m.text ?: "", color = textColor, fontSize = 16.sp, onLong = if (m.id > 0) onMenu else null)
                }
                Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    if (m.status == 2) {
                        Text(
                            "Gönderilemedi" + if (m.text != null) " · tekrar dene" else "",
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
                            m.status == 0 -> Ic(G.CLOCK, 13.dp, MaterialTheme.colorScheme.onSurfaceVariant)
                            m.status == 1 && Repo.readByAll(c, m) -> Ic(G.CHECK2, 16.dp, Color(0xFF34B7F1))
                            m.status == 1 -> Ic(G.CHECK, 15.dp, MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        ReactionChip(m, onMenu)
      }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReactionChip(m: Msg, onMenu: () -> Unit) {
    val rs = Repo.reactions[m.id] ?: return
    if (rs.isEmpty() || m.deleted) return
    val me = Repo.me?.id
    val groups = rs.groupBy { it.second }
    Surface(
        shape = CircleShape, color = Color(0xFF2A2F32), shadowElevation = 2.dp,
        modifier = Modifier.padding(horizontal = 8.dp).offset(y = (-6).dp)
            .combinedClickable(onClick = {
                val mineE = rs.firstOrNull { it.first == me }?.second
                if (mineE != null) Repo.react(m.chatId, m, null) else onMenu()
            }, onLongClick = onMenu),
    ) {
        Row(Modifier.padding(horizontal = 7.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            for ((e, l) in groups) Text(e, fontSize = 13.sp)
            if (rs.size > 1) { Spacer(Modifier.width(3.dp)); Text(rs.size.toString(), fontSize = 12.sp, color = Color.White) }
        }
    }
}

/** Günün ilk mesajının üstündeki tarih etiketi (Bugün, Dün, 22 Aralık 2026). */
@Composable
private fun DayChip(ms: Long) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(10.dp), color = bubbleIn(), shadowElevation = 1.dp) {
            Text(
                fmtDay(ms), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = readableOn(bubbleIn()).copy(alpha = 0.75f),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}

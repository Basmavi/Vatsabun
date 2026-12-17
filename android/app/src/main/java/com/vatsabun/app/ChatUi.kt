package com.vatsabun.app

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

        val rev = remember(msgs) { msgs.asReversed() }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        ) {
            items(rev, key = { it.key }) { m ->
                MsgBubble(chat, m, onFile = { openFile(it) }, onRetry = { Repo.retry(chatId, m) })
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

        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
            TextButton(onClick = { picker.launch("*/*") }) { Text("📎", fontSize = 22.sp) }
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
            Box(
                Modifier
                    .padding(bottom = 4.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(BrandBrush)
                    .clickable {
                        if (input.isNotBlank()) {
                            Repo.sendText(chatId, input)
                            input = ""
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gönder", tint = Color.White)
            }
        }
    }
}

@Composable
private fun MsgBubble(c: Chat, m: Msg, onFile: (FileInfo) -> Unit, onRetry: () -> Unit) {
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
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                if (!mine && c.isGroup) {
                    Text(
                        Repo.senderName(c, m.senderId), fontWeight = FontWeight.Bold, fontSize = 13.sp,
                        color = BrandOrange,
                    )
                }
                val textColor = MaterialTheme.colorScheme.onSurface
                when {
                    m.undecryptable -> Text("🔒 Bu mesaj çözülemedi", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    file != null -> Row(
                        Modifier.clickable(enabled = file.id.isNotEmpty()) { onFile(file) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("📎", fontSize = 26.sp)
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

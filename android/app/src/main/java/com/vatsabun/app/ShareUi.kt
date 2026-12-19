package com.vatsabun.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Başka uygulamadan paylaşılan dosya/metin için sohbet seçme ekranı. */
@Composable
fun ShareScreen() {
    BackHandler { Repo.clearShare() }
    val n = Repo.shareUris.size
    val what = if (n > 1) "$n dosya" else if (n == 1) "1 dosya" else "Metin"
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        GradientBar {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Vatsabun'a gönder", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("$what - bir sohbet seç", color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
                }
                TextButton(onClick = { Repo.clearShare() }) { Text("Vazgeç", color = Color.White) }
            }
        }
        if (Repo.chats.isEmpty()) {
            Text(
                if (Repo.chatsLoaded) "Henüz sohbetin yok. Önce uygulamadan bir sohbet başlat." else "Sohbetler yükleniyor...",
                modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(Repo.chats, key = { it.id }) { c ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        val uris = Repo.shareUris
                        val text = Repo.shareText
                        Repo.clearShare()
                        for (u in uris) Repo.sendFile(c.id, u)
                        if (!text.isNullOrBlank()) Repo.sendText(c.id, text)
                        Repo.pendingOpen = c.id
                    }.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(Repo.title(c), 46.dp, group = c.isGroup, photo = Extra.photoOf(c))
                    Spacer(Modifier.width(12.dp))
                    Text(Repo.title(c), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
}

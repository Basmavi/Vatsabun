package com.vatsabun.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    var picked by remember { mutableStateOf(setOf<String>()) }
    // sunucu 10 dakikada 120 dosya kabul ediyor
    val max = minOf(20, 100 / maxOf(1, n))
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        GradientBar {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Vatsabun'a gönder", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("$what - kimlere gitsin seç", color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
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
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(Repo.chats.filter { !ChatLock.isLocked(it.id) }, key = { it.id }) { c ->
                Column(Modifier.padding(horizontal = 14.dp)) {
                    PickRow(c, c.id in picked, 46.dp) { picked = togglePick(picked, c.id, max) }
                }
                HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
        val preview = Repo.shareText
        if (!preview.isNullOrBlank()) {
            Text(preview, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        Button(
            onClick = { Repo.shareTo(picked.toList()) },
            enabled = picked.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        ) { Text(if (picked.isEmpty()) "Gönder" else "Gönder (${picked.size})") }
    }
}

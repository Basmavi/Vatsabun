package com.vatsabun.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Yapay zeka sohbeti: yalnızca bu cihazda tutulur, sunucu saklamaz. */
object AiChat {
    data class M(val role: String, val text: String)
    val msgs = mutableStateListOf<M>()
    var busy by mutableStateOf(false)
    var available by mutableStateOf<Boolean?>(null)

    suspend fun checkAvailable() {
        available = try {
            val r = withContext(Dispatchers.IO) { Api.request("GET", "/api/ai/status") }
            JSONObject(r.text).optBoolean("available", false)
        } catch (e: Exception) { null }
    }

    suspend fun ask(text: String) {
        msgs.add(M("user", text))
        busy = true
        try {
            val arr = JSONArray()
            for (m in msgs.takeLast(20)) arr.put(JSONObject().put("role", m.role).put("text", m.text))
            val r = withContext(Dispatchers.IO) { Api.request("POST", "/api/ai/chat", JSONObject().put("messages", arr)) }
            msgs.add(M("assistant", JSONObject(r.text).getString("reply")))
        } catch (e: Exception) {
            val code = (e as? ApiException)?.code
            msgs.add(M("assistant", when (code) {
                "ai_unavailable" -> "Yapay zeka henüz kurulmamış. Sunucuya GEMINI_API_KEY ekle."
                "ai_failed" -> "Yapay zeka şu an yanıt vermedi (limit dolmuş olabilir). Biraz sonra dene."
                else -> errorText(e)
            }))
        }
        busy = false
    }
}

@Composable
fun AiRow(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(BrandBrush), contentAlignment = Alignment.Center) {
            Text("AI", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text("Vatsabun AI", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text("Yapay zeka asistanına sor", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun AiScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { AiChat.checkAvailable() }
    LaunchedEffect(AiChat.msgs.size) { if (AiChat.msgs.isNotEmpty()) listState.animateScrollToItem(AiChat.msgs.size - 1) }
    Column(Modifier.fillMaxSize().background(chatBackground()).navigationBarsPadding().imePadding()) {
        GradientBar {
            Row(Modifier.fillMaxWidth().padding(end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri", tint = Color.White) }
                Text("Vatsabun AI", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButtonWhite("Temizle") { AiChat.msgs.clear() }
            }
        }
        Text(
            "Yazdıkların yapay zeka sağlayıcısına (Google/Groq) gönderilir, uçtan uca şifreli değildir. Özel bilgi yazma. Sohbet sadece bu cihazda durur.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        if (AiChat.available == false) {
            Text("Yapay zeka sunucuda henüz açılmamış (GEMINI_API_KEY yok).", color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(AiChat.msgs.toList()) { m ->
                val mine = m.role == "user"
                val bg = if (mine) bubbleOut() else bubbleIn()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Surface(color = bg, shape = RoundedCornerShape(12.dp), modifier = Modifier.widthIn(max = 320.dp)) {
                        Text(m.text, color = readableOn(bg), fontSize = 16.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                    }
                }
            }
            if (AiChat.busy) item { Text("Düşünüyor…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)) }
        }
        Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.Bottom) {
            OutlinedTextField(
                value = input, onValueChange = { input = it.take(4000) }, modifier = Modifier.weight(1f),
                placeholder = { Text("Bir şey sor") }, shape = RoundedCornerShape(24.dp), maxLines = 4,
            )
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.padding(bottom = 4.dp).size(48.dp).clip(CircleShape).background(BrandBrush).clickable(enabled = input.isNotBlank() && !AiChat.busy) {
                    val t = input.trim(); input = ""
                    scope.launch { AiChat.ask(t) }
                },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Gönder", tint = Color.White) }
        }
    }
}

@Composable
private fun TextButtonWhite(label: String, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick) { Text(label, color = Color.White) }
}

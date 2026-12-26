package com.vatsabun.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class Channel(
    val id: String, val name: String, val description: String, val ownerName: String,
    val followers: Int, val following: Boolean, val owner: Boolean, val lastPost: String, val lastAt: Long,
)

data class ChPost(val id: Long, val text: String, val createdAt: Long)

/** Kanallar: tek yönlü yayın. DİKKAT: kanal gönderileri uçtan uca şifreli DEĞİL (sunucu görür). */
object Channels {
    val list = mutableStateListOf<Channel>()
    val posts = mutableStateMapOf<String, List<ChPost>>()
    private val io = Dispatchers.IO

    private fun parse(j: JSONObject) = Channel(
        j.getString("id"), j.optString("name", ""), j.optString("description", ""), j.optString("ownerName", ""),
        j.optInt("followers", 0), j.optBoolean("following", false), j.optBoolean("owner", false),
        j.optString("lastPost", ""), j.optDouble("lastAt", 0.0).toLong(),
    )

    private fun parseList(text: String): List<Channel> {
        val a = JSONObject(text).getJSONArray("channels")
        return (0 until a.length()).map { parse(a.getJSONObject(it)) }
    }

    suspend fun refresh() {
        val r = withContext(io) { Api.request("GET", "/api/channels") }
        val l = parseList(r.text)
        list.clear(); list.addAll(l)
    }

    suspend fun discover(q: String): List<Channel> {
        val r = withContext(io) { Api.request("GET", "/api/channels/discover?q=" + java.net.URLEncoder.encode(q.trim(), "UTF-8")) }
        return parseList(r.text)
    }

    suspend fun create(name: String, desc: String) {
        withContext(io) { Api.request("POST", "/api/channels", JSONObject().put("name", name).put("description", desc)) }
        refresh()
    }

    suspend fun follow(id: String) { withContext(io) { Api.request("POST", "/api/channels/$id/follow") }; refresh() }
    suspend fun unfollow(id: String) { withContext(io) { Api.request("DELETE", "/api/channels/$id/follow") }; refresh() }
    suspend fun delete(id: String) { withContext(io) { Api.request("DELETE", "/api/channels/$id") }; refresh() }

    suspend fun loadPosts(id: String) {
        val r = withContext(io) { Api.request("GET", "/api/channels/$id/posts") }
        val a = JSONObject(r.text).getJSONArray("posts")
        posts[id] = (0 until a.length()).map { val p = a.getJSONObject(it); ChPost(p.optLong("id"), p.optString("text", ""), p.optDouble("createdAt", 0.0).toLong()) }
            .sortedByDescending { it.createdAt }
    }

    suspend fun post(id: String, text: String) {
        withContext(io) { Api.request("POST", "/api/channels/$id/posts", JSONObject().put("text", text)) }
        loadPosts(id)
    }

    suspend fun deletePost(id: String, pid: Long) {
        withContext(io) { Api.request("DELETE", "/api/channels/$id/posts/$pid") }
        loadPosts(id)
    }

    suspend fun onEvent(j: JSONObject) {
        try {
            when (j.optString("type")) {
                "channel_post" -> {
                    val cid = j.optString("channelId")
                    val name = j.optString("channelName")
                    val p = j.optJSONObject("post")
                    if (p != null) {
                        val cur = posts[cid]
                        if (cur != null) posts[cid] = (listOf(ChPost(p.optLong("id"), p.optString("text", ""), p.optDouble("createdAt", 0.0).toLong())) + cur).distinctBy { it.id }
                        Repo.notice = "$name: " + p.optString("text", "").take(60)
                    }
                    refresh()
                }
                "channel_post_deleted" -> { val cid = j.optString("channelId"); if (posts.containsKey(cid)) loadPosts(cid); refresh() }
                "channel_deleted" -> { posts.remove(j.optString("channelId")); refresh() }
            }
        } catch (_: Exception) {}
    }
}

@Composable
fun ChannelsScreen(onClose: () -> Unit) {
    var open by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var discovering by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { try { Channels.refresh() } catch (_: Exception) {} }
    val cur = Channels.list.find { it.id == open }
    BackHandler { if (open != null) open = null else if (discovering) discovering = false else onClose() }

    if (open != null) {
        val c = cur ?: discoveredCache[open]
        if (c != null) { ChannelView(c, onBack = { open = null }); return }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
        BackBar("Kanallar", null) { if (discovering) discovering = false else onClose() }
        if (discovering) {
            DiscoverView(onOpen = { open = it })
        } else {
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { creating = true }, modifier = Modifier.weight(1f)) { Text("Kanal oluştur") }
                Button(onClick = { discovering = true }, modifier = Modifier.weight(1f)) { Text("Kanal bul") }
            }
            Text(
                "Kanalda yalnızca sahibi paylaşım yapar, takipçiler okur. Kanal paylaşımları uçtan uca şifreli değildir.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp),
            )
            if (Channels.list.isEmpty()) Text("Henüz bir kanalın yok.", modifier = Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.fillMaxSize()) {
                items(Channels.list, key = { it.id }) { c ->
                    Row(Modifier.fillMaxWidth().clickable { open = c.id }.padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(c.name, 44.dp, group = true)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (c.lastPost.isNotEmpty()) c.lastPost else c.description.ifEmpty { "${c.followers} takipçi" },
                                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (c.owner) Text("sahip", fontSize = 11.sp, color = BrandOrange)
                    }
                }
            }
        }
    }
    if (creating) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("Kanal oluştur") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(60) }, label = { Text("Kanal adı") }, singleLine = true)
                    OutlinedTextField(desc, { desc = it.take(300) }, label = { Text("Açıklama (isteğe bağlı)") })
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    creating = false
                    scope.launch { try { Channels.create(name.trim(), desc.trim()) } catch (e: Exception) { Repo.notice = errorText(e) } }
                }) { Text("Oluştur") }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Vazgeç") } },
        )
    }
}

private val discoveredCache = HashMap<String, Channel>()

@Composable
private fun DiscoverView(onOpen: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    var res by remember { mutableStateOf<List<Channel>>(emptyList()) }
    LaunchedEffect(q) {
        kotlinx.coroutines.delay(300)
        try { res = Channels.discover(q); res.forEach { discoveredCache[it.id] = it } } catch (_: Exception) {}
    }
    OutlinedTextField(q, { q = it }, label = { Text("Kanal ara") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(12.dp))
    LazyColumn(Modifier.fillMaxSize()) {
        items(res, key = { it.id }) { c ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(c.id) }.padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(c.name, 44.dp, group = true)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontWeight = FontWeight.SemiBold)
                    Text("${c.followers} takipçi · ${c.ownerName}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ChannelView(c0: Channel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val c = Channels.list.find { it.id == c0.id } ?: c0
    var text by remember { mutableStateOf("") }
    var confirmDel by remember { mutableStateOf(false) }
    LaunchedEffect(c.id) { try { Channels.loadPosts(c.id) } catch (_: Exception) {} }
    fun act(b: suspend () -> Unit) { scope.launch { try { b() } catch (e: Exception) { Repo.notice = errorText(e) } } }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
        BackBar(c.name, "${c.followers} takipçi", onBack)
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            if (c.description.isNotEmpty()) Text(c.description, fontSize = 14.sp)
            Row {
                if (c.owner) TextButton(onClick = { confirmDel = true }) { Text("Kanalı sil", color = MaterialTheme.colorScheme.error) }
                else if (c.following) TextButton(onClick = { act { Channels.unfollow(c.id) } }) { Text("Takibi bırak") }
                else Button(onClick = { act { Channels.follow(c.id) } }) { Text("Takip et") }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(Channels.posts[c.id] ?: emptyList(), key = { it.id }) { p ->
                Column(Modifier.fillMaxWidth().padding(14.dp, 8.dp)) {
                    LinkText(p.text, fontSize = 16.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmtListTime(p.createdAt), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        if (c.owner) TextButton(onClick = { act { Channels.deletePost(c.id, p.id) } }) { Text("Sil", fontSize = 12.sp) }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                }
            }
        }
        if (c.owner) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it.take(2000) }, placeholder = { Text("Paylaşım yaz") }, modifier = Modifier.weight(1f))
                TextButton(enabled = text.isNotBlank(), onClick = { val t = text.trim(); text = ""; act { Channels.post(c.id, t) } }) { Text("Paylaş") }
            }
        }
    }
    if (confirmDel) {
        AlertDialog(
            onDismissRequest = { confirmDel = false },
            title = { Text("Kanal silinsin mi?") },
            text = { Text("Tüm paylaşımlar silinir. Bu geri alınamaz.") },
            confirmButton = { TextButton(onClick = { confirmDel = false; act { Channels.delete(c.id); onBack() } }) { Text("Sil") } },
            dismissButton = { TextButton(onClick = { confirmDel = false }) { Text("Vazgeç") } },
        )
    }
}

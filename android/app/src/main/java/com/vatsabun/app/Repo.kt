package com.vatsabun.app

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Uygulamanın tüm durumu ve iş mantığı. Compose durumu yalnızca ana iş parçacığında değiştirilir. */
object Repo {
    const val MAX_FILE_BYTES = 25L * 1024 * 1024

    lateinit var app: Application
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private val io = Dispatchers.IO

    // ---- Compose'un izlediği durum ----
    var me by mutableStateOf<Me?>(null)
        private set
    var chats by mutableStateOf<List<Chat>>(emptyList())
        private set
    var chatsLoaded by mutableStateOf(false)
        private set
    var connected by mutableStateOf(false)
        private set
    val messages = mutableStateMapOf<String, List<Msg>>()
    val hasMore = mutableStateMapOf<String, Boolean>()
    val typing = mutableStateMapOf<String, Long>()
    var notice by mutableStateOf<String?>(null)
    var pendingOpen by mutableStateOf<String?>(null)
    var themeMode by mutableIntStateOf(0)
        private set
    var backgroundOn by mutableStateOf(true)
        private set

    var appForeground = false
        private set
    var openChatId: String? = null

    // ---- gizli durum ----
    private var priv: ByteArray? = null
    private val chatKeys = HashMap<String, ByteArray>()
    private val previewCache = HashMap<Int, Msg>()
    private val refreshLock = Mutex()
    private var socket: WebSocket? = null
    private var reconnectJob: Job? = null
    private var wsWanted = false
    private var backoff = 1000L
    private var lastTypingSent = 0L

    // =====================================================================
    // Başlatma
    // =====================================================================
    fun init(application: Application) {
        app = application
        Store.init(app)
        Api.baseUrl = Store.serverUrl
        themeMode = Store.theme
        backgroundOn = Store.background
        val s = Store.loadSecret() ?: return
        try {
            val j = JSONObject(s)
            priv = Crypto.unb64(j.getString("priv"))
            Api.token = j.getString("token")
            me = Me(
                j.getString("id"), j.getString("name"), j.getString("email"),
                j.optString("phone", "").ifEmpty { null }, j.optString("about", ""), j.getString("pub"),
            )
            val k = j.optJSONObject("keys")
            if (k != null) {
                val ids = k.keys()
                while (ids.hasNext()) {
                    val id = ids.next()
                    chatKeys[id] = Crypto.unb64(k.getString(id))
                }
            }
            afterSignIn()
        } catch (e: Exception) {
            Store.clearSecret()
            me = null
        }
    }

    private fun afterSignIn() {
        scope.launch {
            refreshChats()
            connectWs()
            applyBackground()
        }
    }

    /** Sunucu uykudaysa uyandırmak için hafif bir istek. */
    fun warmUp() {
        scope.launch(io) {
            try { Api.request("GET", "/healthz") } catch (_: Exception) { }
        }
    }

    fun setServer(url: String) {
        var u = url.trim().trimEnd('/')
        if (u.isEmpty()) u = BuildConfig.DEFAULT_SERVER_URL
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
        Store.serverUrl = u
        Api.baseUrl = u
    }

    fun setTheme(v: Int) { Store.theme = v; themeMode = v }

    fun setBackground(on: Boolean) {
        Store.background = on
        backgroundOn = on
        applyBackground()
    }

    private fun applyBackground() {
        if (me != null && Store.background) ConnectionService.start(app) else ConnectionService.stop(app)
    }

    fun onForeground(fg: Boolean) {
        appForeground = fg
        if (me == null) return
        if (fg) {
            connectWs()
            scope.launch { refreshChats() }
        } else if (!Store.background) {
            disconnectWs()
        }
    }

    // =====================================================================
    // Hesap
    // =====================================================================
    suspend fun register(email: String, password: String, name: String, phone: String) {
        val prepared = withContext(Dispatchers.Default) {
            val id = Crypto.generateIdentity()
            Triple(Crypto.authSecret(email, password), id, Crypto.wrapPrivateKey(password, id.priv))
        }
        val body = JSONObject()
            .put("email", email.trim())
            .put("password", prepared.first)
            .put("name", name.trim())
            .put("publicKey", Crypto.b64(prepared.second.pub))
            .put("encPrivateKey", prepared.third)
        if (phone.isNotBlank()) body.put("phone", phone.trim())
        withContext(io) { Api.request("POST", "/api/auth/register", body) }
    }

    suspend fun resendCode(email: String) {
        withContext(io) { Api.request("POST", "/api/auth/resend", JSONObject().put("email", email.trim())) }
    }

    suspend fun verify(email: String, password: String, code: String) {
        val res = withContext(io) {
            Api.request("POST", "/api/auth/verify", JSONObject().put("email", email.trim()).put("code", code.trim()))
        }
        completeSignIn(JSONObject(res.text), password)
    }

    suspend fun login(email: String, password: String) {
        val secret = withContext(Dispatchers.Default) { Crypto.authSecret(email, password) }
        val res = withContext(io) {
            Api.request("POST", "/api/auth/login", JSONObject().put("email", email.trim()).put("password", secret))
        }
        completeSignIn(JSONObject(res.text), password)
    }

    private suspend fun completeSignIn(session: JSONObject, password: String) {
        val u = session.getJSONObject("user")
        val privBytes = withContext(Dispatchers.Default) {
            Crypto.unwrapPrivateKey(password, session.getString("encPrivateKey"))
        }
        priv = privBytes
        Api.token = session.getString("token")
        chatKeys.clear()
        previewCache.clear()
        messages.clear()
        me = parseMe(u)
        persist()
        afterSignIn()
    }

    private fun parseMe(u: JSONObject) = Me(
        u.getString("id"), u.getString("name"), u.optString("email", ""),
        if (u.isNull("phone")) null else u.optString("phone", "").ifEmpty { null },
        u.optString("about", ""), u.getString("publicKey"),
    )

    suspend fun updateProfile(name: String, about: String, phone: String) {
        val body = JSONObject().put("name", name.trim()).put("about", about.trim()).put("phone", phone.trim())
        val res = withContext(io) { Api.request("PUT", "/api/me", body) }
        me = parseMe(JSONObject(res.text))
        persist()
    }

    fun logout(message: String? = null) {
        wsWanted = false
        disconnectWs()
        ConnectionService.stop(app)
        Store.clearSecret()
        Api.token = null
        priv = null
        chatKeys.clear()
        previewCache.clear()
        messages.clear()
        hasMore.clear()
        typing.clear()
        chats = emptyList()
        chatsLoaded = false
        me = null
        try { File(app.cacheDir, "dl").deleteRecursively() } catch (_: Exception) { }
        notice = message
    }

    suspend fun deleteAccount(password: String) {
        val email = me?.email ?: return
        val secret = withContext(Dispatchers.Default) { Crypto.authSecret(email, password) }
        withContext(io) { Api.request("DELETE", "/api/me", JSONObject().put("password", secret)) }
        logout("Hesabın silindi.")
    }

    private fun persist() {
        val m = me ?: return
        val p = priv ?: return
        val keys = JSONObject()
        for ((k, v) in chatKeys) keys.put(k, Crypto.b64(v))
        val j = JSONObject()
            .put("id", m.id).put("name", m.name).put("email", m.email)
            .put("phone", m.phone ?: "").put("about", m.about).put("pub", m.publicKey)
            .put("priv", Crypto.b64(p)).put("token", Api.token ?: "").put("keys", keys)
        Store.saveSecret(j.toString())
    }

    // =====================================================================
    // Sohbet listesi ve anahtarlar
    // =====================================================================
    private fun parseRaw(j: JSONObject) = RawMsg(
        id = j.getInt("id"),
        chatId = j.getString("chatId"),
        senderId = j.getString("senderId"),
        clientId = if (j.isNull("clientId")) null else j.optString("clientId"),
        iv = j.getString("iv"),
        ct = j.getString("ct"),
        kind = j.optString("kind", "text"),
        createdAt = j.optDouble("createdAt", 0.0).toLong(),
    )

    private fun parseChat(j: JSONObject): Chat {
        val arr = j.getJSONArray("members")
        val members = ArrayList<Member>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            members.add(
                Member(
                    m.getString("id"), m.optString("name", "?"), m.optString("about", ""),
                    m.getString("publicKey"), m.optString("role", "member"),
                    m.optInt("lastReadId", 0), m.optBoolean("online", false),
                )
            )
        }
        val lm = j.optJSONObject("lastMessage")
        return Chat(
            id = j.getString("id"),
            type = j.getString("type"),
            name = if (j.isNull("name")) null else j.getString("name"),
            createdBy = j.optString("createdBy", ""),
            createdAt = j.optDouble("createdAt", 0.0).toLong(),
            wrappedKey = j.getString("wrappedKey"),
            wrappedBy = j.getString("wrappedBy"),
            wrappedByPublicKey = if (j.isNull("wrappedByPublicKey")) null else j.optString("wrappedByPublicKey"),
            unread = j.optInt("unread", 0),
            lastMessage = if (lm != null) parseRaw(lm) else null,
            members = members,
        )
    }

    suspend fun refreshChats() {
        if (me == null) return
        refreshLock.withLock {
            try {
                val res = withContext(io) { Api.request("GET", "/api/chats") }
                val arr = JSONObject(res.text).getJSONArray("chats")
                val list = ArrayList<Chat>()
                for (i in 0 until arr.length()) list.add(parseChat(arr.getJSONObject(i)))
                val alive = list.map { it.id }.toSet()
                chats = list
                for (id in chatKeys.keys.toList()) if (id !in alive) chatKeys.remove(id)
                var changed = false
                for (c in list) if (!chatKeys.containsKey(c.id) && chatKey(c) != null) changed = true
                if (changed) persist()
                chatsLoaded = true
            } catch (e: ApiException) {
                if (e.status == 401) logout("Oturum süresi doldu, tekrar giriş yap.")
            } catch (e: Exception) {
                // ağ yok: eldeki liste kalır
            }
        }
    }

    private fun chatOf(id: String): Chat? = chats.find { it.id == id }

    fun chatKey(c: Chat): ByteArray? {
        chatKeys[c.id]?.let { return it }
        val p = priv ?: return null
        val self = me ?: return null
        val wrapperPub: String? = if (c.wrappedBy == self.id) {
            self.publicKey
        } else {
            c.members.find { it.id == c.wrappedBy }?.publicKey ?: c.wrappedByPublicKey
        }
        if (wrapperPub == null) return null
        return try {
            val k = Crypto.unwrapChatKey(p, Crypto.unb64(wrapperPub), c.wrappedKey)
            chatKeys[c.id] = k
            k
        } catch (e: Exception) {
            null
        }
    }

    fun title(c: Chat): String {
        if (c.isGroup) return c.name ?: "Grup"
        val other = c.members.find { it.id != me?.id }
        return other?.name ?: "Silinmiş kullanıcı"
    }

    fun otherMember(c: Chat): Member? = c.members.find { it.id != me?.id }

    fun senderName(c: Chat, userId: String): String =
        c.members.find { it.id == userId }?.name ?: "Eski üye"

    // =====================================================================
    // Mesajlar
    // =====================================================================
    private fun toMsg(raw: RawMsg): Msg {
        val c = chatOf(raw.chatId)
        val key = if (c != null) chatKey(c) else null
        fun bad() = Msg(
            key = raw.clientId ?: "s${raw.id}", id = raw.id, chatId = raw.chatId, senderId = raw.senderId,
            createdAt = raw.createdAt, text = null, file = null, status = 1, undecryptable = true, clientId = raw.clientId,
        )
        if (key == null) return bad()
        return try {
            val j = JSONObject(Crypto.decryptMessage(key, raw.chatId, raw.senderId, raw.iv, raw.ct))
            val file = if (j.optString("t") == "file") {
                FileInfo(
                    j.getString("id"), j.optString("name", "dosya"), j.optString("mime", "application/octet-stream"),
                    j.optLong("size", 0), j.optString("sha", ""),
                )
            } else null
            Msg(
                key = raw.clientId ?: "s${raw.id}", id = raw.id, chatId = raw.chatId, senderId = raw.senderId,
                createdAt = raw.createdAt, text = if (file == null) j.optString("text", "") else null,
                file = file, status = 1, clientId = raw.clientId,
            )
        } catch (e: Exception) {
            bad()
        }
    }

    private fun upsert(chatId: String, m: Msg) {
        val list = messages[chatId] ?: emptyList()
        val i = list.indexOfFirst { (m.id != 0 && it.id == m.id) || (m.clientId != null && it.clientId == m.clientId) }
        val out = if (i >= 0) list.toMutableList().also { it[i] = m } else list + m
        messages[chatId] = out.sortedWith(
            compareBy<Msg>({ if (it.id == 0) Int.MAX_VALUE else it.id }, { it.createdAt })
        )
    }

    suspend fun loadMessages(chatId: String, older: Boolean = false) {
        val cur = messages[chatId]
        val before = if (older) cur?.firstOrNull { it.id > 0 }?.id else null
        val path = "/api/chats/$chatId/messages?limit=50" + (if (before != null) "&before=$before" else "")
        val res = try {
            withContext(io) { Api.request("GET", path) }
        } catch (e: Exception) {
            notice = errorText(e)
            return
        }
        val j = JSONObject(res.text)
        val arr: JSONArray = j.getJSONArray("messages")
        for (i in 0 until arr.length()) upsert(chatId, toMsg(parseRaw(arr.getJSONObject(i))))
        if (older || cur == null) hasMore[chatId] = j.optBoolean("hasMore", false)
        if (messages[chatId] == null) messages[chatId] = emptyList()
    }

    /** Listede gösterilecek son mesaj özeti (çözülmüş). */
    fun preview(c: Chat): String {
        val lm = c.lastMessage ?: return "Sohbet başladı"
        val m = previewCache[lm.id] ?: toMsg(lm).also { if (!it.undecryptable) previewCache[lm.id] = it }
        val who = when {
            lm.senderId == me?.id -> "Sen: "
            c.isGroup -> senderName(c, lm.senderId).substringBefore(' ') + ": "
            else -> ""
        }
        val file = m.file
        val body = when {
            m.undecryptable -> "🔒 Şifreli mesaj"
            file != null -> "📎 " + file.name
            else -> m.text ?: ""
        }
        return who + body
    }

    private fun updateChat(chatId: String, f: (Chat) -> Chat) {
        chats = chats.map { if (it.id == chatId) f(it) else it }
    }

    fun sendText(chatId: String, text: String) {
        val t = text.trim()
        val self = me ?: return
        if (t.isEmpty()) return
        val cid = UUID.randomUUID().toString()
        upsert(
            chatId,
            Msg(cid, 0, chatId, self.id, System.currentTimeMillis(), t, null, 0, clientId = cid),
        )
        scope.launch { doSend(chatId, cid, JSONObject().put("t", "text").put("text", t), "text") }
    }

    fun retry(chatId: String, m: Msg) {
        val cid = m.clientId ?: return
        val t = m.text ?: return
        upsert(chatId, m.copy(status = 0))
        scope.launch { doSend(chatId, cid, JSONObject().put("t", "text").put("text", t), "text") }
    }

    private suspend fun doSend(chatId: String, cid: String, body: JSONObject, kind: String) {
        val self = me ?: return
        val c = chatOf(chatId)
        val key = if (c != null) chatKey(c) else null
        if (key == null) { markFailed(chatId, cid); return }
        try {
            val enc = withContext(Dispatchers.Default) { Crypto.encryptMessage(key, chatId, self.id, body.toString()) }
            val req = JSONObject().put("clientId", cid).put("iv", enc.iv).put("ct", enc.ct).put("kind", kind)
            val res = withContext(io) { Api.request("POST", "/api/chats/$chatId/messages", req) }
            val raw = parseRaw(JSONObject(res.text).getJSONObject("message"))
            upsert(chatId, toMsg(raw))
            updateChat(chatId) { it.copy(lastMessage = raw) }
        } catch (e: Exception) {
            markFailed(chatId, cid)
            if (e is ApiException && e.status == 403) refreshChats()
        }
    }

    private fun markFailed(chatId: String, cid: String) {
        val m = messages[chatId]?.find { it.clientId == cid } ?: return
        upsert(chatId, m.copy(status = 2))
    }

    fun sendFile(chatId: String, uri: Uri) {
        val self = me ?: return
        scope.launch {
            val cr = app.contentResolver
            var name = "dosya"
            var size = -1L
            try {
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) {
                        val ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = cur.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0 && !cur.isNull(ni)) name = cur.getString(ni)
                        if (si >= 0 && !cur.isNull(si)) size = cur.getLong(si)
                    }
                }
            } catch (_: Exception) { }
            if (size > MAX_FILE_BYTES) { notice = "Dosya çok büyük (en fazla 25 MB)."; return@launch }
            val mime = cr.getType(uri) ?: "application/octet-stream"
            val c = chatOf(chatId)
            val key = if (c != null) chatKey(c) else null
            if (key == null) { notice = "Bu sohbetin anahtarı bulunamadı."; return@launch }
            val cid = UUID.randomUUID().toString()
            try {
                val bytes = withContext(io) { cr.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0) }
                if (bytes.isEmpty()) { notice = "Dosya okunamadı."; return@launch }
                if (bytes.size > MAX_FILE_BYTES) { notice = "Dosya çok büyük (en fazla 25 MB)."; return@launch }
                val placeholder = FileInfo("", name, mime, bytes.size.toLong(), "")
                upsert(chatId, Msg(cid, 0, chatId, self.id, System.currentTimeMillis(), null, placeholder, 0, clientId = cid))
                val blob = withContext(Dispatchers.Default) { Crypto.encryptFile(key, chatId, bytes) }
                val sha = Crypto.sha512Hex(blob)
                val up = withContext(io) {
                    Api.request("POST", "/api/chats/$chatId/files", bytes = blob, headers = mapOf("x-sha512" to sha))
                }
                val fileId = JSONObject(up.text).getString("fileId")
                val meta = JSONObject().put("t", "file").put("id", fileId).put("name", name)
                    .put("mime", mime).put("size", bytes.size.toLong()).put("sha", sha)
                doSend(chatId, cid, meta, "file")
            } catch (e: Exception) {
                messages[chatId]?.find { it.clientId == cid }?.let { upsert(chatId, it.copy(status = 2)) }
                notice = errorText(e)
            }
        }
    }

    /** Dosyayı indirir, SHA-512'yi doğrular, çözer ve önbelleğe yazar. */
    suspend fun fetchFile(chatId: String, f: FileInfo): File {
        val c = chatOf(chatId) ?: throw IllegalStateException("Sohbet bulunamadı")
        val key = chatKey(c) ?: throw IllegalStateException("Sohbet anahtarı yok")
        val dir = File(app.cacheDir, "dl").apply { mkdirs() }
        val safe = f.name.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").take(60)
        val out = File(dir, "${f.id.take(8)}_$safe")
        if (out.exists() && out.length() == f.size) return out
        return withContext(io) {
            val blob = Api.request("GET", "/api/files/${f.id}").bytes
            if (Crypto.sha512Hex(blob) != f.sha) throw IllegalStateException("Dosya özeti (SHA-512) uyuşmuyor, dosya bozulmuş.")
            val plain = Crypto.decryptFile(key, chatId, blob)
            out.writeBytes(plain)
            out
        }
    }

    fun markReadIfNeeded(chatId: String) {
        if (!appForeground) return
        val self = me ?: return
        val last = messages[chatId]?.lastOrNull { it.id > 0 }?.id ?: return
        val c = chatOf(chatId) ?: return
        val myRead = c.members.find { it.id == self.id }?.lastReadId ?: 0
        if (last <= myRead && c.unread == 0) return
        updateChat(chatId) { ch ->
            ch.copy(
                unread = 0,
                members = ch.members.map { if (it.id == self.id) it.copy(lastReadId = maxOf(it.lastReadId, last)) else it },
            )
        }
        Notifier.cancel(app, chatId)
        scope.launch {
            try {
                withContext(io) { Api.request("POST", "/api/chats/$chatId/read", JSONObject().put("upTo", last)) }
            } catch (_: Exception) { }
        }
    }

    fun sendTyping(chatId: String) {
        val t = System.currentTimeMillis()
        if (t - lastTypingSent < 3000) return
        lastTypingSent = t
        socket?.send(JSONObject().put("type", "typing").put("chatId", chatId).toString())
    }

    /** Benim mesajım diğer tüm üyeler tarafından okundu mu? */
    fun readByAll(c: Chat, m: Msg): Boolean {
        if (m.id == 0) return false
        val others = c.members.filter { it.id != me?.id }
        return others.isNotEmpty() && others.all { it.lastReadId >= m.id }
    }

    // =====================================================================
    // Kişi arama, sohbet ve grup yönetimi
    // =====================================================================
    suspend fun searchUser(q: String): List<UserLite> {
        val res = withContext(io) {
            Api.request("GET", "/api/users/search?q=" + java.net.URLEncoder.encode(q.trim(), "UTF-8"))
        }
        val arr = JSONObject(res.text).getJSONArray("users")
        val out = ArrayList<UserLite>()
        for (i in 0 until arr.length()) {
            val u = arr.getJSONObject(i)
            out.add(UserLite(u.getString("id"), u.optString("name", "?"), u.optString("about", ""), u.getString("publicKey")))
        }
        return out
    }

    suspend fun openDirect(u: UserLite): String {
        chats.find { !it.isGroup && it.members.any { m -> m.id == u.id } }?.let { return it.id }
        val self = me ?: throw IllegalStateException("Oturum yok")
        val p = priv ?: throw IllegalStateException("Anahtar yok")
        val body = withContext(Dispatchers.Default) {
            val key = Crypto.randomBytes(32)
            JSONObject()
                .put("type", "direct")
                .put("myWrappedKey", Crypto.wrapChatKey(p, Crypto.unb64(self.publicKey), key))
                .put(
                    "members",
                    JSONArray().put(
                        JSONObject().put("userId", u.id)
                            .put("wrappedKey", Crypto.wrapChatKey(p, Crypto.unb64(u.publicKey), key))
                    )
                )
        }
        val res = withContext(io) { Api.request("POST", "/api/chats", body) }
        val id = JSONObject(res.text).getString("chatId")
        refreshChats()
        return id
    }

    suspend fun createGroup(name: String, users: List<UserLite>): String {
        val self = me ?: throw IllegalStateException("Oturum yok")
        val p = priv ?: throw IllegalStateException("Anahtar yok")
        val body = withContext(Dispatchers.Default) {
            val key = Crypto.randomBytes(32)
            val members = JSONArray()
            for (u in users) {
                members.put(
                    JSONObject().put("userId", u.id)
                        .put("wrappedKey", Crypto.wrapChatKey(p, Crypto.unb64(u.publicKey), key))
                )
            }
            JSONObject().put("type", "group").put("name", name.trim())
                .put("myWrappedKey", Crypto.wrapChatKey(p, Crypto.unb64(self.publicKey), key))
                .put("members", members)
        }
        val res = withContext(io) { Api.request("POST", "/api/chats", body) }
        val id = JSONObject(res.text).getString("chatId")
        refreshChats()
        return id
    }

    suspend fun addMember(chatId: String, u: UserLite) {
        val c = chatOf(chatId) ?: return
        val key = chatKey(c) ?: throw IllegalStateException("Sohbet anahtarı yok")
        val p = priv ?: return
        val wrapped = withContext(Dispatchers.Default) { Crypto.wrapChatKey(p, Crypto.unb64(u.publicKey), key) }
        withContext(io) {
            Api.request("POST", "/api/chats/$chatId/members", JSONObject().put("userId", u.id).put("wrappedKey", wrapped))
        }
        refreshChats()
    }

    suspend fun removeMember(chatId: String, userId: String) {
        withContext(io) { Api.request("DELETE", "/api/chats/$chatId/members/$userId") }
        refreshChats()
    }

    suspend fun leaveChat(chatId: String) {
        withContext(io) { Api.request("DELETE", "/api/chats/$chatId/members/me") }
        dropChat(chatId)
    }

    suspend fun renameGroup(chatId: String, name: String) {
        withContext(io) { Api.request("PUT", "/api/chats/$chatId", JSONObject().put("name", name.trim())) }
        refreshChats()
    }

    private fun dropChat(chatId: String) {
        chats = chats.filter { it.id != chatId }
        messages.remove(chatId)
        hasMore.remove(chatId)
        chatKeys.remove(chatId)
        persist()
        Notifier.cancel(app, chatId)
    }

    // =====================================================================
    // WebSocket (gerçek zamanlı)
    // =====================================================================
    fun connectWs() {
        if (me == null) return
        wsWanted = true
        if (socket != null) return
        val url = Api.baseUrl.trimEnd('/').replaceFirst("http", "ws") + "/ws"
        val req = try { Request.Builder().url(url).build() } catch (e: Exception) { return }
        val ws = Api.client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(JSONObject().put("type", "auth").put("token", Api.token ?: "").toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                main.post { onWsEvent(webSocket, text) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                main.post { onWsDown(webSocket) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                main.post { onWsDown(webSocket) }
            }
        })
        socket = ws
    }

    private fun disconnectWs() {
        reconnectJob?.cancel()
        reconnectJob = null
        wsWanted = false
        socket?.close(1000, null)
        socket = null
        connected = false
    }

    private fun onWsDown(ws: WebSocket) {
        if (socket !== ws) return
        socket = null
        connected = false
        if (wsWanted && me != null) {
            reconnectJob?.cancel()
            reconnectJob = scope.launch {
                delay(backoff)
                backoff = minOf(backoff * 2, 30_000L)
                connectWs()
            }
        }
    }

    private fun onWsEvent(ws: WebSocket, text: String) {
        if (socket !== ws) return
        val j = try { JSONObject(text) } catch (e: Exception) { return }
        when (j.optString("type")) {
            "ready" -> {
                connected = true
                backoff = 1000L
                scope.launch {
                    refreshChats()
                    openChatId?.let { loadMessages(it) }
                }
            }
            "auth_error" -> logout("Oturum süresi doldu, tekrar giriş yap.")
            "message" -> onIncoming(parseRaw(j.getJSONObject("message")))
            "chat_updated", "profile_updated" -> scope.launch { refreshChats() }
            "chat_removed" -> dropChat(j.optString("chatId"))
            "read" -> {
                val cid = j.optString("chatId")
                val uid = j.optString("userId")
                val upTo = j.optInt("upTo")
                updateChat(cid) { ch -> ch.copy(members = ch.members.map { if (it.id == uid) it.copy(lastReadId = maxOf(it.lastReadId, upTo)) else it }) }
            }
            "typing" -> typing[j.optString("chatId") + "|" + j.optString("userId")] = System.currentTimeMillis()
            "presence" -> {
                val uid = j.optString("userId")
                val on = j.optBoolean("online")
                chats = chats.map { ch -> ch.copy(members = ch.members.map { if (it.id == uid) it.copy(online = on) else it }) }
            }
        }
    }

    private fun onIncoming(raw: RawMsg) {
        scope.launch {
            val self = me ?: return@launch
            if (chatOf(raw.chatId) == null || chatOf(raw.chatId)?.let { chatKey(it) } == null) refreshChats()
            val c = chatOf(raw.chatId) ?: return@launch
            val m = toMsg(raw)
            upsert(raw.chatId, m)
            val mine = raw.senderId == self.id
            val open = openChatId == raw.chatId && appForeground
            updateChat(raw.chatId) { it.copy(lastMessage = raw, unread = if (mine || open) it.unread else it.unread + 1) }
            if (open) markReadIfNeeded(raw.chatId)
            if (!mine && !appForeground) {
                val file = m.file
                val body = when {
                    m.undecryptable -> "🔒 Yeni şifreli mesaj"
                    file != null -> "📎 " + file.name
                    else -> m.text ?: ""
                }
                val who = if (c.isGroup) senderName(c, raw.senderId) + ": " else ""
                Notifier.message(app, raw.chatId, title(c), who + body)
            }
        }
    }
}

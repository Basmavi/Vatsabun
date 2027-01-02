package com.vatsabun.app

import android.app.Application
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
    const val VIDEO_NOTE = "videonote.mp4"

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
    fun patchMe(f: (Me) -> Me) { me = me?.let(f) }
    var pendingOpen by mutableStateOf<String?>(null)

    /** Başka uygulamadan "Paylaş" ile gelen içerik; kullanıcı sohbet seçene kadar bekler. */
    var shareUris by mutableStateOf<List<android.net.Uri>>(emptyList())
    var shareText by mutableStateOf<String?>(null)
    val hasShare: Boolean get() = shareUris.isNotEmpty() || !shareText.isNullOrBlank()
    fun clearShare() { shareUris = emptyList(); shareText = null }
    var themeMode by mutableIntStateOf(0)
        private set
    var backgroundOn by mutableStateOf(true)
        private set

    // Özel renkler (0 = varsayılan)
    var accentColor by mutableIntStateOf(0)
    var outColor by mutableIntStateOf(0)
    var inColor by mutableIntStateOf(0)
    var bgColor by mutableIntStateOf(0)

    fun setColor(slot: String, argb: Int) {
        Store.setColor(slot, argb)
        when (slot) { "accent" -> accentColor = argb; "out" -> outColor = argb; "in" -> inColor = argb; "bg" -> bgColor = argb }
    }
    fun resetColors() { for (k in listOf("accent", "out", "in", "bg")) setColor(k, 0) }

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
        Names.load()
        Api.baseUrl = Store.serverUrl
        themeMode = Store.theme
        backgroundOn = Store.background
        accentColor = Store.color("accent"); outColor = Store.color("out"); inColor = Store.color("in"); bgColor = Store.color("bg")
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

    /** Hesapta kurtarma anahtarı yedeği var mı (null: bilinmiyor). */
    var hasRecovery by mutableStateOf<Boolean?>(null)

    private fun afterSignIn() {
        scope.launch {
            try {
                val r = withContext(io) { Api.request("GET", "/api/me") }
                hasRecovery = JSONObject(r.text).optBoolean("hasRecovery", false)
                me = parseMe(JSONObject(r.text))
            } catch (_: Exception) { }
            refreshChats()
            connectWs()
            applyBackground()
            Extra.refreshAll()
            Names.autoSync(app)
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
        if (!fg) CallManager.onBackground()
        if (fg) {
            connectWs()
            scope.launch { refreshChats() }
        } else if (!Store.background && !CallManager.inCall) {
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

    /** Giriş: e-posta ya da telefon numarası. */
    suspend fun loginAny(id: String, password: String) {
        val t = id.trim()
        val email = if (t.contains("@")) t else {
            val r = withContext(io) { Api.request("POST", "/api/auth/lookup", JSONObject().put("phone", t)) }
            JSONObject(r.text).getString("email")
        }
        login(email, password)
    }

    suspend fun login(email: String, password: String) {
        val secret = withContext(Dispatchers.Default) { Crypto.authSecret(email, password) }
        val res = withContext(io) {
            Api.request("POST", "/api/auth/login", JSONObject().put("email", email.trim()).put("password", secret))
        }
        val j = JSONObject(res.text)
        if (res.status == 202 || j.optBoolean("twoFactor", false)) {
            throw TwoFactorRequired(email.trim(), password, j.getString("challengeId"), j.optBoolean("needsPhone", false), j.optBoolean("phoneSkipped", false))
        }
        completeSignIn(j, password)
    }

    /** Parola doğru ama ikinci adım (e-posta / SMS kodu) gerekiyor. */
    class TwoFactorRequired(
        val email: String, val password: String, val challengeId: String, val needsPhone: Boolean, val phoneSkipped: Boolean,
    ) : Exception("two_factor")

    suspend fun finishTwoFactor(t: TwoFactorRequired, emailCode: String, phoneCode: String) {
        val body = JSONObject().put("challengeId", t.challengeId).put("emailCode", emailCode.trim())
        if (t.needsPhone) body.put("phoneCode", phoneCode.trim())
        val res = withContext(io) { Api.request("POST", "/api/auth/login/2fa", body) }
        completeSignIn(JSONObject(res.text), t.password)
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
        u.optDouble("avatarV", 0.0).toLong(), u.optBoolean("twoFactor", false), u.optString("visibility", "everyone"),
        u.optBoolean("smsAvailable", false), u.optBoolean("official", false),
    )

    // ----- hesap kurtarma -----
    /** Kurtarma anahtarı üretir, özel anahtarı onunla şifreleyip sunucuya yedekler. Anahtarı döndürür (bir kez gösterilir). */
    suspend fun createRecoveryKey(): String {
        val p = priv ?: throw IllegalStateException("Oturum yok")
        val key = Crypto.generateRecoveryKey()
        val backup = withContext(Dispatchers.Default) { Crypto.wrapPrivateKey(Crypto.normalizeRecoveryKey(key), p) }
        withContext(io) { Api.request("PUT", "/api/me/recovery", JSONObject().put("recoveryBackup", backup)) }
        hasRecovery = true
        return key
    }

    suspend fun recoverRequest(email: String) {
        withContext(io) { Api.request("POST", "/api/auth/recover/request", JSONObject().put("email", email.trim())) }
    }

    class RecoverTicket(val token: String, val backup: String?)

    suspend fun recoverCheck(email: String, code: String): RecoverTicket {
        val r = withContext(io) {
            Api.request("POST", "/api/auth/recover/check", JSONObject().put("email", email.trim()).put("code", code.trim()))
        }
        val j = JSONObject(r.text)
        return RecoverTicket(j.getString("token"), if (j.isNull("recoveryBackup")) null else j.getString("recoveryBackup"))
    }

    /** recoveryKey doluysa kimlik korunur; boşsa (reset) yeni kimlik üretilir ve eski mesajlar kaybolur. */
    suspend fun recoverFinish(email: String, t: RecoverTicket, newPassword: String, recoveryKey: String?) {
        val body = JSONObject().put("token", t.token)
        val enc: String
        if (recoveryKey != null && t.backup != null) {
            val priv0 = withContext(Dispatchers.Default) {
                try { Crypto.unwrapPrivateKey(Crypto.normalizeRecoveryKey(recoveryKey), t.backup) }
                catch (e: Exception) { throw IllegalStateException("Kurtarma anahtarı hatalı.") }
            }
            enc = withContext(Dispatchers.Default) { Crypto.wrapPrivateKey(newPassword, priv0) }
        } else {
            val id = withContext(Dispatchers.Default) { Crypto.generateIdentity() }
            enc = withContext(Dispatchers.Default) { Crypto.wrapPrivateKey(newPassword, id.priv) }
            body.put("publicKey", Crypto.b64(id.pub))
        }
        body.put("password", withContext(Dispatchers.Default) { Crypto.authSecret(email, newPassword) })
        body.put("encPrivateKey", enc)
        val res = withContext(io) { Api.request("POST", "/api/auth/recover/finish", body) }
        completeSignIn(JSONObject(res.text), newPassword)
    }

    suspend fun updateProfile(name: String, about: String, phone: String) {
        val body = JSONObject().put("name", name.trim()).put("about", about.trim()).put("phone", phone.trim())
        val res = withContext(io) { Api.request("PUT", "/api/me", body) }
        me = parseMe(JSONObject(res.text))
        persist()
    }

    fun logout(message: String? = null) {
        scope.launch { CallManager.shutdown() }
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
        LiveLocationService.stop(app)
        Local.wipe()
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
        Media.wipeAccount(app)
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
    val reactions = mutableStateMapOf<Int, List<Pair<String, String>>>()
    data class Broadcast(val id: String, val text: String, val createdAt: Long)
    val broadcasts = mutableStateListOf<Broadcast>()
    val bannedList = mutableStateListOf<Pair<String, String>>()

    /** Anket oyları: mesaj numarası -> (kullanıcı, seçilen seçenekler). */
    val votes = mutableStateMapOf<Int, List<Pair<String, List<Int>>>>()

    private fun readVotes(id: Int, arr: JSONArray?) {
        if (arr == null) return
        val l = (0 until arr.length()).map { arr.getJSONObject(it) }.map { o ->
            val a = o.getJSONArray("options")
            o.getString("userId") to (0 until a.length()).map { a.getInt(it) }
        }
        if (l.isEmpty()) votes.remove(id) else votes[id] = l
    }

    private fun readReactions(id: Int, arr: JSONArray?) {
        if (arr == null) return
        val l = (0 until arr.length()).map { arr.getJSONObject(it) }.map { it.getString("userId") to it.getString("emoji") }
        if (l.isEmpty()) reactions.remove(id) else reactions[id] = l
    }

    fun react(chatId: String, m: Msg, emoji: String?) {
        scope.launch {
            try {
                val me = Repo.me?.id ?: return@launch
                withContext(io) {
                    Api.request("PUT", "/api/chats/$chatId/messages/${m.id}/reaction", JSONObject().put("emoji", emoji ?: JSONObject.NULL))
                }
                val rest = (reactions[m.id] ?: emptyList()).filter { it.first != me }
                val now = if (emoji == null) rest else rest + (me to emoji)
                if (now.isEmpty()) reactions.remove(m.id) else reactions[m.id] = now
            } catch (e: Exception) { notice = errorText(e) }
        }
    }

    fun loadBroadcasts() {
        scope.launch {
            try {
                val r = withContext(io) { Api.request("GET", "/api/broadcasts") }
                val a = JSONObject(r.text).getJSONArray("broadcasts")
                broadcasts.clear()
                for (i in 0 until a.length()) a.getJSONObject(i).let { broadcasts.add(Broadcast(it.getString("id"), it.getString("text"), it.optDouble("createdAt", 0.0).toLong())) }
            } catch (_: Exception) {}
        }
    }

    fun sendBroadcast(text: String) {
        scope.launch {
            try {
                val r = withContext(io) { Api.request("POST", "/api/admin/broadcast", JSONObject().put("text", text)) }
                notice = "Duyuru gönderildi (" + JSONObject(r.text).optInt("recipients") + " kişi)."
            } catch (e: Exception) { notice = errorText(e) }
        }
    }

    fun loadBanned() {
        scope.launch {
            try {
                val r = withContext(io) { Api.request("GET", "/api/admin/banned") }
                val a = JSONObject(r.text).getJSONArray("users")
                bannedList.clear()
                for (i in 0 until a.length()) a.getJSONObject(i).let { bannedList.add(it.getString("id") to it.optString("name", "?")) }
            } catch (_: Exception) {}
        }
    }

    fun ban(userId: String, banned: Boolean) {
        scope.launch {
            try {
                withContext(io) { Api.request("POST", "/api/admin/ban", JSONObject().put("userId", userId).put("banned", banned)) }
                notice = if (banned) "Kullanıcı banlandı." else "Ban kaldırıldı."
                loadBanned()
            } catch (e: Exception) { notice = errorText(e) }
        }
    }

    private fun parseRaw(j: JSONObject): RawMsg {
        if (j.has("reactions")) readReactions(j.getInt("id"), j.optJSONArray("reactions"))
        if (j.has("votes")) readVotes(j.getInt("id"), j.optJSONArray("votes"))
        return parseRaw0(j)
    }

    private fun parseRaw0(j: JSONObject) = RawMsg(
        id = j.getInt("id"),
        chatId = j.getString("chatId"),
        senderId = j.getString("senderId"),
        clientId = if (j.isNull("clientId")) null else j.optString("clientId"),
        iv = j.getString("iv"),
        ct = j.getString("ct"),
        kind = j.optString("kind", "text"),
        createdAt = j.optDouble("createdAt", 0.0).toLong(),
        editedAt = if (j.isNull("editedAt")) 0 else j.optDouble("editedAt", 0.0).toLong(),
        deletedAt = if (j.isNull("deletedAt")) 0 else j.optDouble("deletedAt", 0.0).toLong(),
        expiresAt = if (j.isNull("expiresAt")) 0 else j.optDouble("expiresAt", 0.0).toLong(),
        once = j.optBoolean("once", false),
        openedAt = if (j.isNull("openedAt")) 0 else j.optDouble("openedAt", 0.0).toLong(),
    )

    private fun parseChat(j: JSONObject): Chat {
        val arr = j.getJSONArray("members")
        val members = ArrayList<Member>()
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val profile = m.optString("name", "?")
            members.add(
                Member(
                    m.getString("id"), if (m.getString("id") == me?.id) profile else Names.show(m.getString("id"), profile), m.optString("about", ""),
                    m.getString("publicKey"), m.optString("role", "member"),
                    m.optInt("lastReadId", 0), m.optBoolean("online", false), m.optDouble("avatarV", 0.0).toLong(),
                    m.optBoolean("official", false), profile,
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
            pinnedMessageId = if (j.isNull("pinnedMessageId") || !j.has("pinnedMessageId")) null else j.optInt("pinnedMessageId"),
            avatarV = j.optDouble("avatarV", 0.0).toLong(),
            ttl = j.optInt("ttl", 0),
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

    /** Rehber ya da verilen isim değişince listeyi yeniden adlandırır. */
    fun applyNames() {
        val mine = me?.id
        chats = chats.map { c ->
            c.copy(members = c.members.map { m -> if (m.id == mine) m else m.copy(name = Names.show(m.id, m.profileName)) })
        }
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
        if (raw.deletedAt > 0) return Msg(
            key = raw.clientId ?: "s${raw.id}", id = raw.id, chatId = raw.chatId, senderId = raw.senderId,
            createdAt = raw.createdAt, text = null, file = null, status = 1, clientId = raw.clientId, deleted = true,
        )
        if (key == null) return bad()
        return try {
            val j = JSONObject(Crypto.decryptMessage(key, raw.chatId, raw.senderId, raw.iv, raw.ct))
            val tt = j.optString("t")
            val poll = if (tt == "poll") {
                val oa = j.getJSONArray("o")
                PollInfo(j.optString("q"), (0 until oa.length()).map { oa.getString(it) }, j.optBoolean("multi", false))
            } else null
            val loc = if (tt == "loc") LocInfo(j.getDouble("lat"), j.getDouble("lon"), j.optLong("until", 0)) else null
            val code = if (tt == "code") j.optString("c") else null
            val todo = if (tt == "todo") {
                val ia = j.getJSONArray("o")
                TodoInfo(j.optString("q"), (0 until ia.length()).map { ia.getString(it) })
            } else null
            val todoAdd = if (tt == "todoadd") TodoAdd(j.getInt("ref"), j.optString("x")) else null
            val file = if (tt == "file") {
                FileInfo(
                    j.getString("id"), j.optString("name", "dosya"), j.optString("mime", "application/octet-stream"),
                    j.optLong("size", 0), j.optString("sha", ""), j.optInt("dur", 0),
                )
            } else null
            Msg(
                key = raw.clientId ?: "s${raw.id}", id = raw.id, chatId = raw.chatId, senderId = raw.senderId,
                createdAt = raw.createdAt,
                text = when { file != null -> null; poll != null -> "Anket: " + poll.q; loc != null -> if (loc.until > 0) "Canlı konum" else "Konum"; code != null -> code; todo != null -> "Liste: " + todo.title; todoAdd != null -> "Listeye eklendi: " + todoAdd.text; else -> j.optString("text", "") },
                file = file, status = 1, code = code, todo = todo, todoAdd = todoAdd, once = raw.once, openedAt = raw.openedAt,
                clientId = raw.clientId, poll = poll, loc = loc, expiresAt = raw.expiresAt,
                reply = j.optJSONObject("re")?.let { ReplyRef(it.optInt("id"), it.optString("who"), it.optString("text")) },
                edited = raw.editedAt > 0,
            )
        } catch (e: Exception) {
            bad()
        }
    }

    private fun upsert(chatId: String, m: Msg) {
        if (m.deleted && m.id > 0) Media.forget(m.id)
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
        val ck = lm.id * 4 + (if (lm.deletedAt > 0) 2 else 0) + (if (lm.editedAt > 0) 1 else 0)
        val m = previewCache[ck] ?: toMsg(lm).also { if (!it.undecryptable) previewCache[ck] = it }
        val who = when {
            lm.senderId == me?.id -> "Sen: "
            c.isGroup -> senderName(c, lm.senderId).substringBefore(' ') + ": "
            else -> ""
        }
        val file = m.file
        val body = when {
            m.deleted -> "Bu mesaj silindi"
            m.undecryptable -> "Şifreli mesaj"
            m.once -> "Tek seferlik fotoğraf"
            file != null && file.name == VIDEO_NOTE -> "Görüntülü mesaj"
            file != null -> fileLabel(file)
            else -> m.text ?: ""
        }
        return who + body
    }

    private fun updateChat(chatId: String, f: (Chat) -> Chat) {
        chats = chats.map { if (it.id == chatId) f(it) else it }
    }

    fun fileLabel(f: FileInfo): String = when {
        f.dur > 0 -> "Sesli mesaj (" + fmtDur(f.dur) + ")"
        f.mime == "image/gif" -> "GIF"
        f.mime.startsWith("image/") -> "Fotoğraf"
        f.mime.startsWith("video/") -> "Video"
        f.mime.startsWith("audio/") -> "Ses: " + f.name
        else -> "Dosya: " + f.name
    }

    fun fmtDur(s: Int): String = "%d:%02d".format(s / 60, s % 60)

    /** Yanıt kısa özeti: metin ya da dosya etiketi. */
    fun replyRefFor(c: Chat, m: Msg): ReplyRef {
        val body = m.file?.let { fileLabel(it) } ?: (m.text ?: "")
        // bu özet karşı tarafa gider: telefonuma özel isim değil, hesap adı yazılır
        return ReplyRef(m.id, c.members.find { it.id == m.senderId }?.profileName ?: "Eski üye", body.take(120))
    }

    private fun textBody(t: String, re: ReplyRef?): JSONObject {
        val o = JSONObject().put("t", "text").put("text", t)
        if (re != null) o.put("re", JSONObject().put("id", re.id).put("who", re.who).put("text", re.text))
        return o
    }

    fun sendText(chatId: String, text: String, reply: ReplyRef? = null) {
        val t = text.trim()
        val self = me ?: return
        if (t.isEmpty()) return
        val cid = UUID.randomUUID().toString()
        upsert(
            chatId,
            Msg(cid, 0, chatId, self.id, System.currentTimeMillis(), t, null, 0, clientId = cid, reply = reply),
        )
        Sounds.sent()
        scope.launch { doSend(chatId, cid, textBody(t, reply), "text") }
    }

    private fun sendSpecial(chatId: String, body: JSONObject, shown: Msg) {
        upsert(chatId, shown)
        Sounds.sent()
        scope.launch { doSend(chatId, shown.clientId!!, body, "text") }
    }

    /** Anket gönder (soru + 2-10 seçenek). */
    fun sendPoll(chatId: String, q: String, options: List<String>, multi: Boolean) {
        val self = me ?: return
        val opts = options.map { it.trim() }.filter { it.isNotEmpty() }.take(10)
        if (q.isBlank() || opts.size < 2) return
        val cid = UUID.randomUUID().toString()
        val body = JSONObject().put("t", "poll").put("q", q.trim()).put("o", JSONArray(opts)).put("multi", multi)
        sendSpecial(chatId, body, Msg(cid, 0, chatId, self.id, System.currentTimeMillis(), "Anket: " + q.trim(), null, 0, clientId = cid, poll = PollInfo(q.trim(), opts, multi)))
    }

    /** Konum gönder. */
    fun sendLocation(chatId: String, lat: Double, lon: Double) {
        val self = me ?: return
        val cid = UUID.randomUUID().toString()
        val body = JSONObject().put("t", "loc").put("lat", lat).put("lon", lon)
        sendSpecial(chatId, body, Msg(cid, 0, chatId, self.id, System.currentTimeMillis(), "Konum", null, 0, clientId = cid, loc = LocInfo(lat, lon)))
    }

    private fun special(chatId: String, body: JSONObject, make: (String, String) -> Msg): String? {
        val self = me ?: return null
        val cid = UUID.randomUUID().toString()
        sendSpecial(chatId, body, make(cid, self.id))
        return cid
    }

    fun sendCode(chatId: String, code: String) {
        val c = code.trimEnd().take(20000)
        if (c.isBlank()) return
        special(chatId, JSONObject().put("t", "code").put("c", c)) { cid, uid ->
            Msg(cid, 0, chatId, uid, System.currentTimeMillis(), c, null, 0, clientId = cid, code = c)
        }
    }

    fun sendTodo(chatId: String, title: String, items: List<String>) {
        val list = items.map { it.trim() }.filter { it.isNotEmpty() }.take(30)
        if (title.isBlank() || list.isEmpty()) return
        special(chatId, JSONObject().put("t", "todo").put("q", title.trim()).put("o", JSONArray(list))) { cid, uid ->
            Msg(cid, 0, chatId, uid, System.currentTimeMillis(), "Liste: " + title.trim(), null, 0, clientId = cid, todo = TodoInfo(title.trim(), list))
        }
    }

    /** Listeye madde ekleme ayrı bir şifreli mesajdır; istemci listeyle birleştirir. */
    fun addTodo(chatId: String, ref: Int, text: String) {
        val t = text.trim().take(120)
        if (t.isEmpty() || ref <= 0) return
        special(chatId, JSONObject().put("t", "todoadd").put("ref", ref).put("x", t)) { cid, uid ->
            Msg(cid, 0, chatId, uid, System.currentTimeMillis(), "Listeye eklendi: $t", null, 0, clientId = cid, todoAdd = TodoAdd(ref, t))
        }
    }

    private fun locBody(lat: Double, lon: Double, until: Long) = JSONObject().put("t", "loc").put("lat", lat).put("lon", lon).put("until", until)

    /** Canlı konum başlatır; sunucudaki mesaj kimliğini döndürür (0 = gönderilemedi). */
    suspend fun sendLiveLocation(chatId: String, lat: Double, lon: Double, until: Long): Int {
        val self = me ?: return 0
        val cid = UUID.randomUUID().toString()
        upsert(chatId, Msg(cid, 0, chatId, self.id, System.currentTimeMillis(), "Canlı konum", null, 0, clientId = cid, loc = LocInfo(lat, lon, until)))
        doSend(chatId, cid, locBody(lat, lon, until), "text")
        return messages[chatId]?.find { it.clientId == cid }?.id ?: 0
    }

    /** Canlı konumu günceller. false: mesaj artık yok (silinmiş / süresi dolmuş). */
    suspend fun updateLoc(chatId: String, msgId: Int, lat: Double, lon: Double, until: Long): Boolean {
        val self = me ?: return false
        val c = chatOf(chatId) ?: return false
        val key = chatKey(c) ?: return false
        return try {
            val enc = withContext(Dispatchers.Default) { Crypto.encryptMessage(key, chatId, self.id, locBody(lat, lon, until).toString()) }
            val res = withContext(io) { Api.request("PUT", "/api/chats/$chatId/messages/$msgId", JSONObject().put("iv", enc.iv).put("ct", enc.ct)) }
            applyServerMessage(JSONObject(res.text).getJSONObject("message"))
            true
        } catch (e: Exception) {
            !(e is ApiException && e.status in listOf(403, 404, 409))
        }
    }

    /** Tek seferlik fotoğrafı açar: indirir, çözer (diske yazmaz), sunucuya "açıldı" der. */
    suspend fun openOnce(chatId: String, m: Msg): ByteArray {
        val f = m.file ?: throw IllegalStateException("Dosya yok")
        val c = chatOf(chatId) ?: throw IllegalStateException("Sohbet bulunamadı")
        val key = chatKey(c) ?: throw IllegalStateException("Sohbet anahtarı yok")
        val plain = withContext(io) {
            val blob = Api.request("GET", "/api/files/${f.id}").bytes
            if (Crypto.sha512Hex(blob) != f.sha) throw IllegalStateException("Dosya bozulmuş.")
            Crypto.decryptFile(key, chatId, blob)
        }
        val res = withContext(io) { Api.request("POST", "/api/chats/$chatId/messages/${m.id}/opened") }
        applyServerMessage(JSONObject(res.text).getJSONObject("message"))
        return plain
    }

    /** Zamanlanmış mesaj: şimdi şifrelenir, sunucu zamanı gelince gönderir. */
    suspend fun schedule(chatId: String, text: String, at: Long) {
        val self = me ?: return
        val c = chatOf(chatId) ?: return
        val key = chatKey(c) ?: throw IllegalStateException("Sohbet anahtarı yok")
        val enc = withContext(Dispatchers.Default) { Crypto.encryptMessage(key, chatId, self.id, textBody(text.trim(), null).toString()) }
        val body = JSONObject().put("clientId", UUID.randomUUID().toString()).put("iv", enc.iv).put("ct", enc.ct).put("sendAt", at)
        withContext(io) { Api.request("POST", "/api/chats/$chatId/scheduled", body) }
    }

    /** (kimlik, metin, gönderim zamanı) */
    suspend fun listScheduled(chatId: String): List<Triple<Int, String, Long>> {
        val self = me ?: return emptyList()
        val c = chatOf(chatId) ?: return emptyList()
        val key = chatKey(c) ?: return emptyList()
        val res = withContext(io) { Api.request("GET", "/api/chats/$chatId/scheduled") }
        val a = JSONObject(res.text).getJSONArray("scheduled")
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            val text = try { JSONObject(Crypto.decryptMessage(key, chatId, self.id, o.getString("iv"), o.getString("ct"))).optString("text") } catch (e: Exception) { "?" }
            Triple(o.getInt("id"), text, o.optDouble("sendAt", 0.0).toLong())
        }
    }

    suspend fun cancelScheduled(chatId: String, id: Int) {
        withContext(io) { Api.request("DELETE", "/api/chats/$chatId/scheduled/$id") }
    }

    /** Mesajı başka sohbete iletir (hedef sohbetin anahtarıyla yeniden şifrelenir). */
    fun forward(fromChat: String, m: Msg, toChat: String) {
        if (m.once || m.deleted || m.undecryptable || m.todoAdd != null) return
        val file = m.file
        val poll = m.poll
        val loc = m.loc
        val todo = m.todo
        when {
            poll != null -> sendPoll(toChat, poll.q, poll.options, poll.multi)
            loc != null -> sendLocation(toChat, loc.lat, loc.lon)
            m.code != null -> sendCode(toChat, m.code)
            todo != null -> {
                val extra = (messages[fromChat] ?: emptyList()).filter { it.todoAdd?.ref == m.id && !it.deleted }.mapNotNull { it.todoAdd?.text }
                sendTodo(toChat, todo.title, todo.items + extra)
            }
            file != null -> scope.launch {
                try {
                    val src = fetchFile(fromChat, file)
                    val tmp = withContext(io) { File(app.cacheDir, "fwd_" + UUID.randomUUID()).also { src.copyTo(it, overwrite = true) } }
                    sendFile(toChat, Uri.fromFile(tmp), dur = file.dur, nameOverride = file.name, mimeOverride = file.mime, queued = true)
                } catch (e: Exception) { notice = errorText(e) }
            }
            else -> m.text?.let { sendText(toChat, it) }
        }
    }

    /** Ankette oy ver (boş liste oyu geri çeker). */
    fun vote(chatId: String, m: Msg, options: List<Int>) {
        val self = me ?: return
        if (m.id <= 0) return
        val old = votes[m.id]
        val rest = (old ?: emptyList()).filter { it.first != self.id }
        val now = if (options.isEmpty()) rest else rest + (self.id to options)
        if (now.isEmpty()) votes.remove(m.id) else votes[m.id] = now
        scope.launch {
            try {
                withContext(io) { Api.request("PUT", "/api/chats/$chatId/messages/${m.id}/vote", JSONObject().put("options", JSONArray(options))) }
            } catch (e: Exception) {
                if (old == null) votes.remove(m.id) else votes[m.id] = old
                notice = errorText(e)
            }
        }
    }

    /** Kaybolan mesaj süresi (saniye; 0 kapalı). */
    fun setTtl(chatId: String, seconds: Int) {
        scope.launch {
            try {
                withContext(io) { Api.request("PUT", "/api/chats/$chatId/ttl", JSONObject().put("seconds", seconds)) }
                updateChat(chatId) { it.copy(ttl = seconds) }
            } catch (e: Exception) { notice = errorText(e) }
        }
    }

    /** Kendi metin mesajını düzenle. */
    fun editMessage(chatId: String, m: Msg, newText: String) {
        val t = newText.trim()
        val self = me ?: return
        if (t.isEmpty() || m.id == 0 || m.senderId != self.id || m.file != null || m.special) return
        if (t == m.text) return
        val c = chatOf(chatId) ?: return
        val key = chatKey(c) ?: return
        scope.launch {
            try {
                val enc = withContext(Dispatchers.Default) { Crypto.encryptMessage(key, chatId, self.id, textBody(t, m.reply).toString()) }
                val res = withContext(io) {
                    Api.request("PUT", "/api/chats/$chatId/messages/${m.id}", JSONObject().put("iv", enc.iv).put("ct", enc.ct))
                }
                applyServerMessage(JSONObject(res.text).getJSONObject("message"))
            } catch (e: Exception) { notice = errorText(e) }
        }
    }

    /** Herkesten sil (yalnızca gönderen). */
    fun deleteMessage(chatId: String, m: Msg) {
        if (m.id == 0 || m.senderId != me?.id) return
        scope.launch {
            try {
                val res = withContext(io) { Api.request("DELETE", "/api/chats/$chatId/messages/${m.id}") }
                applyServerMessage(JSONObject(res.text).getJSONObject("message"))
                updateChat(chatId) { if (it.pinnedMessageId == m.id) it.copy(pinnedMessageId = null) else it }
            } catch (e: Exception) { notice = errorText(e) }
        }
    }

    /** messageId = null ise sabitlemeyi kaldırır. */
    fun pinMessage(chatId: String, messageId: Int?) {
        scope.launch {
            try {
                val body = JSONObject().put("messageId", messageId ?: JSONObject.NULL)
                withContext(io) { Api.request("PUT", "/api/chats/$chatId/pin", body) }
                updateChat(chatId) { it.copy(pinnedMessageId = messageId) }
            } catch (e: Exception) { notice = errorText(e) }
        }
    }

    /** Düzenleme/silme sonrası sunucudan gelen mesajı yerine koyar. */
    private fun applyServerMessage(j: JSONObject) {
        val raw = parseRaw(j)
        upsert(raw.chatId, toMsg(raw))
        val last = chatOf(raw.chatId)?.lastMessage
        if (last != null && last.id == raw.id) updateChat(raw.chatId) { it.copy(lastMessage = raw) }
    }

    fun retry(chatId: String, m: Msg) {
        val cid = m.clientId ?: return
        val t = m.text ?: return
        if (m.special) return
        upsert(chatId, m.copy(status = 0))
        scope.launch { doSend(chatId, cid, textBody(t, m.reply), "text") }
    }

    private suspend fun doSend(chatId: String, cid: String, body: JSONObject, kind: String, onceFile: String? = null) {
        val self = me ?: return
        val c = chatOf(chatId)
        val key = if (c != null) chatKey(c) else null
        if (key == null) { markFailed(chatId, cid); return }
        try {
            val enc = withContext(Dispatchers.Default) { Crypto.encryptMessage(key, chatId, self.id, body.toString()) }
            val req = JSONObject().put("clientId", cid).put("iv", enc.iv).put("ct", enc.ct).put("kind", kind)
            if (onceFile != null) req.put("once", onceFile)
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

    fun sendFile(chatId: String, uri: Uri, dur: Int = 0, nameOverride: String? = null, mimeOverride: String? = null, once: Boolean = false, queued: Boolean = false) {
        val self = me ?: return
        scope.launch {
            // toplu gönderimde dosyalar sırayla işlenir, bellek taşmasın
            if (queued) fileQueue.lock()
            try {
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
            if (nameOverride != null) name = nameOverride
            val mime = mimeOverride ?: cr.getType(uri) ?: "application/octet-stream"
            val c = chatOf(chatId)
            val key = if (c != null) chatKey(c) else null
            if (key == null) { notice = "Bu sohbetin anahtarı bulunamadı."; return@launch }
            val cid = UUID.randomUUID().toString()
            try {
                val bytes = withContext(io) { cr.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0) }
                if (uri.scheme == "file") uri.path?.let { File(it).delete() }
                if (bytes.isEmpty()) { notice = "Dosya okunamadı."; return@launch }
                if (bytes.size > MAX_FILE_BYTES) { notice = "Dosya çok büyük (en fazla 25 MB)."; return@launch }
                val placeholder = FileInfo("", name, mime, bytes.size.toLong(), "", dur)
                Sounds.sent()
                upsert(chatId, Msg(cid, 0, chatId, self.id, System.currentTimeMillis(), null, placeholder, 0, clientId = cid, once = once))
                val blob = withContext(Dispatchers.Default) { Crypto.encryptFile(key, chatId, bytes) }
                val sha = Crypto.sha512Hex(blob)
                val up = withContext(io) {
                    Api.request("POST", "/api/chats/$chatId/files", bytes = blob, headers = mapOf("x-sha512" to sha))
                }
                val fileId = JSONObject(up.text).getString("fileId")
                val meta = JSONObject().put("t", "file").put("id", fileId).put("name", name)
                    .put("mime", mime).put("size", bytes.size.toLong()).put("sha", sha)
                if (dur > 0) meta.put("dur", dur)
                if (once) meta.put("once", true)
                doSend(chatId, cid, meta, "file", if (once) fileId else null)
            } catch (e: Exception) {
                messages[chatId]?.find { it.clientId == cid }?.let { upsert(chatId, it.copy(status = 2)) }
                notice = errorText(e)
            }
            } finally {
                if (queued) fileQueue.unlock()
            }
        }
    }

    private val fileQueue = Mutex()

    /** Mesajı seçilen tüm sohbetlere iletir. */
    fun forwardMany(fromChat: String, m: Msg, targets: List<String>) {
        scope.launch {
            val file = m.file
            if (file != null) {
                // dosya bir kez indirilsin, sonra herkese aynı kopyadan gitsin
                try { fetchFile(fromChat, file) } catch (e: Exception) { notice = errorText(e); return@launch }
            }
            for (t in targets) forward(fromChat, m, t)
        }
    }

    /** Başka uygulamadan paylaşılanı seçilen tüm sohbetlere yollar. */
    fun shareTo(targets: List<String>) {
        val uris = shareUris
        val text = shareText
        clearShare()
        for (t in targets) {
            for (u in uris) sendFile(t, u, queued = true)
            if (!text.isNullOrBlank()) sendText(t, text)
        }
        if (targets.size == 1) pendingOpen = targets[0] else notice = "${targets.size} sohbete gönderiliyor."
    }

    /** Dosyayı indirir, SHA-512'yi doğrular, çözer ve önbelleğe yazar. */
    suspend fun fetchFile(chatId: String, f: FileInfo): File {
        val c = chatOf(chatId) ?: throw IllegalStateException("Sohbet bulunamadı")
        val key = chatKey(c) ?: throw IllegalStateException("Sohbet anahtarı yok")
        val out = Media.target(app, chatId, f)
        if (out.exists() && out.length() == f.size) return out
        return withContext(io) {
            val blob = Api.request("GET", "/api/files/${f.id}").bytes
            if (Crypto.sha512Hex(blob) != f.sha) throw IllegalStateException("Dosya özeti (SHA-512) uyuşmuyor, dosya bozulmuş.")
            val plain = Crypto.decryptFile(key, chatId, blob)
            // yarım dosya kalmasın: önce geçici dosyaya yazılır
            val part = File(out.parentFile, out.name + ".part")
            part.writeBytes(plain)
            if (!part.renameTo(out)) { part.copyTo(out, overwrite = true); part.delete() }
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

    /** Arama sinyali (WebRTC sinyalleşmesi). */
    fun sendCall(chatId: String, callId: String, kind: String, video: Boolean, data: String?) {
        val o = JSONObject().put("type", "call").put("chatId", chatId).put("callId", callId)
            .put("kind", kind).put("video", video)
        if (data != null) o.put("data", data)
        socket?.send(o.toString())
    }

    fun sendGroupCall(chatId: String, callId: String, kind: String, to: String?, video: Boolean, data: String?) {
        val o = JSONObject().put("type", "gcall").put("chatId", chatId).put("callId", callId)
            .put("kind", kind).put("video", video)
        if (to != null) o.put("to", to)
        if (data != null) o.put("data", data)
        socket?.send(o.toString())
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
            out.add(UserLite(u.getString("id"), Names.show(u.getString("id"), u.optString("name", "?")), u.optString("about", ""), u.getString("publicKey"), u.optDouble("avatarV", 0.0).toLong()))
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
                scope.launch { CallManager.onReconnect() }
                backoff = 1000L
                scope.launch {
                    refreshChats()
                    openChatId?.let { loadMessages(it) }
                }
            }
            "auth_error" -> logout("Oturum süresi doldu, tekrar giriş yap.")
            "message" -> onIncoming(parseRaw(j.getJSONObject("message")))
            "reaction" -> {
                val mid = j.optInt("messageId"); val uid = j.optString("userId")
                val rest = (reactions[mid] ?: emptyList()).filter { it.first != uid }
                val now = if (j.isNull("emoji")) rest else rest + (uid to j.optString("emoji"))
                if (now.isEmpty()) reactions.remove(mid) else reactions[mid] = now
            }
            "broadcast" -> {
                val t = j.optString("text")
                broadcasts.add(0, Broadcast(j.optString("id"), t, j.optDouble("createdAt", 0.0).toLong()))
                notice = "VatsaBun duyurusu: " + t
            }
            "poll_vote" -> {
                val mid = j.optInt("messageId"); val uid = j.optString("userId")
                val a = j.optJSONArray("options")
                val opts = if (a == null) emptyList() else (0 until a.length()).map { a.getInt(it) }
                val rest = (votes[mid] ?: emptyList()).filter { it.first != uid }
                val now = if (opts.isEmpty()) rest else rest + (uid to opts)
                if (now.isEmpty()) votes.remove(mid) else votes[mid] = now
            }
            "chat_ttl" -> updateChat(j.optString("chatId")) { it.copy(ttl = j.optInt("ttl")) }
            "messages_expired" -> {
                val cid = j.optString("chatId")
                val a = j.optJSONArray("ids")
                val ids = if (a == null) emptySet() else (0 until a.length()).map { a.getInt(it) }.toSet()
                messages[cid] = (messages[cid] ?: emptyList()).filter { it.id !in ids }
                scope.launch { refreshChats() }
            }
            "channel_post", "channel_post_deleted", "channel_deleted" -> scope.launch { Channels.onEvent(j) }
            "banned" -> logout("Hesabın resmi hesap tarafından banlandı.")
            "message_edit", "message_delete", "message_opened" -> scope.launch {
                val raw = parseRaw(j.getJSONObject("message"))
                if (chatOf(raw.chatId) != null) applyServerMessage(j.getJSONObject("message"))
            }
            "pin" -> {
                val cid = j.optString("chatId")
                val mid = if (j.isNull("messageId")) null else j.optInt("messageId")
                updateChat(cid) { it.copy(pinnedMessageId = mid) }
            }
            "chat_updated", "profile_updated" -> scope.launch { refreshChats(); if (j.optString("type") == "profile_updated") Extra.refreshStatuses() }
            "chat_removed" -> dropChat(j.optString("chatId"))
            "read" -> {
                val cid = j.optString("chatId")
                val uid = j.optString("userId")
                val upTo = j.optInt("upTo")
                updateChat(cid) { ch -> ch.copy(members = ch.members.map { if (it.id == uid) it.copy(lastReadId = maxOf(it.lastReadId, upTo)) else it }) }
            }
            "call" -> scope.launch { CallManager.onSignal(j) }
            "gcall" -> scope.launch { CallManager.onGroupSignal(j) }
            "status_updated" -> scope.launch { Extra.refreshStatuses() }
            "community_updated", "community_request" -> scope.launch { Extra.refreshCommunities() }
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
            if (!mine && open) Sounds.received()
            if (!mine && !appForeground) {
                val file = m.file
                val body = when {
                    m.undecryptable -> "Yeni şifreli mesaj"
                    file != null -> fileLabel(file)
                    else -> m.text ?: ""
                }
                val who = if (c.isGroup) senderName(c, raw.senderId) + ": " else ""
                Notifier.message(app, raw.chatId, title(c), who + body)
            }
        }
    }
}

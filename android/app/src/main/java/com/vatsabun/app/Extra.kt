package com.vatsabun.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

data class StatusItem(
    val id: String, val kind: String, val text: String, val bg: String, val caption: String,
    val createdAt: Long, val viewed: Boolean, val views: Int,
)

data class StatusGroup(val userId: String, val name: String, val items: List<StatusItem>)

data class CGroup(val chatId: String, val name: String, val avatarV: Long, val joined: Boolean, val requested: Boolean, val members: Int)

data class Community(
    val id: String, val name: String, val description: String, val announceChatId: String,
    val role: String?, val members: Int, val groups: List<CGroup>,
)

data class JoinReq(val communityId: String, val chatId: String, val chatName: String, val userId: String, val name: String, val publicKey: String)

/** v2.1: fotoğraflar, gizlilik, durumlar, topluluklar, iki/üç adımlı doğrulama. */
object Extra {
    var statusMine by mutableStateOf<StatusGroup?>(null)
    var statusOthers by mutableStateOf<List<StatusGroup>>(emptyList())
    var communities by mutableStateOf<List<Community>>(emptyList())
    var requests by mutableStateOf<List<JoinReq>>(emptyList())

    private val io = Dispatchers.IO

    // ---------- adresler ----------
    private fun base() = Api.baseUrl.trimEnd('/')
    fun userPhoto(id: String, v: Long): String? = if (v > 0) "${base()}/api/avatars/user/$id?v=$v" else null
    fun chatPhoto(id: String, v: Long): String? = if (v > 0) "${base()}/api/avatars/chat/$id?v=$v" else null
    fun statusMedia(id: String): String = "${base()}/api/statuses/$id/media"

    /** Sohbet listesi / başlık için görsel: grupta grup fotoğrafı, birebirde karşı kişinin fotoğrafı. */
    fun photoOf(c: Chat): String? =
        if (c.isGroup) chatPhoto(c.id, c.avatarV) else Repo.otherMember(c)?.let { userPhoto(it.id, it.avatarV) }

    fun refreshAll() {
        Repo.scope.launch { try { refreshStatuses() } catch (_: Exception) { } }
        Repo.scope.launch { try { refreshCommunities() } catch (_: Exception) { } }
    }

    // ---------- resim hazırlama ----------
    /** Seçilen resmi küçültüp JPEG'e çevirir (EXIF yönü uygulanır). */
    suspend fun prepareImage(uri: Uri, maxDim: Int, quality: Int): ByteArray = withContext(Dispatchers.Default) {
        val cr = Repo.app.contentResolver
        var bmp: Bitmap? = null
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                bmp = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(cr, uri)) { dec, info, _ ->
                    dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width; val h = info.size.height
                    val s = maxOf(w, h).toFloat() / maxDim
                    if (s > 1f) dec.setTargetSize((w / s).toInt().coerceAtLeast(1), (h / s).toInt().coerceAtLeast(1))
                }
            } catch (_: Exception) { bmp = null }
        }
        if (bmp == null) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / sample > maxDim * 2) sample *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: throw IllegalStateException("Resim okunamadı")
            val s = maxOf(raw.width, raw.height).toFloat() / maxDim
            bmp = if (s > 1f) Bitmap.createScaledBitmap(raw, (raw.width / s).toInt().coerceAtLeast(1), (raw.height / s).toInt().coerceAtLeast(1), true) else raw
        }
        val out = ByteArrayOutputStream()
        bmp!!.compress(Bitmap.CompressFormat.JPEG, quality, out)
        out.toByteArray()
    }

    // ---------- profil / grup fotoğrafı ----------
    suspend fun setMyPhoto(jpeg: ByteArray) {
        val r = withContext(io) { Api.request("PUT", "/api/me/avatar", bytes = jpeg) }
        val v = JSONObject(r.text).optDouble("avatarV", 0.0).toLong()
        Repo.patchMe { it.copy(avatarV = v) }
    }

    suspend fun removeMyPhoto() {
        withContext(io) { Api.request("DELETE", "/api/me/avatar") }
        Repo.patchMe { it.copy(avatarV = 0) }
    }

    suspend fun setGroupPhoto(chatId: String, jpeg: ByteArray) {
        withContext(io) { Api.request("PUT", "/api/chats/$chatId/avatar", bytes = jpeg) }
        Repo.refreshChats()
    }

    suspend fun removeGroupPhoto(chatId: String) {
        withContext(io) { Api.request("DELETE", "/api/chats/$chatId/avatar") }
        Repo.refreshChats()
    }

    // ---------- gizlilik / güvenlik ----------
    class Privacy(val visibility: String, val allow: List<Pair<String, String>>)

    suspend fun loadPrivacy(): Privacy {
        val j = JSONObject(withContext(io) { Api.request("GET", "/api/me/privacy") }.text)
        val a = j.optJSONArray("allow") ?: JSONArray()
        val list = ArrayList<Pair<String, String>>()
        for (i in 0 until a.length()) list.add(a.getJSONObject(i).let { it.getString("id") to it.optString("name", "?") })
        return Privacy(j.optString("visibility", "everyone"), list)
    }

    suspend fun savePrivacy(visibility: String, allow: List<String>) {
        val body = JSONObject().put("visibility", visibility).put("allow", JSONArray(allow))
        withContext(io) { Api.request("PUT", "/api/me/privacy", body) }
        Repo.patchMe { it.copy(visibility = visibility) }
    }

    suspend fun setTwoFactor(on: Boolean, password: String) {
        val me = Repo.me ?: return
        val secret = withContext(Dispatchers.Default) { Crypto.authSecret(me.email, password) }
        withContext(io) { Api.request("PUT", "/api/me/security", JSONObject().put("twoFactor", on).put("password", secret)) }
        Repo.patchMe { it.copy(twoFactor = on) }
    }

    /** Ortak sohbeti olan kişiler ("kayıtlı kişilerim"). */
    fun contacts(): List<Member> {
        val me = Repo.me?.id
        return Repo.chats.flatMap { it.members }.filter { it.id != me }.distinctBy { it.id }.sortedBy { it.name.lowercase() }
    }

    // ---------- durumlar ----------
    suspend fun refreshStatuses() {
        val j = JSONObject(withContext(io) { Api.request("GET", "/api/statuses") }.text)
        fun group(o: JSONObject?): StatusGroup? {
            if (o == null) return null
            val arr = o.getJSONArray("items")
            val items = ArrayList<StatusItem>()
            for (i in 0 until arr.length()) {
                val s = arr.getJSONObject(i)
                items.add(
                    StatusItem(
                        s.getString("id"), s.optString("kind"), s.optString("text"), s.optString("bg"), s.optString("caption"),
                        s.optDouble("createdAt", 0.0).toLong(), s.optBoolean("viewed", false), s.optInt("views", 0),
                    )
                )
            }
            val uid = o.getString("userId")
            val shown = o.optString("name", "?").let { if (uid == Repo.me?.id) it else Names.show(uid, it) }
            return StatusGroup(uid, shown, items)
        }
        statusMine = group(j.optJSONObject("mine"))
        val oth = j.optJSONArray("others") ?: JSONArray()
        statusOthers = (0 until oth.length()).mapNotNull { group(oth.optJSONObject(it)) }
    }

    suspend fun postTextStatus(text: String, bg: String) {
        withContext(io) { Api.request("POST", "/api/statuses", JSONObject().put("text", text).put("bg", bg)) }
        refreshStatuses()
    }

    suspend fun postPhotoStatus(jpeg: ByteArray, caption: String) {
        withContext(io) {
            Api.request("POST", "/api/statuses/photo", bytes = jpeg, headers = mapOf("x-caption" to java.net.URLEncoder.encode(caption, "UTF-8").replace("+", "%20")))
        }
        refreshStatuses()
    }

    suspend fun deleteStatus(id: String) {
        withContext(io) { Api.request("DELETE", "/api/statuses/$id") }
        refreshStatuses()
    }

    suspend fun markViewed(id: String) {
        try { withContext(io) { Api.request("POST", "/api/statuses/$id/view") } } catch (_: Exception) { }
    }

    suspend fun statusViewers(id: String): List<Pair<String, Long>> {
        val a = JSONObject(withContext(io) { Api.request("GET", "/api/statuses/$id/views") }.text).getJSONArray("views")
        return (0 until a.length()).map { a.getJSONObject(it).let { o -> o.optString("name", "?") to o.optDouble("at", 0.0).toLong() } }
    }

    // ---------- topluluklar ----------
    suspend fun refreshCommunities() {
        val j = JSONObject(withContext(io) { Api.request("GET", "/api/communities") }.text)
        val arr = j.getJSONArray("communities")
        val out = ArrayList<Community>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val ga = c.optJSONArray("groups") ?: JSONArray()
            val groups = (0 until ga.length()).map {
                val g = ga.getJSONObject(it)
                CGroup(g.getString("chatId"), g.optString("name", "?"), g.optDouble("avatarV", 0.0).toLong(),
                    g.optBoolean("joined"), g.optBoolean("requested"), g.optInt("members"))
            }
            out.add(
                Community(
                    c.getString("id"), c.optString("name"), c.optString("description"), c.getString("announceChatId"),
                    if (c.isNull("role")) null else c.optString("role"), c.optInt("members"), groups,
                )
            )
        }
        communities = out
        val ra = JSONObject(withContext(io) { Api.request("GET", "/api/communities/requests") }.text).optJSONArray("requests") ?: JSONArray()
        requests = (0 until ra.length()).map {
            val r = ra.getJSONObject(it)
            JoinReq(r.getString("communityId"), r.getString("chatId"), r.optString("chatName", "?"), r.getString("userId"), r.optString("name", "?"), r.getString("publicKey"))
        }
    }

    /** Duyuru grubunu (şifreli) kurar, sonra topluluğu ona bağlar. */
    suspend fun createCommunity(name: String, description: String, users: List<UserLite>) {
        val chatId = Repo.createGroup("${name.trim()} - Duyurular", users)
        withContext(io) {
            Api.request("POST", "/api/communities", JSONObject().put("name", name.trim()).put("description", description.trim()).put("announceChatId", chatId))
        }
        refreshCommunities()
    }

    suspend fun editCommunity(id: String, name: String, description: String) {
        withContext(io) { Api.request("PUT", "/api/communities/$id", JSONObject().put("name", name.trim()).put("description", description.trim())) }
        refreshCommunities()
    }

    suspend fun deleteCommunity(id: String) {
        withContext(io) { Api.request("DELETE", "/api/communities/$id") }
        refreshCommunities()
    }

    suspend fun linkGroup(communityId: String, chatId: String) {
        withContext(io) { Api.request("POST", "/api/communities/$communityId/groups", JSONObject().put("chatId", chatId)) }
        refreshCommunities()
    }

    suspend fun unlinkGroup(communityId: String, chatId: String) {
        withContext(io) { Api.request("DELETE", "/api/communities/$communityId/groups/$chatId") }
        refreshCommunities()
    }

    suspend fun requestJoin(communityId: String, chatId: String) {
        withContext(io) { Api.request("POST", "/api/communities/$communityId/groups/$chatId/request") }
        refreshCommunities()
    }

    /** Yönetici onayı: grup anahtarını isteyene sarıp üye olarak ekler. */
    suspend fun approve(r: JoinReq) {
        Repo.addMember(r.chatId, UserLite(r.userId, r.name, "", r.publicKey))
        refreshCommunities()
    }

    suspend fun reject(r: JoinReq) {
        withContext(io) { Api.request("DELETE", "/api/communities/${r.communityId}/groups/${r.chatId}/request/${r.userId}") }
        refreshCommunities()
    }
}

package com.vatsabun.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Kişilerin bu telefonda görünen adları. Öncelik: kendi verdiğim isim, sonra rehberdeki ad,
 * yoksa profil adı. İsimler yalnız bu cihazda saklanır, karşı tarafa hiç gönderilmez.
 */
object Names {
    private val alias = HashMap<String, String>()
    private val contact = HashMap<String, String>()

    fun load() {
        read("names_alias", alias)
        read("names_contact", contact)
    }

    private fun read(key: String, into: HashMap<String, String>) {
        into.clear()
        try {
            val j = JSONObject(Store.text(key))
            val ids = j.keys()
            while (ids.hasNext()) { val id = ids.next(); into[id] = j.getString(id) }
        } catch (_: Exception) { }
    }

    private fun write(key: String, map: HashMap<String, String>) {
        val j = JSONObject()
        for ((k, v) in map) j.put(k, v)
        Store.setText(key, j.toString())
    }

    fun show(id: String, profile: String): String = alias[id] ?: contact[id] ?: profile

    fun aliasOf(id: String): String = alias[id] ?: ""

    fun setAlias(id: String, name: String) {
        val n = name.trim().take(40)
        if (n.isEmpty()) alias.remove(id) else alias[id] = n
        write("names_alias", alias)
        Repo.applyNames()
    }

    fun permitted(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    val enabled: Boolean get() = Store.text("contacts_on") == "1"

    fun disable() {
        Store.setText("contacts_on", "0")
        contact.clear()
        write("names_contact", contact)
        Repo.applyNames()
    }

    /** Uygulama açılışında: açıksa ve son eşleştirme 12 saatten eskiyse yeniler. */
    suspend fun autoSync(ctx: Context) {
        val last = Store.text("contacts_at").toLongOrNull() ?: 0L
        if (!enabled || !permitted(ctx) || System.currentTimeMillis() - last < 12 * 3600_000L) return
        try { sync(ctx) } catch (_: Exception) { }
    }

    /** Rehberi okur, numara/e-posta özetlerini sunucuya sorar. Eşleşen kişi sayısını döner. */
    suspend fun sync(ctx: Context): Int {
        val book = withContext(Dispatchers.IO) { readBook(ctx) }
        val found = HashMap<String, String>()
        for (part in book.keys.toList().chunked(2500)) {
            val res = withContext(Dispatchers.IO) {
                Api.request("POST", "/api/contacts/match", JSONObject().put("hashes", JSONArray(part)))
            }
            val a = JSONObject(res.text).getJSONArray("matches")
            for (i in 0 until a.length()) {
                val m = a.getJSONObject(i)
                val name = book[m.getString("hash")] ?: continue
                found[m.getString("userId")] = name
            }
        }
        contact.clear()
        contact.putAll(found)
        write("names_contact", contact)
        Store.setText("contacts_on", "1")
        Store.setText("contacts_at", System.currentTimeMillis().toString())
        Repo.applyNames()
        return found.size
    }

    /** Özet -> rehberdeki ad. En fazla 7500 kayıt. */
    private fun readBook(ctx: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        fun scan(uri: Uri, key: (String) -> String?) {
            // "display_name" kişinin adı, "data1" numara ya da e-posta sütunudur
            ctx.contentResolver.query(uri, arrayOf("display_name", "data1"), null, null, null)?.use { c ->
                while (c.moveToNext() && out.size < 7500) {
                    val name = c.getString(0)?.trim().orEmpty()
                    val k = key(c.getString(1) ?: continue) ?: continue
                    if (name.isNotEmpty()) out.getOrPut(hash(k)) { name.take(40) }
                }
            }
        }
        scan(ContactsContract.CommonDataKinds.Phone.CONTENT_URI) { v ->
            val digits = v.filter { it in '0'..'9' }.takeLast(10)
            if (digits.length >= 7) "p:$digits" else null
        }
        scan(ContactsContract.CommonDataKinds.Email.CONTENT_URI) { v ->
            val mail = v.trim().lowercase(java.util.Locale.ROOT)
            if (mail.contains('@')) "e:$mail" else null
        }
        return out
    }

    private fun hash(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

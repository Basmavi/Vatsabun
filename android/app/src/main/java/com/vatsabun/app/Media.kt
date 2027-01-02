package com.vatsabun.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/**
 * Sohbette bakılan dosyaların yeri (WhatsApp düzeni):
 * Android/media/com.vatsabun.app/VatsaBun/<hesap>/Media/<tür>/  (kendi gönderdiklerim: Sent alt klasörü)
 *
 * Tek seferlik fotoğraflar buraya hiç yazılmaz. Kilitli sohbetlerin ve kaybolan mesajların
 * dosyaları uygulamanın gizli önbelleğinde kalır. Herkesten silinen mesajın dosyası silinir.
 */
object Media {
    private fun root(ctx: Context): File? =
        ctx.externalMediaDirs.filterNotNull().firstOrNull()?.let { File(it, "VatsaBun") }

    /** Yalnız uygulamanın görebildiği yer. */
    private fun hidden(ctx: Context, name: String, id: String): File =
        File(File(ctx.cacheDir, "dl").apply { mkdirs() }, MediaPaths.fileName(name, id))

    private fun accountDir(ctx: Context): File? {
        val me = Repo.me ?: return null
        val root = root(ctx) ?: return null
        return MediaPaths.accountDir(root, me.email, me.id)
    }

    private fun key(): String? = Repo.me?.let { "media_" + it.id }

    // dizin bellekte tutulur: her resim balonunda yeniden çözümlenmesin
    private var cachedKey = ""
    private var cached = JSONObject()

    private fun index(key: String): JSONObject {
        if (key != cachedKey) {
            cached = try { JSONObject(Store.text(key)) } catch (_: Exception) { JSONObject() }
            cachedKey = key
        }
        return cached
    }

    /** Dosyanın yazılacağı yer. Klasör kullanılamıyorsa gizli önbellek döner. */
    fun target(ctx: Context, chatId: String, f: FileInfo): File {
        val cache = hidden(ctx, f.name, f.id)
        val msg = Repo.messages[chatId]?.find { it.file?.id == f.id } ?: return cache
        if (msg.once || msg.expiresAt > 0 || msg.id <= 0 || ChatLock.isLocked(chatId)) return cache
        val account = accountDir(ctx) ?: return cache
        var dir = File(File(account, "Media"), MediaPaths.folder(f.name, f.mime, f.dur, Repo.VIDEO_NOTE))
        if (msg.senderId == Repo.me?.id) dir = File(dir, "Sent")
        if (!dir.isDirectory && !dir.mkdirs()) return cache
        // galeride kendiliğinden görünmesin
        try { File(account, ".nomedia").createNewFile() } catch (_: Exception) { }
        val out = File(dir, MediaPaths.fileName(f.name, f.id))
        val k = key() ?: return cache
        val all = index(k)
        val path = out.relativeTo(account).path
        if (all.optJSONObject(msg.id.toString())?.optString("p") != path) {
            all.put(msg.id.toString(), JSONObject().put("c", chatId).put("p", path))
            Store.setText(k, all.toString())
        }
        return out
    }

    /** Herkesten silinen mesajın klasördeki kopyasını kaldırır. */
    fun forget(messageId: Int) {
        val k = key() ?: return
        val all = index(k)
        val e = all.optJSONObject(messageId.toString()) ?: return
        accountDir(Repo.app)?.let { File(it, e.optString("p")).delete() }
        all.remove(messageId.toString())
        Store.setText(k, all.toString())
    }

    /** Sohbet kilitlenince klasördeki dosyaları gizli önbelleğe taşınır. */
    fun hideChat(chatId: String) {
        val k = key() ?: return
        val account = accountDir(Repo.app) ?: return
        val all = index(k)
        val move = ArrayList<File>()
        for (id in all.keys().asSequence().toList()) {
            val e = all.optJSONObject(id) ?: continue
            if (e.optString("c") != chatId) continue
            move.add(File(account, e.optString("p")))
            all.remove(id)
        }
        if (move.isEmpty()) return
        Store.setText(k, all.toString())
        val to = File(Repo.app.cacheDir, "dl").apply { mkdirs() }
        // büyük dosyalar arayüzü dondurmasın
        thread {
            for (file in move) {
                try {
                    if (file.isFile) { file.copyTo(File(to, file.name), overwrite = true); file.delete() }
                } catch (_: Exception) { }
            }
        }
    }

    /** Hesap tamamen silinince klasörü de silinir. Çıkış yapmak silmez. */
    fun wipeAccount(ctx: Context) {
        accountDir(ctx)?.deleteRecursively()
        key()?.let { Store.setText(it, "") }
        cachedKey = ""
    }
}

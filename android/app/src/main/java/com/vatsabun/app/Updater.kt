package com.vatsabun.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * GitHub Releases üzerinden yeni sürüm denetimi ve uygulama içinden güncelleme.
 * Depo adı derlemede verilir (GITHUB_REPO). Yalnız VatsaBun'un kendi paketi kurulur.
 */
object Updater {
    /** Yeni sürümün sayfası; null ise güncel. */
    var url by mutableStateOf<String?>(null)
    var latest by mutableStateOf("")
    var checking by mutableStateOf(false)
    /** İndirme yüzdesi; null: indirme yok. */
    var progress by mutableStateOf<Int?>(null)
    var installing by mutableStateOf(false)
    private var apk: String? = null
    private var lastCheck = 0L

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    /** @return true: yeni sürüm var, false: güncel, null: denetlenemedi */
    suspend fun check(force: Boolean = false): Boolean? {
        val repo = BuildConfig.GITHUB_REPO
        if (repo.isBlank() || !repo.contains('/')) return null
        if (!force && System.currentTimeMillis() - lastCheck < 3_600_000L) return url != null
        checking = true
        return try {
            val body = withContext(Dispatchers.IO) {
                val req = Request.Builder().url("https://api.github.com/repos/$repo/releases/latest")
                    .header("Accept", "application/vnd.github+json").build()
                client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) null else r.body?.string()
                }
            } ?: return null
            lastCheck = System.currentTimeMillis()
            val j = JSONObject(body)
            val tag = j.optString("tag_name")
            val n = tag.trimStart('v', 'V').toIntOrNull() ?: return null
            if (n > BuildConfig.BUILD_NUMBER) {
                latest = tag
                url = j.optString("html_url").ifBlank { "https://github.com/$repo/releases/latest" }
                apk = null
                val assets = j.optJSONArray("assets")
                for (i in 0 until (assets?.length() ?: 0)) {
                    val link = assets!!.getJSONObject(i).optString("browser_download_url")
                    // yalnız bu deponun sürüm dosyaları kabul edilir
                    if (link.endsWith(".apk", true) && link.startsWith("https://github.com/$repo/releases/download/", true)) apk = link
                }
                true
            } else { url = null; apk = null; false }
        } catch (e: Exception) {
            null
        } finally {
            checking = false
        }
    }

    /** Şeritte ve düğmede gösterilen yazı. */
    fun label(): String {
        val p = progress
        return when {
            installing -> "Güncelleme kuruluyor…"
            p != null -> "İndiriliyor… %$p"
            else -> "Yeni sürüm var ($latest). Güncellemek için dokun."
        }
    }

    fun install(context: Context) {
        val ctx = context.applicationContext
        if (progress != null || installing) return
        val link = apk
        if (link == null) {
            Repo.notice = "Sürümde APK dosyası henüz yok, biraz sonra tekrar dene."
            lastCheck = 0L
            Repo.scope.launch { check(force = true) }
            return
        }
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            Repo.notice = "Açılan ekranda VatsaBun'a izin ver, sonra güncellemeye tekrar dokun."
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: Exception) { }
            return
        }
        progress = 0
        Repo.scope.launch {
            try {
                val file = download(ctx, link)
                progress = null
                installing = true
                withContext(Dispatchers.IO) { commit(ctx, file) }
            } catch (e: Exception) {
                installing = false
                Repo.notice = "Güncellenemedi: ${e.message ?: "bağlantı hatası"}"
            } finally {
                progress = null
            }
        }
    }

    fun folder(ctx: Context) = File(ctx.cacheDir, "update")

    private suspend fun download(ctx: Context, link: String): File = withContext(Dispatchers.IO) {
        val dir = folder(ctx).apply { mkdirs() }
        val file = File(dir, "VatsaBun.apk")
        client.newCall(Request.Builder().url(link).build()).execute().use { r ->
            val body = r.body
            if (!r.isSuccessful || body == null) error("indirme hatası ${r.code}")
            val total = body.contentLength()
            var done = 0L
            var shown = 0
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                        if (pct != shown) { shown = pct; progress = pct }
                    }
                }
            }
            if (total > 0 && done != total) error("indirme yarım kaldı")
        }
        val info: PackageInfo = ctx.packageManager.getPackageArchiveInfo(file.path, 0) ?: error("dosya bozuk")
        if (info.packageName != ctx.packageName) error("bu dosya VatsaBun değil")
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        if (code <= BuildConfig.VERSION_CODE) error("inen sürüm daha yeni değil")
        file
    }

    /** Kurulumu kendi oturumumuzla yaparız; yükleyen uygulama olarak VatsaBun görünür. İmzayı Android denetler. */
    private fun commit(ctx: Context, file: File) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        params.setAppLabel("VatsaBun")
        params.setSize(file.length())
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val done = PendingIntent.getBroadcast(
                    ctx, id, Intent(ctx, InstallReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                )
                session.commit(done.intentSender)
            }
        } catch (e: Exception) {
            try { installer.abandonSession(id) } catch (_: Exception) { }
            throw e
        }
    }
}

/** Kurulum oturumunun sonucu. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                Updater.installing = false
                if (Repo.appForeground) {
                    try { context.startActivity(confirm) } catch (_: Exception) { Repo.notice = "Kurulum ekranı açılamadı." }
                } else {
                    Notifier.update(context, "VatsaBun güncellemesi hazır", "Kurmak için dokun", confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.installing = false
            else -> {
                Updater.installing = false
                Repo.notice = "Güncelleme kurulmadı. " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "")
            }
        }
    }
}

/** Güncelleme bittikten sonra bağlantıyı yeniden başlatır ve haber verir. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Updater.folder(context).deleteRecursively()
        if (Repo.me != null && Store.background) ConnectionService.start(context)
        Notifier.update(context, "VatsaBun güncellendi", "Sürüm ${BuildConfig.VERSION_NAME}. Açmak için dokun.",
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

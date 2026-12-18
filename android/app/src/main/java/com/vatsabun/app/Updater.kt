package com.vatsabun.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** GitHub Releases üzerinden yeni sürüm denetimi. Depo adı derlemede verilir (GITHUB_REPO). */
object Updater {
    /** Yeni sürümün sayfası; null ise güncel. */
    var url by mutableStateOf<String?>(null)
    var latest by mutableStateOf("")
    var checking by mutableStateOf(false)
    private var lastCheck = 0L

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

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
                true
            } else { url = null; false }
        } catch (e: Exception) {
            null
        } finally {
            checking = false
        }
    }
}

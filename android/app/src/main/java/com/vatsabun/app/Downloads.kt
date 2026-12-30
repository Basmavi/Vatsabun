package com.vatsabun.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Android 10+: dosyayı izin istemeden İndirilenler/VatsaBun klasörüne yazar. */
private fun toDownloads(ctx: Context, file: File, name: String, mime: String) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
    val resolver = ctx.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name.replace('/', '_'))
        put(MediaStore.MediaColumns.MIME_TYPE, mime.ifBlank { "application/octet-stream" })
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/VatsaBun")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("kayıt açılamadı")
    try {
        resolver.openOutputStream(uri).use { out -> file.inputStream().use { it.copyTo(out ?: error("yazılamadı")) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    }
}

/** "İndir" işlemi: (dosya, ad, tür). Android 8-9'da kaydedilecek yer sorulur. */
@Composable
fun rememberDownloader(): (File, String, String) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<File?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val f = pending
        pending = null
        if (uri != null && f != null) Repo.scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri).use { out -> f.inputStream().use { it.copyTo(out ?: error("yazılamadı")) } }
                }
                Repo.notice = "İndirildi."
            } catch (e: Exception) { Repo.notice = errorText(e) }
        }
    }
    return { file, name, mime ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Repo.scope.launch {
            try {
                withContext(Dispatchers.IO) { toDownloads(ctx.applicationContext, file, name, mime) }
                Repo.notice = "İndirildi: İndirilenler/VatsaBun"
            } catch (e: Exception) { Repo.notice = errorText(e) }
        } else {
            pending = file
            pick.launch(name)
        }
    }
}

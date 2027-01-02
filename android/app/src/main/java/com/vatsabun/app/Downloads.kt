package com.vatsabun.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Telefonun kök dizinindeki VatsaBun klasörüne yazılabiliyor mu (Android 11+, "Tüm dosyalara erişim"). */
private fun rootAllowed(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()

private fun openAccessSettings(ctx: Context, launch: (Intent) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    Toast.makeText(ctx, "VatsaBun klasörü için izni aç, sonra geri dön.", Toast.LENGTH_LONG).show()
    try {
        launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + ctx.packageName)))
    } catch (_: Exception) {
        launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}

/** Kök dizindeki VatsaBun klasörü (İndirilenler klasörünün yanında). */
private fun toRoot(ctx: Context, file: File, name: String) {
    val dir = File(Environment.getExternalStorageDirectory(), "VatsaBun")
    if (!dir.isDirectory && !dir.mkdirs()) error("VatsaBun klasörü açılamadı")
    val out = MediaPaths.unique(dir, name)
    file.inputStream().use { input -> out.outputStream().use { input.copyTo(it) } }
    MediaScannerConnection.scanFile(ctx, arrayOf(out.path), null, null)
}

/** İzin yoksa (Android 10+): İndirilenler/VatsaBun klasörüne yazar. */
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

private fun save(ctx: Context, file: File, name: String, mime: String) {
    Repo.scope.launch {
        try {
            val where = withContext(Dispatchers.IO) {
                if (rootAllowed()) { toRoot(ctx, file, name); "VatsaBun" }
                else { toDownloads(ctx, file, name, mime); "İndirilenler/VatsaBun" }
            }
            Repo.notice = "İndirildi: $where"
        } catch (e: Exception) { Repo.notice = errorText(e) }
    }
}

/** "İndir" işlemi: (dosya, ad, tür). Android 8-9'da kaydedilecek yer sorulur. */
@Composable
fun rememberDownloader(): (File, String, String) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<File?>(null) }
    var waiting by remember { mutableStateOf<Triple<File, String, String>?>(null) }
    val access = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // ayarlardan dönüldü: izin verildiyse köke, verilmediyse İndirilenler'e
        val w = waiting
        waiting = null
        if (w != null) save(ctx.applicationContext, w.first, w.second, w.third)
    }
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !rootAllowed() && Store.text("root_asked") != "1") {
            // izin yalnız ilk indirmede sorulur; sonrası Ayarlar > Veri sayfasından
            Store.setText("root_asked", "1")
            waiting = Triple(file, name, mime)
            openAccessSettings(ctx) { access.launch(it) }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            save(ctx.applicationContext, file, name, mime)
        } else {
            pending = file
            pick.launch(name)
        }
    }
}

/** Ayarlar > Veri: dosyaların nerede durduğu ve kök klasör izni. */
@Composable
fun StorageSection() {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(rootAllowed()) }
    val access = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { allowed = rootAllowed() }
    SectionTitle("DEPOLAMA")
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text("İndirilenler: " + if (allowed) "VatsaBun klasörü (kök dizin)" else "İndirilenler/VatsaBun", fontSize = 15.sp)
        Text(
            "Bakılan dosyalar: Android/media/com.vatsabun.app/VatsaBun, her hesap ayrı klasörde. " +
                "Çıkış yapınca silinmez; dosya yöneticisiyle görülebilir.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!allowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Button(onClick = { openAccessSettings(ctx) { access.launch(it) } }) { Text("Kök klasöre izin ver") }
        }
    }
}

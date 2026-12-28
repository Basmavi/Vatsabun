package com.vatsabun.app

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Gelen aramanın kendiliğinden ekrana gelmesi için gereken izinler. */
object CallPerms {
    class Item(val title: String, val desc: String, val granted: Boolean?, val open: () -> Unit)

    private fun start(ctx: Context, vararg intents: Intent) {
        for (i in intents) {
            try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) { }
        }
        Repo.notice = "Ayar ekranı açılamadı; telefon ayarlarından VatsaBun izinlerine bak."
    }

    private val isXiaomi get() = listOf("xiaomi", "redmi", "poco").any {
        Build.MANUFACTURER.equals(it, true) || Build.BRAND.equals(it, true)
    }

    /** granted == null: Android bu iznin durumunu söylemiyor. */
    fun items(ctx: Context): List<Item> {
        val own = Uri.parse("package:${ctx.packageName}")
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)
        val list = ArrayList<Item>()
        list.add(Item("Bildirimler", "Arama ve mesaj bildirimi için şart.", NotificationManagerCompat.from(ctx).areNotificationsEnabled()) {
            start(ctx, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName), details)
        })
        if (Build.VERSION.SDK_INT >= 34) {
            val ok = ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
            list.add(Item("Tam ekran bildirim", "Ekran kapalıyken arama ekranı kendiliğinden açılır.", ok) {
                start(ctx, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, own), details)
            })
        }
        list.add(Item("Diğer uygulamaların üzerinde göster", "Telefonu kullanırken de arama ekranı doğrudan gelir.", Settings.canDrawOverlays(ctx)) {
            start(ctx, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, own), details)
        })
        if (isXiaomi) {
            list.add(Item("Xiaomi / POCO izinleri", "\"Kilit ekranında göster\" ve \"arka planda açılır pencere\" izinlerini aç. Otomatik başlatmayı da aç.", null) {
                start(
                    ctx,
                    Intent("miui.intent.action.APP_PERM_EDITOR")
                        .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                        .putExtra("extra_pkgname", ctx.packageName),
                    details,
                )
            })
        }
        return list
    }

    fun missing(ctx: Context) = items(ctx).any { it.granted == false }
}

@Composable
fun CallPermRows() {
    val ctx = LocalContext.current
    // ayar ekranından dönünce pencere yeniden odaklanır ve durumlar tazelenir
    val focused = LocalWindowInfo.current.isWindowFocused
    val items = remember(focused) { CallPerms.items(ctx) }
    for (p in items) {
        Row(Modifier.fillMaxWidth().clickable { p.open() }.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.title, fontSize = 15.sp)
                Text(p.desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                when (p.granted) { true -> "Açık"; false -> "İzin ver"; else -> "Aç" },
                color = if (p.granted == true) Color(0xFF1FA855) else BrandOrange, fontSize = 13.sp,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun Choice(title: String, o: Opt, labels: List<String>) {
    Column(Modifier.fillMaxWidth().padding(16.dp, 6.dp)) {
        Text(title, fontSize = 15.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.forEachIndexed { i, l ->
                FilterChip(selected = CallPrefs[o] == i, onClick = { CallPrefs[o] = i }, label = { Text(l) })
            }
        }
    }
}

@Composable
private fun Toggle(title: String, o: Opt, desc: String = "") {
    Row(Modifier.fillMaxWidth().clickable { CallPrefs[o] = if (CallPrefs.on(o)) 0 else 1 }.padding(16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (desc.isNotEmpty()) Text(desc, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = CallPrefs.on(o), onCheckedChange = { CallPrefs[o] = if (it) 1 else 0 })
    }
}

/** Arama ekranının küçük bir örneği: ayarlar anında burada görünür. */
@Composable
private fun CallPreview() {
    Box(Modifier.fillMaxWidth().padding(16.dp).height(330.dp).clip(RoundedCornerShape(20.dp))) {
        CallBackground(Modifier.matchParentSize())
        Column(Modifier.matchParentSize().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(10.dp))
            if (callAvatarSize() > 0.dp) {
                Avatar(Repo.me?.name ?: "VatsaBun", callAvatarSize())
                Spacer(Modifier.height(10.dp))
            }
            Text("Örnek arama", color = Color.White, fontSize = callNameSize())
            Text(if (CallPrefs.on(Opt.TIMER)) "00:42" else "Sesli arama", color = Color(0xCCFFFFFF), fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                RoundBtn(G.MIC, "Ses") { }
                RoundBtn(G.SPEAKER, "Hoparlör") { }
                RoundBtn(G.PHONE_OFF, "Kapat", bg = Color(0xFFD93025)) { }
            }
        }
    }
}

private fun ringtoneName(ctx: Context): String {
    val saved = CallPrefs.ringtone ?: return "Telefonun zil sesi"
    if (saved == "silent") return "Sessiz"
    return try { RingtoneManager.getRingtone(ctx, Uri.parse(saved))?.getTitle(ctx) ?: "Seçili ses" } catch (_: Exception) { "Seçili ses" }
}

/** "Aramalar ve arama ekranı" sayfası. */
@Composable
fun CallSettings() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tone by remember { mutableStateOf(ringtoneName(ctx)) }
    val tonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            CallPrefs.ringtone = when {
                uri == null -> "silent"
                uri == Settings.System.DEFAULT_RINGTONE_URI -> null
                else -> uri.toString()
            }
            tone = ringtoneName(ctx)
        }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try {
                val bytes = Extra.prepareImage(uri, 1600, 82)
                withContext(Dispatchers.IO) { CallPrefs.backgroundFile(ctx).writeBytes(bytes) }
                CallPrefs.backgroundVersion.value = System.currentTimeMillis()
                CallPrefs[Opt.BG] = callGradients.size - 1
            } catch (e: Exception) { Repo.notice = errorText(e) }
        }
    }

    SectionTitle("ARAMA GELİNCE EKRAN AÇILSIN")
    Toggle("Tam ekran gelen arama", Opt.FULL_SCREEN, "Aşağıdaki izinler açık olmalı.")
    CallPermRows()

    SectionTitle("ARAMA EKRANI GÖRÜNÜMÜ")
    CallPreview()
    Choice("Arka plan", Opt.BG, callGradients.map { it.first })
    Button(onClick = { photoPicker.launch("image/*") }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Arka plan fotoğrafı seç") }
    Choice("Profil resmi", Opt.AVATAR, listOf("Gizle", "Küçük", "Orta", "Büyük"))
    Choice("İsim yazısı", Opt.NAME_SIZE, listOf("Normal", "Büyük"))
    Choice("Düğme boyutu", Opt.BTN_SIZE, listOf("Küçük", "Orta", "Büyük"))
    Choice("Düğme şekli", Opt.BTN_SHAPE, listOf("Yuvarlak", "Köşeli"))
    Toggle("Düğme yazıları", Opt.LABELS)
    Toggle("Arama süresi", Opt.TIMER)
    Choice("Kendi görüntüm", Opt.SELF_SIDE, listOf("Sağ üstte", "Sol üstte"))
    Choice("Kendi görüntü boyutu", Opt.SELF_SIZE, listOf("Küçük", "Büyük"))
    Choice("Cevaplama", Opt.ANSWER, listOf("Dokunarak", "Yukarı kaydırarak"))

    SectionTitle("ZİL VE UYARI")
    Row(
        Modifier.fillMaxWidth().clickable {
            val current = CallPrefs.ringtone
            tonePicker.launch(
                Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                    .putExtra(
                        RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                        when (current) { null -> Settings.System.DEFAULT_RINGTONE_URI; "silent" -> null; else -> Uri.parse(current) },
                    ),
            )
        }.padding(16.dp, 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Zil sesi", fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text(tone, fontSize = 13.sp, color = BrandOrange)
    }
    Choice("Titreşim", Opt.VIBRATE, listOf("Kapalı", "Normal", "Uzun", "Kalp atışı"))
    Toggle("Çalarken flaş yanıp sönsün", Opt.FLASH)
    Toggle("Bağlanınca ve bitince titret", Opt.BUZZ)

    SectionTitle("ARAMA SIRASINDA")
    Toggle("Sesli aramada hoparlör açık başlasın", Opt.SPEAKER)
    Toggle("Mikrofon kapalı başlasın", Opt.MIC_OFF)
    Toggle("Görüntülü aramada kamera kapalı başlasın", Opt.CAM_OFF)
    Toggle("Arka kamerayla başlasın", Opt.BACK_CAM)
    Toggle("Kulağa yaklaşınca ekran kapansın", Opt.PROXIMITY)
    Toggle("Arama ekranı açık kalsın", Opt.KEEP_ON)

    TextButton(onClick = { CallPrefs.reset(ctx); tone = ringtoneName(ctx) }, modifier = Modifier.padding(8.dp)) {
        Text("Arama ayarlarını varsayılana döndür")
    }
}

package com.vatsabun.app

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.key
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private class SettingsPage(val key: String, val icon: G, val title: String, val sub: String)

private val settingsPages = listOf(
    SettingsPage("profile", G.EDIT, "Profil ve gizlilik", "Rehber, fotoğraf, kim görebilir, iki aşamalı giriş"),
    SettingsPage("security", G.LOCK, "Hesap ve güvenlik", "E-posta, şifreleme, kurtarma anahtarı, çıkış"),
    SettingsPage("look", G.IMAGE, "Görünüm", "Tema ve renkler"),
    SettingsPage("calls", G.PHONE, "Aramalar ve arama ekranı", "Tam ekran arama, görünüm, zil, titreşim"),
    SettingsPage("notif", G.CHAT, "Bildirim ve arka plan", "Arka planda bağlı kalma, izinler"),
    SettingsPage("data", G.UP, "Veri ve kalite", "Arama çözünürlüğü, veri tasarrufu"),
    SettingsPage("news", G.COMMUNITY, "Duyurular", "VatsaBun duyuruları"),
    SettingsPage("about", G.INFO, "Hakkında ve güncelleme", "Sürüm, sunucu, iletişim"),
)

/** "Bilgiler" sekmesi: üstte profil, altında alt alta ayar sayfaları. */
@Composable
fun InfoTab() {
    val me = Repo.me ?: return
    var editing by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val page = Nav.settings
    if (page == null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            // Profil kartı
            Row(
                Modifier.fillMaxWidth().clickable { editing = true }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(me.name, 64.dp, photo = Extra.userPhoto(me.id, me.avatarV))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(me.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (me.official) { Spacer(Modifier.width(6.dp)); VerifiedBadge(18.dp) }
                    }
                    Text(me.about.ifEmpty { "Müsait" }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                    Text("Düzenlemek için dokun", color = BrandOrange, fontSize = 12.sp)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            for ((ic, label, key) in listOf(Triple(G.STAR, "Yıldızlı mesajlar", "starred"), Triple(G.QR, "QR kodum / QR tara", "qr"))) {
                Row(Modifier.fillMaxWidth().clickable { Nav.overlay = key }.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ic(ic, 22.dp); Spacer(Modifier.width(14.dp)); Text(label, fontSize = 16.sp)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            for (p in settingsPages) {
                Row(Modifier.fillMaxWidth().clickable { Nav.settings = p.key }.padding(16.dp, 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ic(p.icon, 22.dp, BrandOrange)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, fontSize = 16.sp)
                        Text(p.sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("›", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(100.dp))
        }
    } else {
        BackHandler { Nav.settings = null }
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().clickable { Nav.settings = null }.padding(16.dp, 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("‹", fontSize = 26.sp, color = BrandOrange)
                Spacer(Modifier.width(12.dp))
                Text(settingsPages.firstOrNull { it.key == page }?.title ?: "", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            key(page) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    when (page) {
                        "profile" -> { ContactsSection(); ProfileExtras() }
                        "security" -> {
                            InfoRow("E-posta", me.email)
                            InfoRow("Telefon (isteğe bağlı)", me.phone ?: "Eklenmedi")

                            SectionTitle("GÜVENLİK")
                            InfoRow("Mesaj ve dosya şifreleme", "AES-256-GCM (cihazında şifrelenir, sunucu içeriği okuyamaz)")
                            InfoRow("Anahtar paylaşımı", "ECDH P-384 + HKDF-SHA512")
                            InfoRow("Bütünlük", "Dosyalar SHA-512 ile doğrulanır; parolan sunucuya gönderilmez (PBKDF2-SHA512)")

                            SectionTitle("HESAP KURTARMA")
                            var showRecovery by remember { mutableStateOf(false) }
                            InfoRow(
                                "Kurtarma anahtarı",
                                if (Repo.hasRecovery == true) "Oluşturuldu. Parolanı unutursan e-posta kodu + anahtarınla tüm mesajların geri gelir."
                                else "Henüz yok. Parolanı unutursan mesajların kurtarılamaz; bir anahtar oluşturmanı öneririz.",
                            )
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                                Button(onClick = { showRecovery = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (Repo.hasRecovery == true) "Yeni kurtarma anahtarı oluştur" else "Kurtarma anahtarı oluştur")
                                }
                            }
                            if (showRecovery) RecoveryKeyDialog { showRecovery = false }

                            SectionTitle("HESAP")
                            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { confirmLogout = true }, modifier = Modifier.fillMaxWidth()) { Text("Çıkış yap") }
                                Button(
                                    onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                ) { Text("Hesabımı sil") }
                            }
                        }
                        "look" -> {
                            SectionTitle("GÖRÜNÜM")
                            val themes = listOf("Sistem" to 0, "Açık" to 1, "Koyu" to 2, "Siyah" to 3)
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                                for ((label, v) in themes) {
                                    Row(Modifier.clickable { Repo.setTheme(v) }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        RadioButton(selected = Repo.themeMode == v, onClick = { Repo.setTheme(v) })
                                        Text(label)
                                    }
                                }
                            }

                            SectionTitle("RENKLER")
                            ColorRow("Üst bar ve vurgu", Repo.accentColor) { Repo.setColor("accent", it) }
                            ColorRow("Gönderdiğim mesaj", Repo.outColor) { Repo.setColor("out", it) }
                            ColorRow("Gelen mesaj", Repo.inColor) { Repo.setColor("in", it) }
                            ColorRow("Sohbet arka planı", Repo.bgColor) { Repo.setColor("bg", it) }
                            TextButton(onClick = { Repo.resetColors() }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Renkleri varsayılana döndür") }

                        }
                        "calls" -> CallSettings()
                        "data" -> {
                            StorageSection()
                            SectionTitle("ARAMA KALİTESİ VE VERİ")
                            var callQ by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Store.callQuality) }
                            var saver by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Store.dataSaver) }
                            Text(
                                "Arama ve ekran paylaşımı çözünürlüğü",
                                fontSize = 15.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                            for (q in listOf(100, 75, 50)) {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = callQ == q, onClick = { callQ = q; Store.callQuality = q })
                                    Text("%$q" + if (q == 75) " (önerilen)" else "")
                                }
                            }
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Veri tasarrufu", fontSize = 15.sp)
                                    Text(
                                        "Aramalarda en düşük çözünürlük ve akıcılık, GIF'lerde küçük boy, resimler dokununca yüklenir.",
                                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(checked = saver, onCheckedChange = { saver = it; Store.dataSaver = it })
                            }

                        }
                        "notif" -> {
                            SectionTitle("ARKA PLAN")
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Arka planda bağlı kal", fontSize = 15.sp)
                                    Text(
                                        "Uygulama kapalıyken de mesaj bildirimi alırsın (küçük bir kalıcı bildirim gösterir).",
                                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(checked = Repo.backgroundOn, onCheckedChange = { Repo.setBackground(it) })
                            }

                            SectionTitle("ARAMA VE BİLDİRİM İZİNLERİ")
                            CallPermRows()
                        }
                        "news" -> AnnouncementsAndAdmin()
                        "about" -> {
                            SectionTitle("SUNUCU")
                            InfoRow("Adres", Api.baseUrl)
                            InfoRow("Durum", if (Repo.connected) "Bağlı" else "Bağlanıyor… (ücretsiz sunucu uykudaysa 1 dakikaya kadar sürebilir)")

                            SectionTitle("İLETİŞİM")
                            if (BuildConfig.CONTACT_EMAIL.isNotEmpty()) InfoRow("Geliştirici", BuildConfig.CONTACT_EMAIL)
                            InfoRow("Sürüm", "VatsaBun ${BuildConfig.VERSION_NAME}")
                            val updScope = androidx.compose.runtime.rememberCoroutineScope()
                            val updCtx = androidx.compose.ui.platform.LocalContext.current
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                                Button(
                                    onClick = {
                                        if (Updater.url != null) Updater.install(updCtx)
                                        else updScope.launch {
                                            Repo.notice = when (Updater.check(force = true)) {
                                                true -> "Yeni sürüm var! Üstteki banda dokun."
                                                false -> "Uygulama güncel."
                                                null -> "Güncelleme denetlenemedi (depo herkese açık olmalı)."
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(if (Updater.url != null) Updater.label() else if (Updater.checking) "Denetleniyor…" else "Güncellemeleri denetle") }
                            }

                        }
                    }
                    Spacer(Modifier.height(100.dp))
                }
            }
        }
    }

    if (editing) EditProfileDialog(me) { editing = false }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Çıkış yapılsın mı?") },
            text = { Text("Tekrar girişte parolanla eski mesajlarını açabilirsin. Parolanı unutursan mesajlar kurtarılamaz.") },
            confirmButton = { TextButton(onClick = { confirmLogout = false; Repo.logout() }) { Text("Çıkış yap") } },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Vazgeç") } },
        )
    }
    if (confirmDelete) DeleteAccountDialog { confirmDelete = false }
}

@Composable
private fun EditProfileDialog(me: Me, onClose: () -> Unit) {
    var name by remember { mutableStateOf(me.name) }
    var about by remember { mutableStateOf(me.about) }
    var phone by remember { mutableStateOf(me.phone ?: "") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Profili düzenle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, label = { Text("Ad") }, singleLine = true)
                OutlinedTextField(value = about, onValueChange = { about = it.take(140) }, label = { Text("Hakkımda") }, singleLine = true)
                OutlinedTextField(
                    value = phone, onValueChange = { phone = it }, label = { Text("Telefon (isteğe bağlı)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && name.isNotBlank(),
                onClick = {
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            Repo.updateProfile(name, about, phone)
                            onClose()
                        } catch (e: Exception) {
                            error = errorText(e)
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text("Kaydet") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Vazgeç") } },
    )
}

@Composable
private fun DeleteAccountDialog(onClose: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Hesap silinsin mi?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Hesabın sunucudan silinir ve gruplardan çıkarılırsın. Bu geri alınamaz. Onaylamak için parolanı gir.")
                OutlinedTextField(
                    value = password, onValueChange = { password = it }, label = { Text("Parola") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && password.isNotEmpty(),
                onClick = {
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            Repo.deleteAccount(password)
                            onClose()
                        } catch (e: Exception) {
                            error = errorText(e)
                        } finally {
                            busy = false
                        }
                    }
                },
            ) { Text("Sil", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Vazgeç") } },
    )
}

/** Kurtarma anahtarı üretir ve bir kez gösterir. */
@Composable
fun RecoveryKeyDialog(onClose: () -> Unit) {
    var key by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = { if (key == null) onClose() },
        title = { Text(if (key == null) "Kurtarma anahtarı" else "Anahtarını kaydet!") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (key == null) {
                    Text("Parolanı unutursan bu anahtar ve e-posta kodunla hesabını mesajlarınla birlikte geri açarsın. Anahtarı sunucu bilmez; kaybedersen yeniden üretmen gerekir. Yeni anahtar üretince eskisi geçersiz olur.")
                } else {
                    Text(key!!, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Bunu bir yere yaz ya da kopyalayıp güvenli bir yerde sakla. Bir daha gösterilmez.", fontSize = 13.sp)
                    TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(key!!)); Repo.notice = "Kopyalandı." }) { Text("Kopyala") }
                }
                err?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            if (key == null) {
                TextButton(enabled = !busy, onClick = {
                    busy = true; err = null
                    scope.launch {
                        try { key = Repo.createRecoveryKey() } catch (e: Exception) { err = errorText(e) }
                        busy = false
                    }
                }) { Text(if (busy) "Üretiliyor…" else "Oluştur") }
            } else TextButton(onClick = onClose) { Text("Kaydettim") }
        },
        dismissButton = { if (key == null) TextButton(onClick = onClose) { Text("Sonra") } },
    )
}

private val swatches = listOf(
    0xFF000000, 0xFFFFFFFF, 0xFF18B764, 0xFFFF8A00, 0xFF3F8EFC, 0xFF8E5CF5,
    0xFFE53935, 0xFFEC407A, 0xFFFFEB3B, 0xFFD9FDD3, 0xFFEFE7DC, 0xFF1F2937,
)

/** Renk seçici: hazır renk daireleri ve "varsayılan". 0 = varsayılan. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ColorRow(title: String, current: Int, onPick: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(title, fontSize = 15.sp)
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 6.dp),
        ) {
            TextButton(onClick = { onPick(0) }) { Text(if (current == 0) "Varsayılan (seçili)" else "Varsayılan") }
            for (c in swatches) {
                val argb = c.toInt()
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .size(34.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(androidx.compose.ui.graphics.Color(argb))
                        .border(
                            if (current == argb) 3.dp else 1.dp,
                            if (current == argb) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            androidx.compose.foundation.shape.CircleShape,
                        )
                        .clickable { onPick(argb) },
                )
            }
        }
    }
}


@Composable
private fun AnnouncementsAndAdmin() {
    androidx.compose.runtime.LaunchedEffect(Unit) {
        Repo.loadBroadcasts()
        if (Repo.me?.official == true) Repo.loadBanned()
    }
    if (Repo.broadcasts.isEmpty() && Repo.me?.official != true) InfoRow("Duyuru", "Henüz duyuru yok.")
    if (Repo.broadcasts.isNotEmpty()) {
        SectionTitle("VATSABUN DUYURULARI")
        for (b in Repo.broadcasts.take(5)) {
            LinkText(b.text, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
    }
    if (Repo.me?.official != true) return
    SectionTitle("YÖNETİCİ PANELİ")
    var text by remember { mutableStateOf("") }
    var pickBan by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = text, onValueChange = { text = it.take(1000) },
        label = { Text("Tüm kullanıcılara duyuru") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
    Button(
        onClick = { Repo.sendBroadcast(text.trim()); text = "" },
        enabled = text.isNotBlank(),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    ) { Text("Herkese gönder") }
    TextButton(onClick = { pickBan = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Kullanıcı banla") }
    for ((id, name) in Repo.bannedList) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Banlı: " + name, modifier = Modifier.weight(1f))
            TextButton(onClick = { Repo.ban(id, false) }) { Text("Banı kaldır") }
        }
    }
    if (pickBan) AlertDialog(
        onDismissRequest = { pickBan = false },
        title = { Text("Kimi banlayalım?") },
        text = { UserSearch("Banla", emptySet()) { u -> pickBan = false; Repo.ban(u.id, true) } },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { pickBan = false }) { Text("Kapat") } },
    )
}

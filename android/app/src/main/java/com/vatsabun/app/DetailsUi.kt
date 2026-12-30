package com.vatsabun.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun BackBar(title: String, subtitle: String? = null, onBack: () -> Unit) {
    GradientBar {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Geri", tint = Color.White)
            }
            Column {
                Text(title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                if (subtitle != null) Text(subtitle, color = Color.White.copy(alpha = 0.92f), fontSize = 12.sp)
            }
        }
    }
}

/** E-posta veya telefonla kişi arar; sonuçlarda [actionLabel] düğmesi gösterir. */
@Composable
fun UserSearch(actionLabel: String, exclude: Set<String>, onPick: (UserLite) -> Unit) {
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<UserLite>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun search() {
        if (q.isBlank() || busy) return
        scope.launch {
            busy = true
            error = null
            try {
                results = Repo.searchUser(q)
            } catch (e: Exception) {
                error = errorText(e)
            } finally {
                busy = false
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = q, onValueChange = { q = it },
                label = { Text("E-posta veya telefon") },
                singleLine = true, modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { search() }, enabled = !busy && q.isNotBlank()) { Text(if (busy) "…" else "Ara") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        val list = results
        if (list != null) {
            val shown = list.filter { it.id !in exclude }
            if (shown.isEmpty()) {
                Text(
                    "Bu bilgiyle kayıtlı (ve eklenebilir) kullanıcı bulunamadı. E-postayı tam ve doğru yazdığından emin ol.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                )
            }
            for (u in shown) {
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(u) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(u.name, 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(u.name, fontWeight = FontWeight.SemiBold)
                        if (u.about.isNotEmpty()) Text(u.about, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onPick(u) }) { Text(actionLabel) }
                }
            }
        }
    }
}

@Composable
fun NewChatScreen(onBack: () -> Unit, onOpened: (String) -> Unit, onNewGroup: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).navigationBarsPadding().imePadding()) {
        BackBar("Yeni sohbet", "E-posta veya telefonla kişi bul", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { onNewGroup() }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar("Grup", 44.dp, group = true)
                Spacer(Modifier.width(12.dp))
                Text("Yeni grup", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }
            Row(
                Modifier.fillMaxWidth().clickable { Nav.overlay = "qr" }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) { Ic(G.QR, 30.dp) }
                Spacer(Modifier.width(12.dp))
                Text("QR ile kişi ekle", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            UserSearch("Sohbet başlat", emptySet()) { u ->
                if (!busy) {
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            onOpened(Repo.openDirect(u))
                        } catch (e: Exception) {
                            error = errorText(e)
                        } finally {
                            busy = false
                        }
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text(
                "Kişi, VatsaBun'a bu e-posta (veya eklediği telefon numarası) ile kayıt olmuş ve e-postasını doğrulamış olmalı.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun NewGroupScreen(onBack: () -> Unit, onCreated: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    val picked = remember { mutableStateListOf<UserLite>() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).navigationBarsPadding().imePadding()) {
        BackBar("Yeni grup", "En az bir kişi ekle", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = name, onValueChange = { name = it.take(60) }, label = { Text("Grup adı") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            if (picked.isNotEmpty()) {
                Text("Eklenenler (${picked.size})", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                for (u in picked.toList()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(u.name, 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(u.name, Modifier.weight(1f))
                        TextButton(onClick = { picked.remove(u) }) { Text("Çıkar") }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
            UserSearch("Ekle", picked.map { it.id }.toSet()) { u -> if (picked.none { it.id == u.id }) picked.add(u) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            onCreated(Repo.createGroup(name, picked.toList()))
                        } catch (e: Exception) {
                            error = errorText(e)
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && name.isNotBlank() && picked.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) { Text(if (busy) "Oluşturuluyor…" else "Grubu oluştur") }
        }
    }
}

@Composable
fun ChatDetailsScreen(chatId: String, onBack: () -> Unit, onLeft: () -> Unit) {
    val chat = Repo.chats.find { it.id == chatId }
    if (chat == null) {
        androidx.compose.runtime.LaunchedEffect(Unit) { onLeft() }
        return
    }
    val me = Repo.me ?: return
    val scope = rememberCoroutineScope()
    val amAdmin = chat.members.find { it.id == me.id }?.role == "admin"
    var adding by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Member?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            error = null
            try { block() } catch (e: Exception) { error = errorText(e) }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
        BackBar(if (chat.isGroup) "Grup bilgisi" else "Kişi bilgisi", null, onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(Repo.title(chat), 88.dp, group = chat.isGroup, photo = Extra.photoOf(chat))
                Spacer(Modifier.height(10.dp))
                Text(Repo.title(chat), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                if (chat.isGroup) Text("${chat.members.size} üye", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!chat.isGroup) {
                    val o = Repo.otherMember(chat)
                    if (o != null && o.about.isNotEmpty()) Text(o.about, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (o != null) {
                        if (o.name != o.profileName) Text("Profil adı: ${o.profileName}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { naming = o }) { Text("İsim ver") }
                    }
                }
                if (chat.isGroup && amAdmin) {
                    TextButton(onClick = { renaming = true }) { Text("Grup adını değiştir") }
                    GroupPhotoActions(chat)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)

            SectionTitle("ŞİFRELEME")
            if (!chat.isGroup) {
                val o = Repo.otherMember(chat)
                if (o != null) {
                    InfoRow("Güvenlik kodu (SHA-512)", Crypto.safetyCode(me.publicKey, o.publicKey))
                    Text(
                        "Karşındaki kişiyle bu kodu (yüz yüze veya telefonla) karşılaştır. İkiniz de aynı kodu görüyorsanız görüşmenize kimse karışmamıştır.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            } else {
                InfoRow("Grup anahtarı", "AES-256-GCM · her üyeye ECDH (P-384) ile ayrı sarılır")
            }

            TtlSection(chat, canEdit = !chat.isGroup || amAdmin)
            LockSwitchRow(chat.id)

            if (chat.isGroup) {
                SectionTitle("ÜYELER")
                if (amAdmin) {
                    Row(
                        Modifier.fillMaxWidth().clickable { adding = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar("+", 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Üye ekle", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(
                    "Bir üyeye yalnız senin göreceğin isim vermek için üstüne dokun.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
                for (m in chat.members) {
                    Row(Modifier.fillMaxWidth().clickable(enabled = m.id != me.id) { naming = m }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(m.name, 40.dp, photo = Extra.userPhoto(m.id, m.avatarV))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (m.id == me.id) "${m.name} (sen)" else m.name, fontWeight = FontWeight.SemiBold)
                                if (m.official) { Spacer(Modifier.width(4.dp)); VerifiedBadge(14.dp) }
                            }
                            Text(
                                (if (m.role == "admin") "yönetici" else "") + (if (m.online) (if (m.role == "admin") " · çevrimiçi" else "çevrimiçi") else ""),
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (amAdmin && m.id != me.id) {
                            TextButton(onClick = { act { Repo.removeMember(chatId, m.id) } }) {
                                Text("Çıkar", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { confirmLeave = true },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text(if (chat.isGroup) "Gruptan ayrıl" else "Sohbeti sil") }
            Spacer(Modifier.height(40.dp))
        }
    }

    naming?.let { AliasDialog(it.id, it.profileName) { naming = null } }
    if (adding) {
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Üye ekle") },
            text = {
                Column {
                    UserSearch("Ekle", chat.members.map { it.id }.toSet()) { u ->
                        adding = false
                        act { Repo.addMember(chatId, u) }
                    }
                    Text(
                        "Yeni üye, gruptaki eski mesajları da okuyabilir.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { adding = false }) { Text("Kapat") } },
        )
    }
    if (renaming) {
        var newName by remember { mutableStateOf(chat.name ?: "") }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Grup adı") },
            text = { OutlinedTextField(value = newName, onValueChange = { newName = it.take(60) }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = newName.isNotBlank(), onClick = {
                    renaming = false
                    act { Repo.renameGroup(chatId, newName) }
                }) { Text("Kaydet") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Vazgeç") } },
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(if (chat.isGroup) "Gruptan ayrılınsın mı?" else "Sohbet silinsin mi?") },
            text = { Text(if (chat.isGroup) "Gruptaki mesajlara erişimin kapanır." else "Sohbet iki taraf için de sunucudan silinir.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    act {
                        Repo.leaveChat(chatId)
                        onLeft()
                    }
                }) { Text(if (chat.isGroup) "Ayrıl" else "Sil", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Vazgeç") } },
        )
    }
}

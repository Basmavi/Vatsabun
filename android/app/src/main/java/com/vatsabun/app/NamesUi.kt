package com.vatsabun.app

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** Ayarlar > Profil: rehber erişimi. */
@Composable
fun ContactsSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(Names.enabled) }
    var busy by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    fun sync() {
        busy = true
        scope.launch {
            try { info = "${Names.sync(ctx)} kişi rehberinle eşleşti."; on = true }
            catch (e: Exception) { info = errorText(e) }
            busy = false
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) sync() else info = "Rehber izni verilmedi. Telefon ayarlarından açabilirsin."
    }
    SectionTitle("REHBER")
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(
            "Rehberinde olan kişiler rehberdeki adıyla görünür. Eşleştirme için numara ve e-posta özetleri " +
                "sunucuya gönderilir, saklanmaz. Adlar yalnız bu telefonda kalır.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(enabled = !busy, onClick = { if (Names.permitted(ctx)) sync() else ask.launch(Manifest.permission.READ_CONTACTS) }) {
            Text(if (busy) "Eşleştiriliyor…" else if (on) "Rehberi yeniden eşleştir" else "Rehberi kullan")
        }
        if (on) TextButton(onClick = { Names.disable(); on = false; info = null }) { Text("Rehber adlarını kaldır") }
        info?.let { Text(it, fontSize = 13.sp) }
    }
}

/** Kişiye yalnız benim göreceğim bir ad verme penceresi. */
@Composable
fun AliasDialog(userId: String, profileName: String, onClose: () -> Unit) {
    var text by remember { mutableStateOf(Names.aliasOf(userId)) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("İsim ver") },
        text = {
            Column {
                Text("Profil adı: $profileName. Verdiğin ismi yalnız sen görürsün; boş bırakırsan kaldırılır.", fontSize = 13.sp)
                OutlinedTextField(value = text, onValueChange = { text = it.take(40) }, singleLine = true, label = { Text("İsim") })
            }
        },
        confirmButton = { TextButton(onClick = { Names.setAlias(userId, text); onClose() }) { Text("Kaydet") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Vazgeç") } },
    )
}

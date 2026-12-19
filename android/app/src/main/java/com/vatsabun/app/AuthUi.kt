package com.vatsabun.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** mode: 0 giriş, 1 kayıt, 2 doğrulama kodu, 3 kurtarma (e-posta), 4 kurtarma (kod + yeni parola) */
@Composable
fun AuthScreen() {
    var mode by remember { mutableIntStateOf(0) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var recKey by remember { mutableStateOf("") }
    var noKey by remember { mutableStateOf(false) }
    var ticket by remember { mutableStateOf<Repo.RecoverTicket?>(null) }
    var tf by remember { mutableStateOf<Repo.TwoFactorRequired?>(null) }
    var code2 by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf(Store.serverUrl) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun run(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            error = null
            info = null
            try {
                Repo.setServer(server)
                block()
            } catch (e: Exception) {
                error = errorText(e)
            } finally {
                busy = false
            }
        }
    }

    fun submit() {
        val em = email.trim()
        when (mode) {
            0 -> {
                if (em.isEmpty() || password.isEmpty()) { error = "E-posta (ya da telefon) ve parolayı gir."; return }
                run {
                    try {
                        Repo.loginAny(em, password)
                    } catch (e: Repo.TwoFactorRequired) {
                        tf = e; code = ""; code2 = ""; mode = 5
                        info = if (e.needsPhone) "E-postana ve telefonuna birer kod gönderdik. İkisini de gir."
                        else if (e.phoneSkipped) "E-postana kod gönderdik. (SMS hizmeti kurulu olmadığı için telefon adımı atlandı.)"
                        else "E-postana bir kod gönderdik."
                    } catch (e: ApiException) {
                        if (e.code == "not_verified") {
                            mode = 2
                            info = "E-postana bir doğrulama kodu gönderdik."
                        } else throw e
                    }
                }
            }
            1 -> {
                if (name.isBlank()) { error = "Adını gir."; return }
                if (!em.contains("@") || !em.contains(".")) { error = "Geçerli bir e-posta gir."; return }
                if (password.length < 6) { error = "Parola en az 6 karakter olmalı."; return }
                run {
                    Repo.register(em, password, name, phone)
                    mode = 2
                    info = "$em adresine 6 haneli bir kod gönderdik."
                }
            }
            3 -> {
                if (!em.contains("@")) { error = "Hesabının e-posta adresini gir."; return }
                run {
                    Repo.recoverRequest(em)
                    mode = 4
                    info = "Hesap varsa $em adresine 6 haneli bir kod gönderdik."
                }
            }
            4 -> {
                if (code.trim().length != 6 && ticket == null) { error = "6 haneli kodu gir."; return }
                if (password.length < 6) { error = "Yeni parola en az 6 karakter olmalı."; return }
                run {
                    val t = ticket ?: Repo.recoverCheck(em, code).also { ticket = it }
                    if (t.backup != null && recKey.isBlank() && !noKey) {
                        error = "Bu hesapta kurtarma anahtarı var. Anahtarını gir; yoksa aşağıdaki kutuyu işaretle (eski mesajlar kaybolur)."
                        return@run
                    }
                    Repo.recoverFinish(em, t, password, if (t.backup != null && !noKey) recKey else null)
                }
            }
            5 -> {
                val t = tf ?: return
                if (code.trim().length != 6 || (t.needsPhone && code2.trim().length != 6)) { error = "6 haneli kod(lar)ı gir."; return }
                run { Repo.finishTwoFactor(t, code, code2) }
            }
            else -> {
                if (code.trim().length != 6) { error = "6 haneli kodu gir."; return }
                run { Repo.verify(em, password, code) }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .imePadding()
            .windowInsetsPadding(WindowInsets.navigationBars),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        GradientBar {
            Column(
                Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BrandLogo(96.dp)
                Spacer(Modifier.height(8.dp))
                Text("Vatsabun", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Text("Uçtan uca şifreli mesajlaşma", color = Color.White.copy(alpha = 0.92f), fontSize = 14.sp)
            }
        }

        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                when (mode) { 0 -> "Giriş yap"; 1 -> "Hesap oluştur"; 3, 4 -> "Hesabı kurtar"; 5 -> "Giriş kodları"; else -> "E-postanı doğrula" },
                fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )

            if (mode == 1) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, label = { Text("Adın") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = email, onValueChange = { email = it },
                label = { Text(if (mode == 0) "E-posta veya telefon" else "E-posta") },
                singleLine = true, enabled = mode != 2 && mode != 4 && mode != 5, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = if (mode == 0) KeyboardType.Text else KeyboardType.Email),
            )
            if (mode == 3) {
                Text(
                    "E-postana bir kod göndereceğiz. Kurtarma anahtarın varsa tüm mesajların geri gelir; yoksa yeni parolayla hesap sıfırlanır ve eski mesajlar kaybolur.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (mode == 4) {
                OutlinedTextField(
                    value = code, onValueChange = { v -> code = v.filter { it.isDigit() }.take(6) },
                    label = { Text("6 haneli kod") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
            }
            if (mode != 2 && mode != 3 && mode != 5) {
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    label = { Text(if (mode == 4) "Yeni parola" else "Parola") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
            if (mode == 4) {
                OutlinedTextField(
                    value = recKey, onValueChange = { recKey = it }, label = { Text("Kurtarma anahtarı") },
                    singleLine = true, enabled = !noKey, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("XXXXX-XXXXX-XXXXX-XXXXX-XXXXX") },
                )
                Row(Modifier.fillMaxWidth().clickable { noKey = !noKey }, verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = noKey, onCheckedChange = { noKey = it })
                    Text("Anahtarım yok — hesabı sıfırla (eski mesajlar kaybolur)", fontSize = 13.sp)
                }
            }
            if (mode == 1) {
                OutlinedTextField(
                    value = phone, onValueChange = { phone = it },
                    label = { Text("Telefon (isteğe bağlı)") },
                    supportingText = { Text("Boş bırakabilirsin. Girersen insanlar seni numarayla da bulabilir.") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                )
            }
            if (mode == 5) {
                OutlinedTextField(
                    value = code, onValueChange = { v -> code = v.filter { it.isDigit() }.take(6) },
                    label = { Text("E-posta kodu (6 hane)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
                if (tf?.needsPhone == true) {
                    OutlinedTextField(
                        value = code2, onValueChange = { v -> code2 = v.filter { it.isDigit() }.take(6) },
                        label = { Text("Telefon (SMS) kodu (6 hane)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    )
                }
            }
            if (mode == 2) {
                Text(
                    "Kod 10 dakika geçerli. Gelen kutunda yoksa spam klasörüne de bak.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = code, onValueChange = { v -> code = v.filter { it.isDigit() }.take(6) },
                    label = { Text("6 haneli kod") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                )
            }

            info?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 14.sp) }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 14.sp) }

            Button(onClick = { submit() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Text(when (mode) { 0 -> "Giriş yap"; 1 -> "Kayıt ol"; 3 -> "Kod gönder"; 4 -> "Parolayı yenile"; 5 -> "Giriş yap"; else -> "Doğrula" }, fontSize = 16.sp)
                }
            }

            if (mode == 2) {
                TextButton(
                    onClick = { run { Repo.resendCode(email); info = "Yeni kod gönderildi." } },
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("Kodu tekrar gönder") }
                TextButton(
                    onClick = { mode = 0; error = null; info = null },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("Geri dön") }
            } else if (mode == 5) {
                TextButton(
                    onClick = { mode = 0; error = null; info = null; tf = null; code = ""; code2 = "" },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("Geri dön") }
            } else if (mode == 3 || mode == 4) {
                TextButton(
                    onClick = { mode = 0; error = null; info = null; ticket = null; code = ""; password = "" },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("Geri dön") }
            } else {
                if (mode == 0) TextButton(
                    onClick = { mode = 3; error = null; info = null; password = "" },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text("Parolamı unuttum") }
                TextButton(
                    onClick = { mode = if (mode == 0) 1 else 0; error = null; info = null },
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) { Text(if (mode == 0) "Hesabın yok mu? Kayıt ol" else "Zaten hesabın var mı? Giriş yap") }
            }

            Row(
                Modifier.fillMaxWidth().clickable { advanced = !advanced }.padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    if (advanced) "Gelişmiş ▲" else "Gelişmiş ▼",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (advanced) {
                OutlinedTextField(
                    value = server, onValueChange = { server = it }, label = { Text("Sunucu adresi") },
                    supportingText = { Text("Vatsabun sunucunun adresi (https://alan-adin.duckdns.org gibi)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
            Box(Modifier.height(12.dp))
            Text(
                "Parolan sunucuya gönderilmez; mesajların cihazında AES-256 ile şifrelenir.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

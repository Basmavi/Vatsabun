package com.vatsabun.app

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Yerel kayıt. Oturum sırları (özel anahtar, sohbet anahtarları, token) Android Keystore'daki
 * 256 bitlik AES-GCM anahtarıyla şifrelenerek saklanır.
 */
object Store {
    private lateinit var prefs: SharedPreferences
    private const val ALIAS = "vatsabun_local_v1"

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("vatsabun", Context.MODE_PRIVATE)
    }

    var serverUrl: String
        get() = prefs.getString("server", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.DEFAULT_SERVER_URL
        set(v) { prefs.edit().putString("server", v).apply() }

    /** 0 sistem, 1 açık, 2 koyu */
    var theme: Int
        get() = prefs.getInt("theme", 0)
        set(v) { prefs.edit().putInt("theme", v).apply() }

    /** Özel renkler (ARGB, 0 = varsayılan): vurgu/üst bar, giden mesaj, gelen mesaj, sohbet arka planı. */
    fun color(name: String): Int = prefs.getInt("c_$name", 0)
    fun setColor(name: String, v: Int) { prefs.edit().putInt("c_$name", v).apply() }

    /** Arama / ekran paylaşımı çözünürlüğü: 100, 75 ya da 50 (yüzde). */
    var callQuality: Int
        get() = prefs.getInt("call_quality", 75).let { if (it == 100 || it == 50) it else 75 }
        set(v) { prefs.edit().putInt("call_quality", v).apply() }

    /** Veri tasarrufu: aramada en düşük kalite, GIF'lerde küçük boy, resimler dokununca yüklenir. */
    var dataSaver: Boolean
        get() = prefs.getBoolean("data_saver", false)
        set(v) { prefs.edit().putBoolean("data_saver", v).apply() }

    var background: Boolean
        get() = prefs.getBoolean("background", true)
        set(v) { prefs.edit().putBoolean("background", v).apply() }

    fun text(key: String): String = prefs.getString(key, "") ?: ""
    fun setText(key: String, v: String) { prefs.edit().putString(key, v).apply() }

    fun saveSecret(json: String) {
        try {
            prefs.edit().putString("secret", seal(json.toByteArray(Charsets.UTF_8))).apply()
        } catch (e: Exception) {
            // Keystore kullanılamıyorsa oturum yalnızca bellekte kalır
        }
    }

    /** Cihaz anahtarıyla şifreli küçük değerler (taslaklar gibi). */
    fun putSecret(k: String, v: String?) {
        try { putString(k, v?.let { seal(it.toByteArray(Charsets.UTF_8)) }) } catch (_: Exception) { }
    }
    fun getSecret(k: String): String? = getString(k)?.let { open(it)?.toString(Charsets.UTF_8) }

    fun getString(k: String): String? = prefs.getString(k, null)
    fun putString(k: String, v: String?) { prefs.edit().apply { if (v == null) remove(k) else putString(k, v) }.apply() }

    fun loadSecret(): String? {
        val s = prefs.getString("secret", null) ?: return null
        return open(s)?.toString(Charsets.UTF_8)
    }

    fun clearSecret() {
        prefs.edit().remove("secret").apply()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return g.generateKey()
    }

    private fun seal(plain: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain)
        return Crypto.b64(c.iv + ct)
    }

    private fun open(s: String): ByteArray? = try {
        val all = Crypto.unb64(s)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        c.doFinal(all, 12, all.size - 12)
    } catch (e: Exception) {
        null
    }
}

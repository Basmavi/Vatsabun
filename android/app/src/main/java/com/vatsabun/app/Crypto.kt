package com.vatsabun.app

import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Vatsabun şifreleme protokolü (ayrıntılar: PROTOCOL.md).
 *
 *  - Parola      : sunucuya GİTMEZ. PBKDF2-HMAC-SHA512 ile "authSecret" türetilir, sunucuya o gider.
 *  - Kimlik      : ECDH P-384 anahtar çifti; özel anahtar parolayla (PBKDF2-SHA512 -> AES-256-GCM) yedeklenir.
 *  - Sohbet anahtarı: rastgele 32 bayt (AES-256). Her üyeye ECDH + HKDF-SHA512 ile sarılıp verilir.
 *  - Mesaj/dosya : AES-256-GCM, 12 baytlık rastgele IV, AAD ile sohbete/göndericiye bağlı.
 *  - SHA-512     : parola türetme, HKDF, dosya bütünlüğü ve güvenlik kodu.
 *
 * Bu dosya bilerek yalnızca JDK sınıflarını kullanır (Android'e bağımlı değil), böylece JVM'de test edilebilir.
 */
object Crypto {
    const val AUTH_ITERATIONS = 100_000
    private val rng = SecureRandom()

    class Identity(val pub: ByteArray, val priv: ByteArray)
    class Enc(val iv: String, val ct: String)

    // ---------- yardımcılar ----------
    fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
    fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)
    fun hex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) sb.append(String.format("%02x", x.toInt() and 0xff))
        return sb.toString()
    }
    fun sha512(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-512").digest(b)
    fun sha512Hex(b: ByteArray): String = hex(sha512(b))
    fun randomBytes(n: Int): ByteArray = ByteArray(n).also { rng.nextBytes(it) }

    private const val RK_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"  // 32 harf: karışan 0/O/1/I yok

    /** Kurtarma anahtarı: 25 karakter (125 bit), "XXXXX-XXXXX-XXXXX-XXXXX-XXXXX". */
    fun generateRecoveryKey(): String {
        val sb = StringBuilder()
        for (i in 0 until 25) {
            if (i > 0 && i % 5 == 0) sb.append('-')
            sb.append(RK_ALPHABET[rng.nextInt(32)])
        }
        return sb.toString()
    }

    /** Girilen anahtarı normalleştirir (büyük harf, tire/boşluk yok). */
    fun normalizeRecoveryKey(k: String): String = k.uppercase().filter { it in RK_ALPHABET }

    private fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(key, "HmacSHA512"))
        for (p in parts) mac.update(p)
        return mac.doFinal()
    }

    /** PBKDF2-HMAC-SHA512 (RFC 8018). Parola UTF-8 bayt olarak verilir; sağlayıcıdan bağımsız sonuç için elle yazıldı. */
    fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, outLen: Int): ByteArray {
        require(password.isNotEmpty()) { "parola boş olamaz" }
        val mac = Mac.getInstance("HmacSHA512")
        mac.init(SecretKeySpec(password, "HmacSHA512"))
        val out = ByteArray(outLen)
        var block = 1
        var pos = 0
        while (pos < outLen) {
            mac.update(salt)
            mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
            var u = mac.doFinal()
            val t = u.copyOf()
            for (i in 1 until iterations) {
                u = mac.doFinal(u)
                for (j in t.indices) t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
            }
            val n = minOf(t.size, outLen - pos)
            System.arraycopy(t, 0, out, pos, n)
            pos += n
            block++
        }
        return out
    }

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray, aad: ByteArray?): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        if (aad != null) c.updateAAD(aad)
        return c.doFinal(data)
    }

    // ---------- hesap ----------
    /** Sunucuya gönderilen giriş sırrı: hex(PBKDF2-SHA512(parola, "vatsabun:auth:v2:"+eposta, 100000, 64)). */
    fun authSecret(email: String, password: String): String {
        val salt = ("vatsabun:auth:v2:" + email.trim().lowercase()).toByteArray(Charsets.UTF_8)
        return hex(pbkdf2(password.toByteArray(Charsets.UTF_8), salt, AUTH_ITERATIONS, 64))
    }

    fun generateIdentity(): Identity {
        val g = KeyPairGenerator.getInstance("EC")
        g.initialize(ECGenParameterSpec("secp384r1"))
        val kp = g.generateKeyPair()
        return Identity(kp.public.encoded, kp.private.encoded)
    }

    /** Özel anahtar yedeği: "v2.<tuz>.<iv>.<şifreli>" (hepsi base64). Anahtar = PBKDF2-SHA512(parola, tuz, 100000, 32 bayt) -> AES-256. */
    fun wrapPrivateKey(password: String, pkcs8: ByteArray): String {
        val salt = randomBytes(16)
        val iv = randomBytes(12)
        val key = pbkdf2(password.toByteArray(Charsets.UTF_8), salt, AUTH_ITERATIONS, 32)
        val ct = gcm(Cipher.ENCRYPT_MODE, key, iv, pkcs8, null)
        return "v2.${b64(salt)}.${b64(iv)}.${b64(ct)}"
    }

    fun unwrapPrivateKey(password: String, wrapped: String): ByteArray {
        val p = wrapped.split('.')
        require(p.size == 4 && p[0] == "v2") { "geçersiz anahtar yedeği" }
        val key = pbkdf2(password.toByteArray(Charsets.UTF_8), unb64(p[1]), AUTH_ITERATIONS, 32)
        return gcm(Cipher.DECRYPT_MODE, key, unb64(p[2]), unb64(p[3]), null)
    }

    // ---------- sohbet anahtarı sarma ----------
    /** HKDF-SHA512 (RFC 5869): tuz = 64 sıfır bayt, tek blok, ilk 32 bayt (AES-256 anahtarı). */
    private fun hkdf32(ikm: ByteArray, info: String): ByteArray {
        val prk = hmac(ByteArray(64), ikm)
        return hmac(prk, info.toByteArray(Charsets.UTF_8), byteArrayOf(1)).copyOf(32)
    }

    private fun sharedWrapKey(myPrivPkcs8: ByteArray, theirPubSpki: ByteArray): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val sk = kf.generatePrivate(PKCS8EncodedKeySpec(myPrivPkcs8))
        val pk = kf.generatePublic(X509EncodedKeySpec(theirPubSpki))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(sk)
        ka.doPhase(pk, true)
        return hkdf32(ka.generateSecret(), "vatsabun:keywrap:v2")
    }

    /** base64( iv(12) || AES-256-GCM(kw, sohbetAnahtarı) ) */
    fun wrapChatKey(myPrivPkcs8: ByteArray, theirPubSpki: ByteArray, chatKey: ByteArray): String {
        val kw = sharedWrapKey(myPrivPkcs8, theirPubSpki)
        val iv = randomBytes(12)
        return b64(iv + gcm(Cipher.ENCRYPT_MODE, kw, iv, chatKey, null))
    }

    fun unwrapChatKey(myPrivPkcs8: ByteArray, wrapperPubSpki: ByteArray, wrapped: String): ByteArray {
        val kw = sharedWrapKey(myPrivPkcs8, wrapperPubSpki)
        val all = unb64(wrapped)
        return gcm(Cipher.DECRYPT_MODE, kw, all.copyOfRange(0, 12), all.copyOfRange(12, all.size), null)
    }

    // ---------- mesaj ve dosya ----------
    private fun aadMsg(chatId: String, senderId: String) = "$chatId|$senderId".toByteArray(Charsets.UTF_8)
    private fun aadFile(chatId: String) = "$chatId|file".toByteArray(Charsets.UTF_8)

    fun encryptMessage(chatKey: ByteArray, chatId: String, senderId: String, plain: String): Enc {
        val iv = randomBytes(12)
        val ct = gcm(Cipher.ENCRYPT_MODE, chatKey, iv, G5B.pack(plain.toByteArray(Charsets.UTF_8)), aadMsg(chatId, senderId))
        return Enc(b64(iv), b64(ct))
    }

    fun decryptMessage(chatKey: ByteArray, chatId: String, senderId: String, iv: String, ct: String): String =
        String(G5B.unpack(gcm(Cipher.DECRYPT_MODE, chatKey, unb64(iv), unb64(ct), aadMsg(chatId, senderId))), Charsets.UTF_8)

    /** iv(12) || AES-256-GCM(sohbetAnahtarı, dosya) */
    fun encryptFile(chatKey: ByteArray, chatId: String, data: ByteArray): ByteArray {
        val iv = randomBytes(12)
        return iv + gcm(Cipher.ENCRYPT_MODE, chatKey, iv, data, aadFile(chatId))
    }

    fun decryptFile(chatKey: ByteArray, chatId: String, blob: ByteArray): ByteArray =
        gcm(Cipher.DECRYPT_MODE, chatKey, blob.copyOfRange(0, 12), blob.copyOfRange(12, blob.size), aadFile(chatId))

    // ---------- güvenlik kodu ----------
    /** İki tarafın açık anahtarlarından SHA-512 ile 8x4 haneli ortak kod (iki kişi de aynısını görür). */
    fun safetyCode(pubA: String, pubB: String): String {
        val (x, y) = listOf(pubA, pubB).sorted()
        val h = hex(sha512("$x|$y".toByteArray(Charsets.UTF_8))).substring(0, 32)
        return h.chunked(4).joinToString(" ")
    }
}

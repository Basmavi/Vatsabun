package com.vatsabun.app

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val status: Int, val code: String, val detail: String = "") : Exception(code)

object Api {
    var baseUrl: String = ""
    var token: String? = null

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(45, TimeUnit.SECONDS)   // yavaş/uyuyan sunucularda ilk bağlantı uzun sürebilir
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    class Result(val status: Int, val bytes: ByteArray) {
        val text: String get() = String(bytes, Charsets.UTF_8)
    }

    /** Bloklayıcı çağrı: IO iş parçacığında çalıştırın. 2xx dışı yanıtta ApiException fırlatır. */
    fun request(
        method: String,
        path: String,
        json: JSONObject? = null,
        bytes: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
    ): Result {
        val url = baseUrl.trimEnd('/') + path
        val body: RequestBody? = when {
            json != null -> json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            bytes != null -> bytes.toRequestBody("application/octet-stream".toMediaType())
            method == "GET" || method == "HEAD" -> null
            else -> "{}".toRequestBody("application/json".toMediaType())
        }
        val b = Request.Builder().url(url).method(method, body)
        token?.let { b.header("Authorization", "Bearer $it") }
        for ((k, v) in headers) b.header(k, v)
        client.newCall(b.build()).execute().use { r ->
            val data = r.body?.bytes() ?: ByteArray(0)
            if (!r.isSuccessful) {
                var detail = ""
                val code = try {
                    val jo = JSONObject(String(data, Charsets.UTF_8))
                    detail = jo.optString("detail", "")
                    jo.optString("error", "http_${r.code}")
                } catch (e: Exception) {
                    "http_${r.code}"
                }
                throw ApiException(r.code, code, detail)
            }
            return Result(r.code, data)
        }
    }
}

fun errorText(e: Throwable): String = when (e) {
    is ApiException -> when (e.code) {
        "banned" -> "Hesabın banlandı."
        "protected" -> "Bu hesap korumalı, kaldırılamaz."
        "invalid_email" -> "Geçerli bir e-posta adresi gir."
        "invalid_name" -> "Ad boş olamaz."
        "invalid_phone" -> "Telefon numarası geçersiz (boş bırakabilirsin)."
        "invalid_password" -> "Parola geçersiz."
        "email_taken" -> "Bu e-posta ile zaten bir hesap var. Giriş yapmayı dene."
        "phone_taken" -> "Bu telefon numarası başka bir hesapta kayıtlı."
        "wrong_credentials" -> "E-posta veya parola hatalı."
        "not_verified" -> "E-posta henüz doğrulanmadı."
        "invalid_code" -> "Kod hatalı."
        "code_expired" -> "Kodun süresi doldu. Yeni kod iste."
        "too_many_attempts" -> "Çok fazla hatalı deneme. Yeni kod iste."
        "too_soon" -> "Biraz bekleyip tekrar dene (yaklaşık 45 sn)."
        "too_many_requests" -> "Çok fazla istek. Biraz sonra tekrar dene."
        "mail_failed" -> "Doğrulama e-postası gönderilemedi. Sunucu e-posta ayarlarını kontrol et."
        "unauthorized" -> "Oturum geçersiz. Tekrar giriş yap."
        "forbidden" -> "Bu işlem için yetkin yok."
        "too_large" -> "Dosya çok büyük."
        "unknown_user" -> "Kullanıcı bulunamadı."
        "invalid_keys" -> "Anahtar verisi geçersiz."
        "deleted" -> "Bu mesaj silinmiş."
        "not_editable" -> "Bu mesaj düzenlenemez."
        "not_found" -> "Mesaj bulunamadı."
        "group_full" -> "Grup dolu (en fazla 256 kişi)."
        else -> "Hata: ${e.code}"
    }
    is IOException -> "Sunucuya ulaşılamadı. İnternetini kontrol et; sunucu uyanıyor olabilir, biraz sonra tekrar dene."
    else -> e.message ?: "Beklenmeyen bir hata oluştu."
}

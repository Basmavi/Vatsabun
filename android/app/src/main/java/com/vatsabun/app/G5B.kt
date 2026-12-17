package com.vatsabun.app

import com.github.luben.zstd.Zstd
import java.security.MessageDigest

/**
 * G5B Max katmanı (mesaj içeriği için):
 *   metin baytları -> zstd(seviye 2) -> 8 bitlik '0'/'1' ASCII dizisi -> ters çevir
 *   -> SHA-512 özeti(64 bayt) + bit dizisi  (bunu Crypto.kt AES-256-GCM ile şifreler)
 * Çözme tam tersidir. Not: bit dizisi veriyi ~8 kat büyütür (kasıtlı tasarım).
 */
object G5B {
    private const val LEVEL = 2

    fun pack(plain: ByteArray): ByteArray {
        val z = Zstd.compress(plain, LEVEL)
        val bits = ByteArray(z.size * 8)
        for (i in z.indices) {
            val v = z[i].toInt() and 0xFF
            for (k in 0 until 8) bits[i * 8 + k] = (48 + ((v shr (7 - k)) and 1)).toByte()
        }
        bits.reverse()
        return MessageDigest.getInstance("SHA-512").digest(bits) + bits
    }

    fun unpack(payload: ByteArray): ByteArray {
        require(payload.size >= 64) { "g5b_short" }
        val digest = payload.copyOfRange(0, 64)
        val bits = payload.copyOfRange(64, payload.size)
        require(MessageDigest.isEqual(digest, MessageDigest.getInstance("SHA-512").digest(bits))) { "g5b_sha512_mismatch" }
        require(bits.size % 8 == 0) { "g5b_bad_length" }
        bits.reverse()
        val z = ByteArray(bits.size / 8)
        for (i in z.indices) {
            var v = 0
            for (k in 0 until 8) {
                val c = bits[i * 8 + k].toInt()
                require(c == 48 || c == 49) { "g5b_bad_bit" }
                v = (v shl 1) or (c - 48)
            }
            z[i] = v.toByte()
        }
        val n = Zstd.decompressedSize(z)
        require(n in 1..8_000_000L) { "g5b_bad_size" }
        return Zstd.decompress(z, n.toInt())
    }
}

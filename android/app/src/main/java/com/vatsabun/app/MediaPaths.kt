package com.vatsabun.app

import java.io.File

/** Dosya ve klasör adı kuralları. Android'e bağlı değildir, ayrı sınanabilir. */
object MediaPaths {
    private val unsafe = Regex("[^\\p{L}\\p{N}._ ()-]")

    private fun clean(name: String): String = name.replace(unsafe, "_").trim().trimStart('.')

    private fun split(name: String): Pair<String, String> {
        val safe = clean(name)
        val ext = safe.substringAfterLast('.', "").let { if (it.length <= 10) it else "" }
        val base = if (ext.isEmpty()) safe else safe.dropLast(ext.length + 1)
        return base.take(60).ifEmpty { "dosya" } to (if (ext.isEmpty()) "" else ".$ext")
    }

    fun shortId(id: String): String = id.filter { it.isLetterOrDigit() }.take(8)

    /** WhatsApp'ın Media klasörü gibi: her tür kendi klasöründe. */
    fun folder(name: String, mime: String, dur: Int, videoNote: String): String = "VatsaBun " + when {
        name == videoNote -> "Video Notes"
        name == "sticker.png" -> "Stickers"
        mime == "image/gif" -> "Animated Gifs"
        mime.startsWith("audio/") && dur > 0 -> "Voice Notes"
        mime.startsWith("image/") -> "Images"
        mime.startsWith("video/") -> "Video"
        mime.startsWith("audio/") -> "Audio"
        else -> "Documents"
    }

    /** Aynı adlı iki dosya karışmasın diye ada dosya kimliği eklenir. */
    fun fileName(name: String, id: String): String {
        val (base, ext) = split(name)
        return "${base}_${shortId(id)}$ext"
    }

    /** Hesap klasörü. E-posta sonradan değişse de kimlikten eski klasör bulunur. */
    fun accountDir(root: File, email: String, id: String): File {
        val tail = "_" + shortId(id)
        root.listFiles()?.firstOrNull { it.isDirectory && it.name.endsWith(tail) }?.let { return it }
        return File(root, clean(email.substringBefore('@')).take(24).ifEmpty { "hesap" } + tail)
    }

    /** Klasörde aynı ad varsa "ad (2).uzantı" biçiminde yeni ad verir; üzerine yazmaz. */
    fun unique(dir: File, name: String): File {
        val (base, ext) = split(name)
        var out = File(dir, "$base$ext")
        var n = 2
        while (out.exists()) out = File(dir, "$base (${n++})$ext")
        return out
    }
}

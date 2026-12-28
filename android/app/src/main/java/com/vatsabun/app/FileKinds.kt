package com.vatsabun.app

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipFile

/** Uygulamanın kendi içinde açtığı dosya türleri. */
enum class FileKind { HTML, SVG, PDF, TEXT, IMAGE, VIDEO, AUDIO, ZIP, OFFICE, OTHER }

object FileKinds {
    private val byExt: Map<String, FileKind> = buildMap {
        for (e in listOf("html", "htm", "xhtml")) put(e, FileKind.HTML)
        put("svg", FileKind.SVG)
        put("pdf", FileKind.PDF)
        for (e in listOf(
            "txt", "log", "md", "json", "xml", "csv", "tsv", "yml", "yaml", "ini", "conf", "properties", "toml", "srt", "vcf", "ics",
            "js", "ts", "css", "kt", "kts", "java", "py", "c", "h", "cpp", "swift", "sh", "bat", "php", "rb", "go", "rs", "sql", "lua", "dart", "gradle",
        )) put(e, FileKind.TEXT)
        for (e in listOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif")) put(e, FileKind.IMAGE)
        for (e in listOf("mp4", "webm", "mkv", "3gp", "mov", "m4v")) put(e, FileKind.VIDEO)
        for (e in listOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr", "mid")) put(e, FileKind.AUDIO)
        put("zip", FileKind.ZIP)
        for (e in listOf("docx", "xlsx", "pptx", "odt")) put(e, FileKind.OFFICE)
    }

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    fun of(name: String, mime: String): FileKind = byExt[ext(name)] ?: when {
        mime == "text/html" -> FileKind.HTML
        mime == "image/svg+xml" -> FileKind.SVG
        mime.startsWith("image/") -> FileKind.IMAGE
        mime.startsWith("video/") -> FileKind.VIDEO
        mime.startsWith("audio/") -> FileKind.AUDIO
        mime == "application/pdf" -> FileKind.PDF
        mime.startsWith("text/") -> FileKind.TEXT
        else -> FileKind.OTHER
    }

    /** Uzantısı bilinmeyen dosya aslında düz yazı mı? */
    fun looksLikeText(file: File): Boolean = try {
        val head = file.inputStream().use { readUpTo(it, 4096) }
        head.isNotEmpty() && head.none { it == 0.toByte() }
    } catch (_: Exception) { false }

    fun readUpTo(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun isUtf8(bytes: ByteArray): Boolean = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes))
        true
    } catch (_: Exception) { false }

    /** UTF-8 değilse Türkçe Windows kodlaması (windows-1254) varsayılır. */
    fun decode(bytes: ByteArray): String = when {
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, Charsets.UTF_16)
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, Charsets.UTF_16)
        isUtf8(bytes) -> String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        else -> String(bytes, Charset.forName("windows-1254"))
    }

    // ── Office belgeleri: yalnız metin ──

    private fun unescape(s: String) = s.replace(Regex("&#(x?)([0-9a-fA-F]+);")) { m ->
        val code = m.groupValues[2].toIntOrNull(if (m.groupValues[1].isEmpty()) 10 else 16)
        if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
    }.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    private fun strip(xml: String) = unescape(xml.replace(Regex("<[^>]*>"), ""))

    private fun ZipFile.text(name: String): String? {
        val e = getEntry(name) ?: return null
        // sıkıştırma bombasına karşı üst sınır
        return getInputStream(e).use { String(readUpTo(it, 6_000_000), Charsets.UTF_8) }
    }

    fun officeText(file: File, name: String): String = ZipFile(file).use { zip ->
        when (ext(name)) {
            "docx" -> (zip.text("word/document.xml") ?: error("belge okunamadı"))
                .replace("</w:p>", "\n").replace("<w:tab/>", "\t").replace(Regex("<w:br[^>]*/>"), "\n")
                .let { strip(it) }
            "odt" -> (zip.text("content.xml") ?: error("belge okunamadı"))
                .replace("</text:p>", "\n").replace("</text:h>", "\n").replace("<text:tab/>", "\t")
                .let { strip(it) }
            "pptx" -> {
                val out = StringBuilder()
                var i = 1
                while (i <= 300) {
                    val xml = zip.text("ppt/slides/slide$i.xml") ?: break
                    out.append("── Slayt $i ──\n").append(strip(xml.replace("</a:p>", "\n")).trim()).append("\n\n")
                    i++
                }
                out.toString()
            }
            else -> sheetText(zip)
        }
    }

    private fun sheetText(zip: ZipFile): String {
        val shared = ArrayList<String>()
        zip.text("xl/sharedStrings.xml")?.let { xml ->
            for (m in Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) shared.add(strip(m.groupValues[1]))
        }
        val sheet = zip.text("xl/worksheets/sheet1.xml") ?: error("tablo okunamadı")
        val out = StringBuilder()
        val cell = Regex("<c ([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL)
        for (row in Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(sheet)) {
            val values = cell.findAll(row.groupValues[1]).map { c ->
                val body = c.groupValues[2]
                val v = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)
                when {
                    c.groupValues[1].contains("t=\"s\"") -> v?.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                    v != null -> unescape(v)
                    else -> strip(body)
                }
            }
            out.append(values.joinToString("  |  ")).append('\n')
            if (out.length > 1_000_000) break
        }
        return out.toString()
    }

    // ── HTML güvenliği ──

    /** Betik, internet ve form gönderimini kapatan kural; "Tam mod" kapalıyken sayfaya eklenir. */
    const val POLICY = "default-src 'none'; img-src data:; media-src data:; font-src data:; style-src 'unsafe-inline'; form-action 'none'"
    private const val CSP = "<meta http-equiv=\"Content-Security-Policy\" content=\"$POLICY\">"

    fun lockHtml(bytes: ByteArray): ByteArray {
        val utf16 = bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
        val source = if (utf16) String(bytes, Charsets.UTF_16).toByteArray(Charsets.UTF_8) else bytes
        // ISO-8859-1 her baytı olduğu gibi korur, böylece sayfanın kendi kodlaması bozulmaz
        val s = String(source, Charsets.ISO_8859_1)
        // Kural her zaman en başa (yalnız baştaki BOM ve doctype'tan sonraya) konur: sayfa içeriği onu
        // yorum, betik ya da nitelik içine düşürüp etkisizleştiremez
        val at = Regex("^(\u00EF\u00BB\u00BF)?(\\s*<!doctype[^>]*>)?", RegexOption.IGNORE_CASE).find(s)?.value?.length ?: 0
        return (s.substring(0, at) + CSP + s.substring(at)).toByteArray(Charsets.ISO_8859_1)
    }
}

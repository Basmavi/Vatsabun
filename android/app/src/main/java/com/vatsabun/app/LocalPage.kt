package com.vatsabun.app

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.concurrent.thread

/**
 * GeckoView "data:" adreslerinde 2 MB sınırı koyar. Büyük sayfalar bu yüzden yalnız telefonun
 * içinden (127.0.0.1) erişilen, tahmin edilemez adresli geçici bir sunucudan verilir.
 */
class LocalPage(private val data: ByteArray, private val mime: String, private val policy: String?) : Closeable {
    private val server = ServerSocket(0, 8, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    private val path = "/" + UUID.randomUUID().toString()
    val url = "http://127.0.0.1:${server.localPort}$path"

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { break }
                thread(isDaemon = true) { try { serve(socket) } catch (_: Exception) {} }
            }
        }
    }

    private fun serve(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10_000
            val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val request = input.readLine() ?: return
            var header = input.readLine()
            while (!header.isNullOrEmpty()) header = input.readLine()
            val ok = request.startsWith("GET $path ")
            val body = if (ok) data else ByteArray(0)
            val head = StringBuilder(if (ok) "HTTP/1.1 200 OK\r\n" else "HTTP/1.1 404 Not Found\r\n")
            if (ok) head.append("Content-Type: $mime\r\n")
            if (ok && policy != null) head.append("Content-Security-Policy: $policy\r\n")
            head.append("Cache-Control: no-store\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n")
            s.getOutputStream().apply {
                write(head.toString().toByteArray(Charsets.ISO_8859_1))
                write(body)
                flush()
            }
        }
    }

    override fun close() {
        try { server.close() } catch (_: Exception) {}
    }
}

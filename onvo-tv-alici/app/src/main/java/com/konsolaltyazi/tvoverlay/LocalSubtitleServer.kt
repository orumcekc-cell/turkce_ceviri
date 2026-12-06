package com.konsolaltyazi.tvoverlay

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

object LocalSubtitleServer {

    const val PORT = 8765

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val listeners = CopyOnWriteArrayList<(SubtitleEvent) -> Unit>()

    @Volatile
    var lastEvent: SubtitleEvent? = null
        private set

    fun addListener(listener: (SubtitleEvent) -> Unit) {
        listeners.addIfAbsent(listener)
        lastEvent?.let(listener)
    }

    fun removeListener(listener: (SubtitleEvent) -> Unit) {
        listeners.remove(listener)
    }

    fun ensureStarted() {
        if (running.getAndSet(true)) return
        acceptThread = Thread {
            try {
                serverSocket = ServerSocket(PORT)
                while (running.get()) {
                    val client = serverSocket?.accept() ?: break
                    handleClientAsync(client)
                }
            } catch (_: Exception) {
                running.set(false)
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun handleClientAsync(socket: Socket) {
        Thread {
            try {
                socket.soTimeout = 5000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine() ?: return@Thread
                var contentLength = 0
                var line = reader.readLine()
                while (!line.isNullOrEmpty()) {
                    if (line.lowercase().startsWith("content-length:")) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                    line = reader.readLine()
                }

                val responseBody: String
                if (requestLine.startsWith("POST ") && contentLength in 1..65536) {
                    val buf = CharArray(contentLength)
                    var readTotal = 0
                    while (readTotal < contentLength) {
                        val n = reader.read(buf, readTotal, contentLength - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    val rawJson = String(buf, 0, readTotal)
                    val json = JSONObject(rawJson)
                    val tr = json.optString("turkishTranslation", "").trim()
                    if (tr.isNotEmpty()) {
                        val ev = SubtitleEvent(
                            speaker = json.optString("speaker", "").trim(),
                            turkishText = tr,
                            originalText = json.optString("originalText", "").trim()
                        )
                        lastEvent = ev
                        for (l in listeners) {
                            l(ev)
                        }
                    }
                    responseBody = """{"ok":true}"""
                } else {
                    responseBody = """{"ok":true,"service":"konsol-altyazi-tv"}"""
                }

                val out: OutputStream = socket.getOutputStream()
                val headers = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: application/json; charset=UTF-8\r\n" +
                    "Access-Control-Allow-Origin: *\r\n" +
                    "Content-Length: ${responseBody.toByteArray(Charsets.UTF_8).size}\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(headers.toByteArray(Charsets.UTF_8))
                out.write(responseBody.toByteArray(Charsets.UTF_8))
                out.flush()
            } catch (_: Exception) {
            } finally {
                try {
                    socket.close()
                } catch (_: Exception) {
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun getLocalIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = intf.inetAddresses
                for (addr in addrs) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val host = addr.hostAddress ?: continue
                        if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                            return host
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return "127.0.0.1"
    }
}

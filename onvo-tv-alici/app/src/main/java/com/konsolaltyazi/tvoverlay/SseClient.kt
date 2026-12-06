package com.konsolaltyazi.tvoverlay

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

data class SubtitleEvent(
    val speaker: String,
    val turkishText: String,
    val originalText: String
)

class SseClient(
    private val serverUrl: String,
    private val roomCode: String,
    private val onStatus: (String) -> Unit,
    private val onSubtitle: (SubtitleEvent) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null

    fun start() {
        if (running.getAndSet(true)) return
        workerThread = Thread {
            while (running.get()) {
                var conn: HttpURLConnection? = null
                try {
                    val cleanBase = serverUrl.trimEnd('/')
                    val url = URL("$cleanBase/api/rooms/$roomCode/events")
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        setRequestProperty("Accept", "text/event-stream")
                        connectTimeout = 10000
                        readTimeout = 45000
                    }

                    val statusCode = conn.responseCode
                    if (statusCode != 200) {
                        onStatus("Sunucu hatası: HTTP $statusCode")
                        Thread.sleep(3000)
                        continue
                    }

                    onStatus("Bağlı · Oda $roomCode")
                    val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                    var line: String? = reader.readLine()
                    while (running.get() && line != null) {
                        if (line.startsWith("data:")) {
                            val jsonStr = line.removePrefix("data:").trim()
                            parsePayload(jsonStr)
                        }
                        line = reader.readLine()
                    }
                } catch (_: Exception) {
                    if (running.get()) {
                        onStatus("Yeniden bağlanılıyor...")
                    }
                } finally {
                    conn?.disconnect()
                }

                if (running.get()) {
                    try {
                        Thread.sleep(2500)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun parsePayload(jsonStr: String) {
        try {
            val root = JSONObject(jsonStr)
            val type = root.optString("type", "")
            val payload: JSONObject? = when (type) {
                "subtitle" -> root.optJSONObject("payload")
                "connected" -> root.optJSONObject("latest")
                else -> null
            }
            if (payload != null) {
                val tr = payload.optString("turkishTranslation", "").trim()
                if (tr.isNotEmpty()) {
                    onSubtitle(
                        SubtitleEvent(
                            speaker = payload.optString("speaker", "").trim(),
                            turkishText = tr,
                            originalText = payload.optString("originalText", "").trim()
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Ignore malformed JSON frames
        }
    }

    fun stop() {
        running.set(false)
        workerThread?.interrupt()
        workerThread = null
    }
}

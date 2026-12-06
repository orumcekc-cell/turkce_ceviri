package com.konsolaltyazi.phonecapture

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TranslationOutput(
    val speaker: String,
    val originalText: String,
    val turkishTranslation: String,
    val contextNote: String,
    val latencyMs: Long
)

object TranslationApiClient {

    private fun clockNow(): String {
        return SimpleDateFormat("HH:mm:ss", Locale("tr", "TR")).format(Date())
    }

    fun translateFrameAndBroadcast(
        serverUrl: String,
        roomCode: String,
        imageBase64: String,
        gameTitle: String,
        genre: String,
        previousOriginal: String
    ): TranslationOutput? {
        val base = serverUrl.trimEnd('/')
        val t0 = System.currentTimeMillis()
        val body = JSONObject().apply {
            put("imageBase64", imageBase64)
            put("mimeType", "image/jpeg")
            put("gameTitle", gameTitle)
            put("genre", genre)
            put("glossary", JSONArray())
            put("previousOriginal", previousOriginal)
        }

        val resJson = postJson("$base/api/translate-frame", body) ?: return null
        if (!resJson.optBoolean("hasText", false)) return null

        val tr = resJson.optString("turkishTranslation", "").trim()
        if (tr.isEmpty()) return null

        val output = TranslationOutput(
            speaker = resJson.optString("speaker", "").trim(),
            originalText = resJson.optString("originalText", "").trim(),
            turkishTranslation = tr,
            contextNote = resJson.optString("contextNote", "").trim(),
            latencyMs = System.currentTimeMillis() - t0
        )

        if (roomCode.isNotBlank()) {
            publishToRoom(base, roomCode, output, gameTitle, genre)
        }
        return output
    }

    fun translateAudioAndBroadcast(
        serverUrl: String,
        roomCode: String,
        audioBase64: String,
        mimeType: String,
        gameTitle: String,
        genre: String
    ): TranslationOutput? {
        val base = serverUrl.trimEnd('/')
        val t0 = System.currentTimeMillis()
        val body = JSONObject().apply {
            put("audioBase64", audioBase64)
            put("mimeType", mimeType)
            put("gameTitle", gameTitle)
            put("genre", genre)
            put("glossary", JSONArray())
        }

        val resJson = postJson("$base/api/translate-audio", body) ?: return null
        if (!resJson.optBoolean("hasText", false)) return null

        val tr = resJson.optString("turkishTranslation", "").trim()
        if (tr.isEmpty()) return null

        val output = TranslationOutput(
            speaker = resJson.optString("speaker", "").trim(),
            originalText = resJson.optString("originalText", "").trim(),
            turkishTranslation = tr,
            contextNote = resJson.optString("contextNote", "").trim(),
            latencyMs = System.currentTimeMillis() - t0
        )

        if (roomCode.isNotBlank()) {
            publishToRoom(base, roomCode, output, gameTitle, genre)
        }
        return output
    }

    private fun publishToRoom(
        baseUrl: String,
        roomCode: String,
        output: TranslationOutput,
        gameTitle: String,
        genre: String
    ) {
        val payload = JSONObject().apply {
            put("id", "mob-${System.currentTimeMillis()}")
            put("speaker", output.speaker)
            put("originalText", output.originalText)
            put("turkishTranslation", output.turkishTranslation)
            put("contextNote", output.contextNote)
            put("timestamp", clockNow())
            put("latencyMs", output.latencyMs)
            put("gameTitle", gameTitle)
            put("genre", genre)
        }
        postJson("$baseUrl/api/rooms/$roomCode/publish", payload)
    }

    private fun postJson(urlStr: String, body: JSONObject): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connectTimeout = 10000
                readTimeout = 20000
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body.toString())
                writer.flush()
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
            if (code in 200..299) JSONObject(text) else null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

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
        geminiApiKey: String,
        roomCode: String,
        localTvTarget: String,
        imageBase64: String,
        gameTitle: String,
        genre: String,
        previousOriginal: String
    ): TranslationOutput? {
        val t0 = System.currentTimeMillis()
        val output: TranslationOutput? = if (geminiApiKey.isNotBlank()) {
            translateMediaDirectWithGemini(
                apiKey = geminiApiKey.trim(),
                mimeType = "image/jpeg",
                dataBase64 = imageBase64,
                promptText = "Oyun: $gameTitle ($genre). Bu oyun karesindeki altyazı veya önemli oyun metnini oku ve doğal, akıcı Türkçe oyun altyazısına çevir. Önceki metin: $previousOriginal. Sadece JSON döndür: {\"hasText\":boolean,\"speaker\":string,\"originalText\":string,\"turkishTranslation\":string,\"contextNote\":string}. Okunabilir metin yoksa hasText=false döndür.",
                latencyStart = t0
            )
        } else {
            val base = serverUrl.trimEnd('/')
            val body = JSONObject().apply {
                put("imageBase64", imageBase64)
                put("mimeType", "image/jpeg")
                put("gameTitle", gameTitle)
                put("genre", genre)
                put("glossary", JSONArray())
                put("previousOriginal", previousOriginal)
            }
            parseTranslationResponse(postJson("$base/api/translate-frame", body), t0)
        }

        if (output != null) {
            deliverToTv(serverUrl, roomCode, localTvTarget, output, gameTitle, genre)
        }
        return output
    }

    fun translateAudioAndBroadcast(
        serverUrl: String,
        geminiApiKey: String,
        roomCode: String,
        localTvTarget: String,
        audioBase64: String,
        mimeType: String,
        gameTitle: String,
        genre: String
    ): TranslationOutput? {
        val t0 = System.currentTimeMillis()
        val output: TranslationOutput? = if (geminiApiKey.isNotBlank()) {
            translateMediaDirectWithGemini(
                apiKey = geminiApiKey.trim(),
                mimeType = mimeType,
                dataBase64 = audioBase64,
                promptText = "Oyun: $gameTitle ($genre). Bu ses kaydında konuşulan oyun diyaloğunu dinle, anladıysan doğal ve akıcı Türkçe oyun altyazısına çevir. Konuşma yoksa veya sadece müzik/efekt varsa hasText=false döndür. Sadece JSON döndür: {\"hasText\":boolean,\"speaker\":string,\"originalText\":string,\"turkishTranslation\":string,\"contextNote\":string}.",
                latencyStart = t0
            )
        } else {
            val base = serverUrl.trimEnd('/')
            val body = JSONObject().apply {
                put("audioBase64", audioBase64)
                put("mimeType", mimeType)
                put("gameTitle", gameTitle)
                put("genre", genre)
                put("glossary", JSONArray())
            }
            parseTranslationResponse(postJson("$base/api/translate-audio", body), t0)
        }

        if (output != null) {
            deliverToTv(serverUrl, roomCode, localTvTarget, output, gameTitle, genre)
        }
        return output
    }

    private fun translateMediaDirectWithGemini(
        apiKey: String,
        mimeType: String,
        dataBase64: String,
        promptText: String,
        latencyStart: Long
    ): TranslationOutput? {
        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
        val cleanData = if (dataBase64.contains(",")) dataBase64.substringAfter(",") else dataBase64

        val inlineObj = JSONObject().apply {
            put("mime_type", mimeType)
            put("data", cleanData)
        }
        val parts = JSONArray().apply {
            put(JSONObject().put("inline_data", inlineObj))
            put(JSONObject().put("text", promptText))
        }
        val contents = JSONArray().apply {
            put(JSONObject().put("parts", parts))
        }
        val genConfig = JSONObject().apply {
            put("response_mime_type", "application/json")
        }
        val requestBody = JSONObject().apply {
            put("contents", contents)
            put("generationConfig", genConfig)
        }

        val resp = postJson(endpoint, requestBody) ?: return null
        return try {
            val rawText = resp
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
            val parsed = JSONObject(rawText)
            parseTranslationResponse(parsed, latencyStart)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseTranslationResponse(resJson: JSONObject?, t0: Long): TranslationOutput? {
        if (resJson == null || !resJson.optBoolean("hasText", false)) return null
        val tr = resJson.optString("turkishTranslation", "").trim()
        if (tr.isEmpty()) return null
        return TranslationOutput(
            speaker = resJson.optString("speaker", "").trim(),
            originalText = resJson.optString("originalText", "").trim(),
            turkishTranslation = tr,
            contextNote = resJson.optString("contextNote", "").trim(),
            latencyMs = System.currentTimeMillis() - t0
        )
    }

    private fun deliverToTv(
        serverUrl: String,
        roomCode: String,
        localTvTarget: String,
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

        // Priority 1: Direct local Wi-Fi push to Onvo TV (192.168.x.x:8765)
        if (localTvTarget.isNotBlank()) {
            val targetUrl = if (localTvTarget.startsWith("http")) {
                "${localTvTarget.trimEnd('/')}/subtitle"
            } else {
                "http://${localTvTarget.trim()}/subtitle"
            }
            postJson(targetUrl, payload)
        }

        // Priority 2: Remote room broadcast if a remote room code is configured
        if (roomCode.isNotBlank() && serverUrl.isNotBlank()) {
            val base = serverUrl.trimEnd('/')
            postJson("$base/api/rooms/$roomCode/publish", payload)
        }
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

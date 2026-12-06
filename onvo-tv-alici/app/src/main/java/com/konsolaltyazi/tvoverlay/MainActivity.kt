package com.konsolaltyazi.tvoverlay

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var serverUrlInput: EditText
    private lateinit var roomCodeText: TextView
    private lateinit var statusText: TextView
    private lateinit var qrImageView: ImageView
    private lateinit var controlPanel: LinearLayout
    private lateinit var pipSubtitleBox: LinearLayout
    private lateinit var pipSpeakerText: TextView
    private lateinit var pipSubtitleText: TextView
    private lateinit var btnStartOverlay: Button
    private lateinit var btnStartPip: Button
    private lateinit var btnStopOverlay: Button

    private var currentRoomCode: String = ""
    private var pipSseClient: SseClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        serverUrlInput = findViewById(R.id.serverUrlInput)
        roomCodeText = findViewById(R.id.roomCodeText)
        statusText = findViewById(R.id.statusText)
        qrImageView = findViewById(R.id.qrImageView)
        controlPanel = findViewById(R.id.controlPanel)
        pipSubtitleBox = findViewById(R.id.pipSubtitleBox)
        pipSpeakerText = findViewById(R.id.pipSpeakerText)
        pipSubtitleText = findViewById(R.id.pipSubtitleText)
        btnStartOverlay = findViewById(R.id.btnStartOverlay)
        btnStartPip = findViewById(R.id.btnStartPip)
        btnStopOverlay = findViewById(R.id.btnStopOverlay)

        val prefs = getSharedPreferences("ka_prefs", MODE_PRIVATE)
        val defaultUrl = getString(R.string.default_server_url)
        serverUrlInput.setText(prefs.getString("server_url", defaultUrl))

        findViewById<Button>(R.id.btnNewRoom).setOnClickListener {
            createRoom()
        }

        btnStartOverlay.setOnClickListener {
            startTransparentOverlay()
        }

        btnStartPip.setOnClickListener {
            startPipFallback()
        }

        btnStopOverlay.setOnClickListener {
            stopService(Intent(this, OverlayService::class.java))
            pipSseClient?.stop()
            statusText.text = "Altyazı katmanı durduruldu."
        }

        createRoom()
    }

    private fun createRoom() {
        val baseUrl = serverUrlInput.text.toString().trim().trimEnd('/')
        if (baseUrl.isEmpty()) return

        getSharedPreferences("ka_prefs", MODE_PRIVATE)
            .edit()
            .putString("server_url", baseUrl)
            .apply()

        statusText.text = "TV odası oluşturuluyor..."

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$baseUrl/api/rooms")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                val code = conn.responseCode
                val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
                val body = reader.readText()
                if (code == 200) {
                    val room = JSONObject(body).optString("code", "")
                    if (room.isNotEmpty()) {
                        runOnUiThread {
                            currentRoomCode = room
                            roomCodeText.text = room
                            statusText.text = "Hazır · iPhone kamerasıyla QR kodu okutun"
                            val pairUrl = "$baseUrl/?pair=$room"
                            qrImageView.setImageBitmap(generateQrBitmap(pairUrl, 420))
                        }
                        return@Thread
                    }
                }
                runOnUiThread {
                    statusText.text = "Oda oluşturulamadı (HTTP $code)"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "Sunucu bağlantı hatası: ${e.localizedMessage ?: "Bilinmiyor"}"
                }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun startTransparentOverlay() {
        if (currentRoomCode.isEmpty()) {
            Toast.makeText(this, "Önce TV oda kodu oluşturulmalı.", Toast.LENGTH_SHORT).show()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
                Toast.makeText(
                    this,
                    "Listeden KonsolAltyazı TV için 'Üstte Göster' iznini açın. Ayarlar açılmazsa PiP Modu düğmesini kullanın.",
                    Toast.LENGTH_LONG
                ).show()
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Bu Onvo TV ayar ekranını kısıtlıyor. Alternatif olarak 'PiP Altyazı Modu'nu başlatabilirsiniz.",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        val serviceIntent = Intent(this, OverlayService::class.java).apply {
            putExtra(OverlayService.EXTRA_SERVER_URL, serverUrlInput.text.toString().trim())
            putExtra(OverlayService.EXTRA_ROOM_CODE, currentRoomCode)
            putExtra(OverlayService.EXTRA_FONT_SP, 28f)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }

        statusText.text = "Şeffaf altyazı açık · Şimdi TV kumandasından HDMI1 (PS5) girişine geçebilirsiniz."
    }

    private fun startPipFallback() {
        if (currentRoomCode.isEmpty()) return

        pipSseClient?.stop()
        pipSseClient = SseClient(
            serverUrl = serverUrlInput.text.toString().trim(),
            roomCode = currentRoomCode,
            onStatus = { s ->
                runOnUiThread {
                    if (pipSubtitleText.text.isNullOrBlank()) {
                        pipSpeakerText.text = s
                    }
                }
            },
            onSubtitle = { ev ->
                runOnUiThread {
                    pipSpeakerText.text = ev.speaker
                    pipSpeakerText.visibility = if (ev.speaker.isNotEmpty()) View.VISIBLE else View.GONE
                    pipSubtitleText.text = ev.turkishText
                }
            }
        ).also { it.start() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 4))
                    .build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
                Toast.makeText(this, "Bu cihaz PiP penceresini desteklemiyor.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            controlPanel.visibility = View.GONE
            pipSubtitleBox.visibility = View.VISIBLE
        } else {
            controlPanel.visibility = View.VISIBLE
            pipSubtitleBox.visibility = View.GONE
        }
    }

    private fun generateQrBitmap(content: String, size: Int): Bitmap {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        return bmp
    }

    override fun onDestroy() {
        pipSseClient?.stop()
        super.onDestroy()
    }
}

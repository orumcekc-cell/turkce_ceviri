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
    private lateinit var qrHintText: TextView
    private lateinit var qrImageView: ImageView
    private lateinit var controlPanel: LinearLayout
    private lateinit var pipSubtitleBox: LinearLayout
    private lateinit var pipSpeakerText: TextView
    private lateinit var pipSubtitleText: TextView
    private lateinit var btnStartOverlay: Button
    private lateinit var btnStartPip: Button
    private lateinit var btnStopOverlay: Button

    private var currentRoomCode: String = ""
    private var localIp: String = "127.0.0.1"
    private var pipSseClient: SseClient? = null

    private val localPipListener: (SubtitleEvent) -> Unit = { ev ->
        runOnUiThread {
            pipSpeakerText.text = ev.speaker
            pipSpeakerText.visibility = if (ev.speaker.isNotEmpty()) View.VISIBLE else View.GONE
            pipSubtitleText.text = ev.turkishText
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        serverUrlInput = findViewById(R.id.serverUrlInput)
        roomCodeText = findViewById(R.id.roomCodeText)
        statusText = findViewById(R.id.statusText)
        qrHintText = findViewById(R.id.qrHintText)
        qrImageView = findViewById(R.id.qrImageView)
        controlPanel = findViewById(R.id.controlPanel)
        pipSubtitleBox = findViewById(R.id.pipSubtitleBox)
        pipSpeakerText = findViewById(R.id.pipSpeakerText)
        pipSubtitleText = findViewById(R.id.pipSubtitleText)
        btnStartOverlay = findViewById(R.id.btnStartOverlay)
        btnStartPip = findViewById(R.id.btnStartPip)
        btnStopOverlay = findViewById(R.id.btnStopOverlay)

        // Start local Wi-Fi server & immediately render guaranteed offline QR code
        LocalSubtitleServer.ensureStarted()
        localIp = LocalSubtitleServer.getLocalIpAddress()
        showLocalWifiQr()

        val prefs = getSharedPreferences("ka_prefs", MODE_PRIVATE)
        val defaultUrl = getString(R.string.default_server_url)
        serverUrlInput.setText(prefs.getString("server_url", defaultUrl))

        findViewById<Button>(R.id.btnNewRoom).setOnClickListener {
            createRemoteRoom()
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
            LocalSubtitleServer.removeListener(localPipListener)
            statusText.text = "Altyazı katmanı durduruldu."
        }
    }

    private fun showLocalWifiQr() {
        val target = "konsolaltyazi://local?ip=$localIp&port=${LocalSubtitleServer.PORT}"
        qrImageView.setImageBitmap(generateQrBitmap(target, 420))
        roomCodeText.text = "$localIp:${LocalSubtitleServer.PORT}"
        statusText.text = "Yerel Wi-Fi Hazır · İnternet/sunucu olmadan QR okutabilirsiniz"
        qrHintText.text = "Samsung telefon uygulamasından QR kodu okutup doğrudan Wi-Fi üzerinden altyazı gönderin"
    }

    private fun createRemoteRoom() {
        val baseUrl = serverUrlInput.text.toString().trim().trimEnd('/')
        if (baseUrl.isEmpty()) return

        getSharedPreferences("ka_prefs", MODE_PRIVATE)
            .edit()
            .putString("server_url", baseUrl)
            .apply()

        statusText.text = "Uzak sunucu odası oluşturuluyor..."

        Thread {
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$baseUrl/api/rooms")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    instanceFollowRedirects = false
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                val code = conn.responseCode
                if (code == 302 || code == 401 || code == 403) {
                    runOnUiThread {
                        showLocalWifiQr()
                        statusText.text = "Sunucu oturum istiyor (HTTP $code) · Yerel Wi-Fi QR aktif!"
                    }
                    return@Thread
                }
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
                if (code == 200 && body.trimStart().startsWith("{")) {
                    val room = JSONObject(body).optString("code", "")
                    if (room.isNotEmpty()) {
                        runOnUiThread {
                            currentRoomCode = room
                            roomCodeText.text = room
                            statusText.text = "Uzak Sunucu Bağlı · Oda $room"
                            qrHintText.text = "QR kodu okutup uzak sunucu üzerinden TV'ye bağlanın"
                            val pairUrl = "$baseUrl/?pair=$room"
                            qrImageView.setImageBitmap(generateQrBitmap(pairUrl, 420))
                        }
                        return@Thread
                    }
                }
                runOnUiThread {
                    showLocalWifiQr()
                    statusText.text = "Sunucu yanıt vermedi (HTTP $code) · Yerel Wi-Fi QR aktif!"
                }
            } catch (_: Exception) {
                runOnUiThread {
                    showLocalWifiQr()
                    statusText.text = "Uzak sunucuya ulaşılamadı · Yerel Wi-Fi QR ile devam edebilirsiniz"
                }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun startTransparentOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
                Toast.makeText(
                    this,
                    "Listeden KonsolAltyazı TV için 'Üstte Göster' iznini açın. Ayarlar açılmazsa PiP Modu'nu kullanın.",
                    Toast.LENGTH_LONG
                ).show()
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Bu Onvo TV ayar ekranını kısıtlıyor. 'PiP Modu (İzinsiz)' düğmesini kullanın.",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        val serviceIntent = Intent(this, OverlayService::class.java).apply {
            putExtra(OverlayService.EXTRA_SERVER_URL, serverUrlInput.text.toString().trim())
            putExtra(OverlayService.EXTRA_ROOM_CODE, currentRoomCode.ifBlank { "YEREL-WIFI" })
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
        LocalSubtitleServer.ensureStarted()
        LocalSubtitleServer.addListener(localPipListener)

        pipSseClient?.stop()
        if (currentRoomCode.isNotBlank()) {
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
                        pipSpeakerText.visibility =
                            if (ev.speaker.isNotEmpty()) View.VISIBLE else View.GONE
                        pipSubtitleText.text = ev.turkishText
                    }
                }
            ).also { it.start() }
        }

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
        LocalSubtitleServer.removeListener(localPipListener)
        pipSseClient?.stop()
        super.onDestroy()
    }
}

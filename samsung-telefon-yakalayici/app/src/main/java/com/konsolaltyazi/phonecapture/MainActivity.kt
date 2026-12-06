package com.konsolaltyazi.phonecapture

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : AppCompatActivity() {

    private lateinit var localTvInput: EditText
    private lateinit var geminiKeyInput: EditText
    private lateinit var serverUrlInput: EditText
    private lateinit var roomCodeInput: EditText
    private lateinit var gameTitleInput: EditText
    private lateinit var statusText: TextView
    private lateinit var latestTurkishText: TextView

    private val qrLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents ?: return@registerForActivityResult
        parsePairUri(raw)
    }

    private val mediaProjLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            if (res.resultCode == RESULT_OK && res.data != null) {
                val intent = Intent(this, ScreenCaptureService::class.java).apply {
                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, res.resultCode)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, res.data)
                    putExtra(ScreenCaptureService.EXTRA_SERVER_URL, serverUrlInput.text.toString().trim())
                    putExtra(ScreenCaptureService.EXTRA_GEMINI_KEY, geminiKeyInput.text.toString().trim())
                    putExtra(ScreenCaptureService.EXTRA_ROOM_CODE, roomCodeInput.text.toString().trim().uppercase())
                    putExtra(ScreenCaptureService.EXTRA_LOCAL_TV, localTvInput.text.toString().trim())
                    putExtra(ScreenCaptureService.EXTRA_GAME_TITLE, gameTitleInput.text.toString().trim())
                    putExtra(ScreenCaptureService.EXTRA_GENRE, "Aksiyon RPG")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
                statusText.text = "Ekran yakalama aktif · Şimdi PS Remote Play uygulamasını açabilirsiniz."
            }
        }

    private val micPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startAudioService()
        }

    private val translationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val tr = intent?.getStringExtra("turkish").orEmpty()
            if (tr.isNotEmpty()) {
                latestTurkishText.text = tr
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        localTvInput = findViewById(R.id.localTvInput)
        geminiKeyInput = findViewById(R.id.geminiKeyInput)
        serverUrlInput = findViewById(R.id.serverUrlInput)
        roomCodeInput = findViewById(R.id.roomCodeInput)
        gameTitleInput = findViewById(R.id.gameTitleInput)
        statusText = findViewById(R.id.statusText)
        latestTurkishText = findViewById(R.id.latestTurkishText)

        val prefs = getSharedPreferences("ka_phone", MODE_PRIVATE)
        localTvInput.setText(prefs.getString("local_tv", ""))
        geminiKeyInput.setText(prefs.getString("gemini_key", ""))
        serverUrlInput.setText(prefs.getString("server_url", getString(R.string.default_server_url)))
        roomCodeInput.setText(prefs.getString("room_code", ""))
        gameTitleInput.setText(prefs.getString("game_title", "PlayStation Oyunu"))

        intent?.dataString?.let { parsePairUri(it) }

        findViewById<Button>(R.id.btnScanQr).setOnClickListener {
            val options = ScanOptions().apply {
                setPrompt("Onvo TV ekranındaki QR kodu okutun")
                setBeepEnabled(false)
                setOrientationLocked(true)
            }
            qrLauncher.launch(options)
        }

        findViewById<Button>(R.id.btnStartScreen).setOnClickListener {
            saveInputs()
            if (!validateReady()) return@setOnClickListener
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjLauncher.launch(mgr.createScreenCaptureIntent())
        }

        findViewById<Button>(R.id.btnStartAudio).setOnClickListener {
            saveInputs()
            if (!validateReady()) return@setOnClickListener
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED
            ) {
                startAudioService()
            } else {
                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }

        findViewById<Button>(R.id.btnStopAll).setOnClickListener {
            stopService(Intent(this, ScreenCaptureService::class.java))
            stopService(Intent(this, AudioCaptureService::class.java))
            statusText.text = "Yakalama durduruldu."
        }
    }

    private fun validateReady(): Boolean {
        val hasTarget = localTvInput.text.toString().trim().isNotEmpty() ||
            roomCodeInput.text.toString().trim().isNotEmpty()
        if (!hasTarget) {
            Toast.makeText(
                this,
                "Önce Onvo TV'deki QR kodu okutun veya TV IP adresini girin.",
                Toast.LENGTH_SHORT
            ).show()
            return false
        }
        val hasEngine = geminiKeyInput.text.toString().trim().isNotEmpty() ||
            serverUrlInput.text.toString().trim().isNotEmpty()
        if (!hasEngine) {
            Toast.makeText(
                this,
                "Gemini API Anahtarı veya aktif bir Sunucu Adresi girin.",
                Toast.LENGTH_SHORT
            ).show()
            return false
        }
        return true
    }

    private fun startAudioService() {
        val intent = Intent(this, AudioCaptureService::class.java).apply {
            putExtra(AudioCaptureService.EXTRA_SERVER_URL, serverUrlInput.text.toString().trim())
            putExtra(AudioCaptureService.EXTRA_GEMINI_KEY, geminiKeyInput.text.toString().trim())
            putExtra(AudioCaptureService.EXTRA_ROOM_CODE, roomCodeInput.text.toString().trim().uppercase())
            putExtra(AudioCaptureService.EXTRA_LOCAL_TV, localTvInput.text.toString().trim())
            putExtra(AudioCaptureService.EXTRA_GAME_TITLE, gameTitleInput.text.toString().trim())
            putExtra(AudioCaptureService.EXTRA_GENRE, "Aksiyon RPG")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        statusText.text = "TV sesi dinleniyor · Konuşmalar Onvo TV'ye aktarılıyor."
    }

    private fun parsePairUri(raw: String) {
        try {
            val uri = Uri.parse(raw)
            if (uri.scheme == "konsolaltyazi" && uri.host == "local") {
                val ip = uri.getQueryParameter("ip").orEmpty()
                val port = uri.getQueryParameter("port") ?: "8765"
                if (ip.isNotEmpty()) {
                    localTvInput.setText("$ip:$port")
                    saveInputs()
                    statusText.text = "Onvo TV Yerel Wi-Fi Bağlandı: $ip:$port"
                }
                return
            }

            val pair = uri.getQueryParameter("pair") ?: uri.getQueryParameter("tv")
            if (!pair.isNullOrBlank()) {
                roomCodeInput.setText(pair.uppercase())
                if (!uri.scheme.isNullOrBlank() && uri.scheme!!.startsWith("http") && !uri.host.isNullOrBlank()) {
                    serverUrlInput.setText("${uri.scheme}://${uri.authority}")
                }
                saveInputs()
                statusText.text = "TV Odası bağlandı: ${pair.uppercase()}"
            }
        } catch (_: Exception) {
        }
    }

    private fun saveInputs() {
        getSharedPreferences("ka_phone", MODE_PRIVATE).edit()
            .putString("local_tv", localTvInput.text.toString().trim())
            .putString("gemini_key", geminiKeyInput.text.toString().trim())
            .putString("server_url", serverUrlInput.text.toString().trim())
            .putString("room_code", roomCodeInput.text.toString().trim().uppercase())
            .putString("game_title", gameTitleInput.text.toString().trim())
            .apply()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(ScreenCaptureService.BROADCAST_TRANSLATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(translationReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(translationReceiver, filter)
        }
    }

    override fun onStop() {
        unregisterReceiver(translationReceiver)
        super.onStop()
    }
}

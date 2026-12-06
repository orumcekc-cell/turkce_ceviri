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
                    putExtra(ScreenCaptureService.EXTRA_ROOM_CODE, roomCodeInput.text.toString().trim().uppercase())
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

        serverUrlInput = findViewById(R.id.serverUrlInput)
        roomCodeInput = findViewById(R.id.roomCodeInput)
        gameTitleInput = findViewById(R.id.gameTitleInput)
        statusText = findViewById(R.id.statusText)
        latestTurkishText = findViewById(R.id.latestTurkishText)

        val prefs = getSharedPreferences("ka_phone", MODE_PRIVATE)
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
            if (roomCodeInput.text.toString().trim().isEmpty()) {
                Toast.makeText(this, "Önce TV QR kodunu okutun veya Oda Kodu girin.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjLauncher.launch(mgr.createScreenCaptureIntent())
        }

        findViewById<Button>(R.id.btnStartAudio).setOnClickListener {
            saveInputs()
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

    private fun startAudioService() {
        val intent = Intent(this, AudioCaptureService::class.java).apply {
            putExtra(AudioCaptureService.EXTRA_SERVER_URL, serverUrlInput.text.toString().trim())
            putExtra(AudioCaptureService.EXTRA_ROOM_CODE, roomCodeInput.text.toString().trim().uppercase())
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

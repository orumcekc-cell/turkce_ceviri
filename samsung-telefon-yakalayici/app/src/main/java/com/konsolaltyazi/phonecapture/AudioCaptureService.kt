package com.konsolaltyazi.phonecapture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.util.Base64
import androidx.core.app.NotificationCompat
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class AudioCaptureService : Service() {

    companion object {
        const val EXTRA_SERVER_URL = "server_url"
        const val EXTRA_GEMINI_KEY = "gemini_key"
        const val EXTRA_ROOM_CODE = "room_code"
        const val EXTRA_LOCAL_TV = "local_tv"
        const val EXTRA_GAME_TITLE = "game_title"
        const val EXTRA_GENRE = "genre"
        const val ACTION_STOP = "com.konsolaltyazi.phonecapture.STOP_AUDIO"
        private const val CHANNEL_ID = "konsol_phone_audio"
        private const val NOTIF_ID = 5502
    }

    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val serverUrl = intent?.getStringExtra(EXTRA_SERVER_URL).orEmpty()
        val geminiKey = intent?.getStringExtra(EXTRA_GEMINI_KEY).orEmpty()
        val roomCode = intent?.getStringExtra(EXTRA_ROOM_CODE).orEmpty()
        val localTv = intent?.getStringExtra(EXTRA_LOCAL_TV).orEmpty()
        val gameTitle = intent?.getStringExtra(EXTRA_GAME_TITLE).orEmpty()
        val genre = intent?.getStringExtra(EXTRA_GENRE).orEmpty()

        createChannel()
        startForeground(NOTIF_ID, buildNotification(localTv.ifBlank { roomCode }))

        running.set(true)
        workerThread = Thread {
            while (running.get()) {
                val outFile = File(cacheDir, "chunk_${System.currentTimeMillis()}.m4a")
                var recorder: MediaRecorder? = null
                try {
                    recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        MediaRecorder(this)
                    } else {
                        @Suppress("DEPRECATION")
                        MediaRecorder()
                    }
                    recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
                    recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    recorder.setAudioSamplingRate(16000)
                    recorder.setAudioEncodingBitRate(32000)
                    recorder.setOutputFile(outFile.absolutePath)
                    recorder.prepare()
                    recorder.start()

                    var peakAmp = 0
                    val startMs = System.currentTimeMillis()
                    while (running.get() && System.currentTimeMillis() - startMs < 3600) {
                        val amp = recorder.maxAmplitude
                        if (amp > peakAmp) peakAmp = amp
                        Thread.sleep(150)
                    }

                    recorder.stop()
                    recorder.release()
                    recorder = null

                    if (running.get() && peakAmp > 700 && outFile.exists() && outFile.length() > 1000) {
                        val bytes = outFile.readBytes()
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        val output = TranslationApiClient.translateAudioAndBroadcast(
                            serverUrl = serverUrl,
                            geminiApiKey = geminiKey,
                            roomCode = roomCode,
                            localTvTarget = localTv,
                            audioBase64 = b64,
                            mimeType = "audio/mp4",
                            gameTitle = gameTitle,
                            genre = genre
                        )
                        if (output != null) {
                            sendBroadcast(Intent(ScreenCaptureService.BROADCAST_TRANSLATION).apply {
                                setPackage(packageName)
                                putExtra("turkish", output.turkishTranslation)
                                putExtra("original", output.originalText)
                            })
                        }
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                } finally {
                    try {
                        recorder?.release()
                    } catch (_: Exception) {
                    }
                    outFile.delete()
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        return START_NOT_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Ses Çeviri Dinleyici",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(target: String): Notification {
        val stopIntent = Intent(this, AudioCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            3,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("KonsolAltyazı Ses Dinleme Aktif")
            .setContentText("TV sesi Onvo TV ($target) hedefine çevriliyor")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Durdur", stopPending)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running.set(false)
        workerThread?.interrupt()
        super.onDestroy()
    }
}

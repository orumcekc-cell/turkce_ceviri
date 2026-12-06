package com.konsolaltyazi.phonecapture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.Base64
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class ScreenCaptureService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_SERVER_URL = "server_url"
        const val EXTRA_GEMINI_KEY = "gemini_key"
        const val EXTRA_ROOM_CODE = "room_code"
        const val EXTRA_LOCAL_TV = "local_tv"
        const val EXTRA_GAME_TITLE = "game_title"
        const val EXTRA_GENRE = "genre"
        const val ACTION_STOP = "com.konsolaltyazi.phonecapture.STOP_SCREEN"
        const val BROADCAST_TRANSLATION = "com.konsolaltyazi.phonecapture.TRANSLATION"
        private const val CHANNEL_ID = "konsol_phone_screen"
        private const val NOTIF_ID = 5501
    }

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var prevSamplePixels: IntArray? = null
    private var lastOriginal: String = ""

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            running.set(false)
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val resultData: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        val serverUrl = intent?.getStringExtra(EXTRA_SERVER_URL).orEmpty()
        val geminiKey = intent?.getStringExtra(EXTRA_GEMINI_KEY).orEmpty()
        val roomCode = intent?.getStringExtra(EXTRA_ROOM_CODE).orEmpty()
        val localTv = intent?.getStringExtra(EXTRA_LOCAL_TV).orEmpty()
        val gameTitle = intent?.getStringExtra(EXTRA_GAME_TITLE).orEmpty()
        val genre = intent?.getStringExtra(EXTRA_GENRE).orEmpty()

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        createChannel()
        startForeground(NOTIF_ID, buildNotification(localTv.ifBlank { roomCode }))

        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = mgr.getMediaProjection(resultCode, resultData)
        mediaProjection?.registerCallback(projectionCallback, android.os.Handler(android.os.Looper.getMainLooper()))

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val width = (metrics.widthPixels / 2).coerceAtLeast(640)
        val height = (metrics.heightPixels / 2).coerceAtLeast(360)

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "KonsolAltyaziCapture",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )

        running.set(true)
        workerThread = Thread {
            while (running.get()) {
                try {
                    Thread.sleep(1900)
                    processLatestFrame(serverUrl, geminiKey, roomCode, localTv, gameTitle, genre)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        return START_NOT_STICKY
    }

    private fun processLatestFrame(
        serverUrl: String,
        geminiKey: String,
        roomCode: String,
        localTv: String,
        gameTitle: String,
        genre: String
    ) {
        val reader = imageReader ?: return
        val image = reader.acquireLatestImage() ?: return
        var fullBitmap: Bitmap? = null
        var cropped: Bitmap? = null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width

            fullBitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            fullBitmap.copyPixelsFromBuffer(buffer)

            val cropX = (image.width * 0.08f).toInt()
            val cropY = (image.height * 0.66f).toInt()
            val cropW = (image.width * 0.84f).toInt().coerceAtLeast(64)
            val cropH = (image.height * 0.29f).toInt().coerceAtLeast(32)
            cropped = Bitmap.createBitmap(fullBitmap, cropX, cropY, cropW, cropH)

            if (!hasSignificantDiff(cropped)) return

            val baos = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

            val output = TranslationApiClient.translateFrameAndBroadcast(
                serverUrl = serverUrl,
                geminiApiKey = geminiKey,
                roomCode = roomCode,
                localTvTarget = localTv,
                imageBase64 = b64,
                gameTitle = gameTitle,
                genre = genre,
                previousOriginal = lastOriginal
            )

            if (output != null && output.originalText != lastOriginal) {
                lastOriginal = output.originalText
                sendBroadcast(Intent(BROADCAST_TRANSLATION).apply {
                    setPackage(packageName)
                    putExtra("turkish", output.turkishTranslation)
                    putExtra("original", output.originalText)
                })
            }
        } finally {
            cropped?.recycle()
            fullBitmap?.recycle()
            image.close()
        }
    }

    private fun hasSignificantDiff(bmp: Bitmap): Boolean {
        val scaled = Bitmap.createScaledBitmap(bmp, 48, 20, false)
        val pixels = IntArray(48 * 20)
        scaled.getPixels(pixels, 0, 48, 0, 0, 48, 20)
        scaled.recycle()

        val prev = prevSamplePixels
        prevSamplePixels = pixels
        if (prev == null || prev.size != pixels.size) return true

        var deltaSum = 0L
        for (i in pixels.indices) {
            val c1 = pixels[i]
            val c2 = prev[i]
            deltaSum += abs(((c1 shr 16) and 0xFF) - ((c2 shr 16) and 0xFF))
            deltaSum += abs(((c1 shr 8) and 0xFF) - ((c2 shr 8) and 0xFF))
            deltaSum += abs((c1 and 0xFF) - (c2 and 0xFF))
        }
        val avg = deltaSum.toDouble() / (pixels.size * 3.0 * 255.0)
        return avg >= 0.016
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Ekran Çeviri Yakalayıcı",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(target: String): Notification {
        val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("KonsolAltyazı Telefon Ekranı Aktif")
            .setContentText("PS Remote Play alt bandı Onvo TV ($target) hedefine aktarılıyor")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Durdur", stopPending)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running.set(false)
        workerThread?.interrupt()
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        super.onDestroy()
    }
}

package com.konsolaltyazi.tvoverlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat

class OverlayService : Service() {

    companion object {
        const val EXTRA_SERVER_URL = "server_url"
        const val EXTRA_ROOM_CODE = "room_code"
        const val EXTRA_FONT_SP = "font_sp"
        const val ACTION_STOP = "com.konsolaltyazi.tvoverlay.STOP"
        private const val CHANNEL_ID = "konsol_altyazi_overlay"
        private const val NOTIF_ID = 4821
    }

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var speakerView: TextView? = null
    private var subtitleView: TextView? = null
    private var sseClient: SseClient? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val localListener: (SubtitleEvent) -> Unit = { ev ->
        mainHandler.post {
            showSubtitle(ev)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val serverUrl = intent?.getStringExtra(EXTRA_SERVER_URL).orEmpty()
        val roomCode = intent?.getStringExtra(EXTRA_ROOM_CODE).orEmpty()
        val fontSp = intent?.getFloatExtra(EXTRA_FONT_SP, 26f) ?: 26f

        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification(roomCode.ifBlank { "Wi-Fi" }))

        LocalSubtitleServer.ensureStarted()
        LocalSubtitleServer.addListener(localListener)

        setupOverlayWindow(fontSp)

        sseClient?.stop()
        sseClient = null
        if (serverUrl.isNotBlank() && roomCode.isNotBlank() && roomCode != "YEREL-WIFI") {
            sseClient = SseClient(
                serverUrl = serverUrl,
                roomCode = roomCode,
                onStatus = { status ->
                    mainHandler.post {
                        if (subtitleView?.text.isNullOrBlank()) {
                            speakerView?.text = status
                            speakerView?.visibility = View.VISIBLE
                        }
                    }
                },
                onSubtitle = { ev ->
                    mainHandler.post { showSubtitle(ev) }
                }
            ).also { it.start() }
        }

        return START_STICKY
    }

    private fun showSubtitle(ev: SubtitleEvent) {
        if (ev.speaker.isNotEmpty()) {
            speakerView?.text = ev.speaker
            speakerView?.visibility = View.VISIBLE
        } else {
            speakerView?.visibility = View.GONE
        }
        subtitleView?.text = ev.turkishText
    }

    private fun setupOverlayWindow(fontSp: Float) {
        if (overlayView != null) return

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.overlay_subtitle, null)

        speakerView = view.findViewById(R.id.overlaySpeaker)
        subtitleView = view.findViewById(R.id.overlaySubtitle)
        subtitleView?.textSize = fontSp
        val ip = LocalSubtitleServer.getLocalIpAddress()
        speakerView?.text = "Yerel Wi-Fi Hazır · $ip:${LocalSubtitleServer.PORT}"
        subtitleView?.text = ""

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 48
        }

        try {
            windowManager?.addView(view, params)
            overlayView = view
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "KonsolAltyazı Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(label: String): Notification {
        val stopIntent = Intent(this, OverlayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("KonsolAltyazı TV Aktif")
            .setContentText("$label üzerinden Türkçe altyazılar dinleniyor")
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Durdur", stopPending)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        LocalSubtitleServer.removeListener(localListener)
        sseClient?.stop()
        sseClient = null
        overlayView?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        super.onDestroy()
    }
}

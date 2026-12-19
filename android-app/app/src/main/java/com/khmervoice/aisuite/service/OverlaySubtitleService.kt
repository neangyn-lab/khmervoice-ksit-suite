package com.khmervoice.aisuite.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.util.TypedValue
import android.view.*
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

class OverlaySubtitleService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: LinearLayout
    private lateinit var tvOriginal: TextView
    private lateinit var tvTranslated: TextView
    private lateinit var btnSourceLang: TextView
    private lateinit var btnTargetLang: TextView
    private lateinit var btnSwapLang: TextView
    private lateinit var btnListenToggle: TextView
    private lateinit var layoutParams: WindowManager.LayoutParams

    private val langCodes = listOf("KM", "EN", "ZH", "JA", "KO", "TH", "VI", "LO", "MY", "ID", "MS", "TL")
    private var sourceIdx = 2 // ZH
    private var targetIdx = 0 // KM
    private var isListening = true

    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f

    companion object {
        const val CHANNEL_ID = "khmer_live_subtitles_channel"
        const val ACTION_UPDATE_TEXT = "ACTION_UPDATE_TEXT"
        const val ACTION_SET_LANG_PAIR = "ACTION_SET_LANG_PAIR"
        const val ACTION_STOP = "ACTION_STOP"
        const val EXTRA_ORIGINAL = "extra_original"
        const val EXTRA_TRANSLATED = "extra_translated"
        const val EXTRA_LANG_PAIR = "extra_lang_pair"
        var isRunning = false
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                1001,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(1001, notification)
        }
        setupFloatingOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_TEXT -> {
                if (::tvOriginal.isInitialized) {
                    tvOriginal.text = intent.getStringExtra(EXTRA_ORIGINAL) ?: ""
                }
                if (::tvTranslated.isInitialized) {
                    tvTranslated.text = intent.getStringExtra(EXTRA_TRANSLATED) ?: ""
                }
            }
            ACTION_SET_LANG_PAIR -> {
                val pair = intent.getStringExtra(EXTRA_LANG_PAIR) ?: ""
                val parts = pair.split("→").map { it.trim().uppercase() }
                if (parts.size == 2) {
                    val sIdx = langCodes.indexOf(parts[0])
                    val tIdx = langCodes.indexOf(parts[1])
                    if (sIdx >= 0) sourceIdx = sIdx
                    if (tIdx >= 0) targetIdx = tIdx
                    if (::btnSourceLang.isInitialized) btnSourceLang.text = "${langCodes[sourceIdx]} ▾"
                    if (::btnTargetLang.isInitialized) btnTargetLang.text = "${langCodes[targetIdx]} ▾"
                }
            }
        }
        return START_STICKY
    }

    private fun setupFloatingOverlay() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 180
        }

        overlayView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 20, 28, 24)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B8121212"))
                cornerRadius = 32f
            }
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        btnSourceLang = TextView(this).apply {
            text = "${langCodes[sourceIdx]} ▾"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(18, 8, 18, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#44FFFFFF"))
                cornerRadius = 40f
            }
            setOnClickListener {
                sourceIdx = (sourceIdx + 1) % langCodes.size
                text = "${langCodes[sourceIdx]} ▾"
            }
        }

        btnSwapLang = TextView(this).apply {
            text = " ⇄ "
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(10, 4, 10, 4)
            setOnClickListener {
                val tmp = sourceIdx
                sourceIdx = targetIdx
                targetIdx = tmp
                btnSourceLang.text = "${langCodes[sourceIdx]} ▾"
                btnTargetLang.text = "${langCodes[targetIdx]} ▾"
            }
        }

        btnTargetLang = TextView(this).apply {
            text = "${langCodes[targetIdx]} ▾"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(18, 8, 18, 8)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#550EA5E9"))
                cornerRadius = 40f
            }
            setOnClickListener {
                targetIdx = (targetIdx + 1) % langCodes.size
                text = "${langCodes[targetIdx]} ▾"
            }
        }

        btnListenToggle = TextView(this).apply {
            text = " ● Mic ▂▄▆ "
            setTextColor(Color.parseColor("#4ADE80"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(14, 6, 10, 6)
            setOnClickListener {
                isListening = !isListening
                text = if (isListening) " ● Mic ▂▄▆ " else " ○ Paused "
                setTextColor(Color.parseColor(if (isListening) "#4ADE80" else "#94A3B8"))
                tvOriginal.text = if (isListening) "Listening to audio..." else "Paused"
                tvTranslated.text = if (isListening) "កំពុងស្តាប់..." else "បានផ្អាកបណ្តោះអាសន្ន"
            }
        }

        val spacer = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
        val btnClose = TextView(this).apply {
            text = "✕"
            setTextColor(Color.LTGRAY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(16, 4, 8, 4)
            setOnClickListener { stopSelf() }
        }

        topBar.addView(btnSourceLang)
        topBar.addView(btnSwapLang)
        topBar.addView(btnTargetLang)
        topBar.addView(btnListenToggle)
        topBar.addView(spacer)
        topBar.addView(btnClose)

        tvOriginal = TextView(this).apply {
            text = "Listening to system audio..."
            setTextColor(Color.parseColor("#D0D0D0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, 14, 0, 6)
            maxLines = 2
        }

        tvTranslated = TextView(this).apply {
            text = "កំពុងស្តាប់សំឡេងក្នុងប្រព័ន្ធ..."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            maxLines = 3
        }

        overlayView.addView(topBar)
        overlayView.addView(tvOriginal)
        overlayView.addView(tvTranslated)

        overlayView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x; initialY = layoutParams.y
                    initialTouchX = event.rawX; initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    layoutParams.x = initialX + (event.rawX - initialTouchX).toInt()
                    layoutParams.y = initialY + (event.rawY - initialTouchY).toInt()
                    windowManager.updateViewLayout(overlayView, layoutParams)
                    true
                }
                else -> false
            }
        }

        windowManager.addView(overlayView, layoutParams)
    }

    private fun buildNotification(): Notification {
        val stopPending = PendingIntent.getService(
            this, 0,
            Intent(this, OverlaySubtitleService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Khmer Live Subtitles Active")
            .setContentText("កំពុងបកប្រែសំឡេងផ្ទាល់...")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Khmer Live Subtitles", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        if (::overlayView.isInitialized) {
            try {
                windowManager.removeView(overlayView)
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}


package com.khmervoice.aisuite

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.khmervoice.aisuite.service.OverlaySubtitleService
import com.khmervoice.aisuite.translation.LanguagePackManager
import com.khmervoice.aisuite.update.AppUpdateManager

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val languagePackManager = LanguagePackManager()
    private val appUpdateManager = AppUpdateManager()
    private var speechRecognizer: SpeechRecognizer? = null
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = fileUploadCallback ?: return@registerForActivityResult
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        callback.onReceiveValue(uris)
        fileUploadCallback = null
    }

    private val runtimePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        if (Settings.canDrawOverlays(this)) {
            startOverlayService()
        } else {
            Toast.makeText(
                this,
                "Please allow 'Display over other apps' for floating live subtitles.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestInitialPermissions()

        val root = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#020617"))
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#020617"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            }
            addJavascriptInterface(AndroidBridge(), "AndroidBridge")
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread { request.grant(request.resources) }
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    fileUploadCallback?.onReceiveValue(null)
                    fileUploadCallback = filePathCallback
                    return try {
                        val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                            type = "audio/*"
                        }
                        fileChooserLauncher.launch(intent)
                        true
                    } catch (e: Exception) {
                        fileUploadCallback = null
                        false
                    }
                }
            }
        }

        val overlayToggle = TextView(this).apply {
            text = "Overlay Subtitles"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(32, 18, 32, 18)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC0EA5E9"))
                cornerRadius = 999f
            }
            setOnClickListener {
                toggleSystemOverlay()
            }
        }

        val buttonParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply {
            setMargins(0, 0, 32, 48)
        }

        root.addView(webView)
        root.addView(overlayToggle, buttonParams)
        setContentView(root)

        val vercelUrl = BuildConfig.VERCEL_APP_URL.trim()
        val hasVercelUrl = vercelUrl.startsWith("http") && !vercelUrl.contains("<PASTE_")
        webView.loadUrl(if (hasVercelUrl) vercelUrl else "file:///android_asset/index.html")
        // Silent background check for newer APK releases
        appUpdateManager.checkForUpdates(this, manual = false)
    }

    private fun requestInitialPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            runtimePermissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun toggleSystemOverlay() {
        if (OverlaySubtitleService.isRunning) {
            stopService(Intent(this, OverlaySubtitleService::class.java))
            Toast.makeText(this, "Floating subtitles stopped", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
        } else {
            startOverlayService()
        }
    }

    private fun startOverlayService() {
        val intent = Intent(this, OverlaySubtitleService::class.java)
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "Floating subtitles active", Toast.LENGTH_SHORT).show()
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun toggleOverlay() {
            runOnUiThread { toggleSystemOverlay() }
        }

        @JavascriptInterface
        fun updateOverlayText(original: String, translated: String) {
            if (!OverlaySubtitleService.isRunning) return
            val intent = Intent(this@MainActivity, OverlaySubtitleService::class.java).apply {
                action = OverlaySubtitleService.ACTION_UPDATE_TEXT
                putExtra(OverlaySubtitleService.EXTRA_ORIGINAL, original)
                putExtra(OverlaySubtitleService.EXTRA_TRANSLATED, translated)
            }
            startService(intent)
        }

        @JavascriptInterface
        fun setOverlayLangPair(pair: String) {
            if (!OverlaySubtitleService.isRunning) return
            val intent = Intent(this@MainActivity, OverlaySubtitleService::class.java).apply {
                action = OverlaySubtitleService.ACTION_SET_LANG_PAIR
                putExtra(OverlaySubtitleService.EXTRA_LANG_PAIR, pair)
            }
            startService(intent)
        }

        private fun emitLog(level: String, tag: String, message: String) {
            val safe = message.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", "")
            runOnUiThread {
                if (this@MainActivity::webView.isInitialized) {
                    webView.evaluateJavascript("window.onNativeLog && window.onNativeLog('$level','$tag','$safe')", null)
                }
            }
        }

        @JavascriptInterface
        fun downloadLanguagePack(langCode: String) {
            emitLog("INFO", "MLKIT", "Starting download for pack: $langCode")
            languagePackManager.prepareTranslator(
                sourceLangTag = "en",
                targetLangTag = langCode,
                onReady = {
                    emitLog("INFO", "MLKIT", "Offline pack ready: $langCode")
                    Toast.makeText(this@MainActivity, "Offline pack ready: $langCode", Toast.LENGTH_SHORT).show()
                },
                onError = { err ->
                    emitLog("ERROR", "MLKIT", "Pack $langCode failed: ${err.message}")
                    Toast.makeText(this@MainActivity, err.message ?: "Pack fallback active", Toast.LENGTH_SHORT).show()
                }
            )
        }

        private var downloadAllRunning = false

        @JavascriptInterface
        fun downloadAllLanguagePacks() {
            if (downloadAllRunning) {
                emitLog("INFO", "MLKIT", "Download All already in progress — ignoring duplicate tap")
                return
            }
            downloadAllRunning = true
            emitLog("INFO", "MLKIT", "Starting sequential download of all offline packs")
            languagePackManager.downloadAllOfflinePacks(
                onOverallProgress = { completed, total, lang ->
                    emitLog("INFO", "MLKIT", "Queue $completed/$total ($lang)")
                },
                onComplete = { ok, fallback ->
                    downloadAllRunning = false
                    emitLog("INFO", "MLKIT", "Completed: $ok ready, $fallback fallback/online")
                    Toast.makeText(
                        this@MainActivity,
                        "Downloaded $ok packs ($fallback online/ONNX fallback)",
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
        }

        private var keepContinuousListening = false
        private var currentPreferOffline = true
        private val offlineUnsupportedLangs = mutableSetOf<String>()
        private var activeSessionId = 0
        private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

        private fun startSpeechInternal(langTag: String, preferOffline: Boolean, allowRetryOnline: Boolean) {
            if (!SpeechRecognizer.isRecognitionAvailable(this@MainActivity)) {
                emitLog("ERROR", "SPEECH", "On-device SpeechRecognizer unavailable on this device")
                Toast.makeText(this@MainActivity, "SpeechRecognizer unavailable", Toast.LENGTH_SHORT).show()
                return
            }
            val effectiveOffline = preferOffline && (langTag !in offlineUnsupportedLangs)
            keepContinuousListening = true
            currentPreferOffline = effectiveOffline
            val mySessionId = ++activeSessionId

            emitLog("INFO", "SPEECH", "Starting SpeechRecognizer lang=$langTag (preferOffline=$effectiveOffline)")
            try {
                speechRecognizer?.cancel()
            } catch (_: Exception) {}

            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this@MainActivity)
            }

            speechRecognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (mySessionId != activeSessionId) return
                    emitLog("INFO", "SPEECH", "Ready for speech ($langTag, offline=$effectiveOffline)")
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) {
                    if (mySessionId != activeSessionId) return
                    val hint = when (error) {
                        12 -> "ERROR_LANGUAGE_NOT_SUPPORTED"
                        13 -> "ERROR_LANGUAGE_UNAVAILABLE"
                        11 -> "ERROR_SERVER_DISCONNECTED"
                        9 -> "ERROR_INSUFFICIENT_PERMISSIONS"
                        7 -> "ERROR_NO_MATCH"
                        6 -> "ERROR_SPEECH_TIMEOUT"
                        else -> "ERROR_CODE_$error"
                    }
                    // Cache unsupported offline languages so future taps skip code=12 immediately
                    if (effectiveOffline && (error == 12 || error == 13)) {
                        offlineUnsupportedLangs.add(langTag)
                        emitLog("INFO", "SPEECH", "Cached $langTag as online-only; switching to preferOffline=false")
                        if (allowRetryOnline) {
                            mainHandler.postDelayed({
                                if (mySessionId == activeSessionId && keepContinuousListening) {
                                    startSpeechInternal(langTag, preferOffline = false, allowRetryOnline = false)
                                }
                            }, 200)
                            return
                        }
                    }
                    // Continuous Telegram-style restart on harmless silence/no-match errors
                    if (keepContinuousListening && (error == 6 || error == 7)) {
                        mainHandler.postDelayed({
                            if (mySessionId == activeSessionId && keepContinuousListening) {
                                startSpeechInternal(langTag, currentPreferOffline, allowRetryOnline = false)
                            }
                        }, 250)
                        return
                    }
                    emitLog("ERROR", "SPEECH", "SpeechRecognizer $hint (code=$error, lang=$langTag, offline=$effectiveOffline)")
                    if (error == 11 && keepContinuousListening) {
                        // Recreate recognizer cleanly once on server disconnect
                        mainHandler.postDelayed({
                            if (mySessionId == activeSessionId && keepContinuousListening) {
                                try { speechRecognizer?.destroy() } catch (_: Exception) {}
                                speechRecognizer = null
                                startSpeechInternal(langTag, currentPreferOffline, allowRetryOnline = false)
                            }
                        }, 400)
                        return
                    }
                    val safeHint = "Speech error ($hint)"
                    runOnUiThread {
                        if (this@MainActivity::webView.isInitialized) {
                            webView.evaluateJavascript("window.onNativeSpeechError && window.onNativeSpeechError('$safeHint',$error)", null)
                        }
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) {
                    if (mySessionId != activeSessionId) return
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                    val safe = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ")
                    webView.evaluateJavascript("window.onNativeSpeechPartial && window.onNativeSpeechPartial('$safe')", null)
                }
                override fun onResults(results: Bundle?) {
                    if (mySessionId != activeSessionId) return
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                    val safe = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ")
                    webView.evaluateJavascript("window.onNativeSpeechResult && window.onNativeSpeechResult('$safe')", null)
                    if (keepContinuousListening) {
                        mainHandler.postDelayed({
                            if (mySessionId == activeSessionId && keepContinuousListening) {
                                startSpeechInternal(langTag, currentPreferOffline, allowRetryOnline = false)
                            }
                        }, 150)
                    }
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag.ifBlank { "km-KH" })
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, effectiveOffline)
            }
            speechRecognizer?.startListening(intent)
        }

        @JavascriptInterface
        fun startNativeLiveSpeech(langTag: String) {
            runOnUiThread {
                val preferOff = langTag !in offlineUnsupportedLangs
                startSpeechInternal(langTag, preferOffline = preferOff, allowRetryOnline = true)
            }
        }

        @JavascriptInterface
        fun stopNativeLiveSpeech() {
            keepContinuousListening = false
            activeSessionId++
            runOnUiThread {
                try { speechRecognizer?.stopListening() } catch (_: Exception) {}
                try { speechRecognizer?.cancel() } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun getAppVersion(): String = "v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})"

        @JavascriptInterface
        fun getAppVersionCode(): Int = BuildConfig.VERSION_CODE

        @JavascriptInterface
        fun checkForUpdates() {
            runOnUiThread { appUpdateManager.checkForUpdates(this@MainActivity, manual = true) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        speechRecognizer?.destroy()
        speechRecognizer = null
        languagePackManager.close()
        appUpdateManager.cancel()
    }

    override fun onBackPressed() {
        if (this::webView.isInitialized) {
            // Safely close any open in-app modal (e.g. Language Packs) before popping history or exiting
            webView.evaluateJavascript(
                "(function(){var ms=['packsModal','settingsModal','historyModal'];for(var i=0;i<ms.length;i++){var el=document.getElementById(ms[i]);if(el&&!el.classList.contains('hidden')){el.classList.add('hidden');return 'closed';}}return 'none';})()"
            ) { result ->
                if (result == "\"closed\"") return@evaluateJavascript
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    @Suppress("DEPRECATION")
                    super.onBackPressed()
                }
            }
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }
}


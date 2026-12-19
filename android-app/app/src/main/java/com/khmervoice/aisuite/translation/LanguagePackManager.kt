package com.khmervoice.aisuite.translation

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class TranslationBackend {
    ML_KIT_OFFLINE,
    ONLINE_OR_SHERPA_ONNX_FALLBACK
}

data class LanguagePackInfo(
    val code: String,
    val displayName: String,
    val backend: TranslationBackend
)

class LanguagePackManager {
    private var translator: Translator? = null
    // SupervisorJob keeps active downloads alive safely even when the user presses Back
    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private val FALLBACK_ONLY_CODES = setOf("lo", "my")

        val SUPPORTED_PACKS: List<LanguagePackInfo> = listOf(
            pack("km", "Khmer (ភាសាខ្មែរ)"),
            pack("en", "English"),
            pack("zh", "Chinese (中文)"),
            pack("ja", "Japanese (日本語)"),
            pack("ko", "Korean (한국어)"),
            pack("th", "Thai (ไทย)"),
            pack("vi", "Vietnamese (Tiếng Việt)"),
            pack("lo", "Lao (ລາວ)"),
            pack("my", "Burmese (မြန်မာ)"),
            pack("id", "Indonesian (Bahasa Indonesia)"),
            pack("ms", "Malay (Bahasa Melayu)"),
            pack("tl", "Tagalog / Filipino")
        )

        private fun pack(code: String, displayName: String): LanguagePackInfo {
            val hasMlKit = code !in FALLBACK_ONLY_CODES && TranslateLanguage.fromLanguageTag(code) != null
            return LanguagePackInfo(
                code = code,
                displayName = displayName,
                backend = if (hasMlKit) TranslationBackend.ML_KIT_OFFLINE
                else TranslationBackend.ONLINE_OR_SHERPA_ONNX_FALLBACK
            )
        }

        fun getPackInfo(code: String): LanguagePackInfo? =
            SUPPORTED_PACKS.find { it.code.equals(code, ignoreCase = true) }
    }

    /**
     * Non-blocking download on SupervisorJob() + Dispatchers.IO with timeout & progress callback.
     */
    fun prepareTranslator(
        sourceLangTag: String = "zh",
        targetLangTag: String = "km",
        onProgress: ((Int) -> Unit)? = null,
        onReady: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        downloadScope.launch {
            try {
                onProgress?.let { withContext(Dispatchers.Main) { it(10) } }
                val resolvedSource = TranslateLanguage.fromLanguageTag(sourceLangTag)
                val resolvedTarget = TranslateLanguage.fromLanguageTag(targetLangTag)

                if (resolvedSource == null || resolvedTarget == null) {
                    val missing = if (resolvedSource == null) sourceLangTag else targetLangTag
                    throw UnsupportedOperationException(
                        "Language '$missing' uses Online / Sherpa-ONNX fallback (not bundled in ML Kit Translate 17.0.3)."
                    )
                }

                val options = TranslatorOptions.Builder()
                    .setSourceLanguage(resolvedSource)
                    .setTargetLanguage(resolvedTarget)
                    .build()

                translator?.close()
                val client = Translation.getClient(options)
                translator = client
                val conditions = DownloadConditions.Builder().build()

                onProgress?.let { withContext(Dispatchers.Main) { it(35) } }
                withTimeout(45_000L) {
                    suspendCancellableCoroutine<Unit> { cont ->
                        client.downloadModelIfNeeded(conditions)
                            .addOnSuccessListener { if (cont.isActive) cont.resume(Unit) }
                            .addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
                    }
                }
                onProgress?.let { withContext(Dispatchers.Main) { it(100) } }
                withContext(Dispatchers.Main) { onReady() }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onError(e) }
            }
        }
    }

    /**
     * Sequentially queues and downloads all supported offline ML Kit packs on a background IO scope.
     */
    fun downloadAllOfflinePacks(
        onOverallProgress: (completed: Int, total: Int, currentLang: String) -> Unit,
        onComplete: (succeeded: Int, fallbackOnly: Int) -> Unit
    ) {
        downloadScope.launch {
            val total = SUPPORTED_PACKS.size
            var succeeded = 0
            var fallbackCount = 0
            SUPPORTED_PACKS.forEachIndexed { idx, info ->
                withContext(Dispatchers.Main) { onOverallProgress(idx, total, info.code) }
                if (info.backend == TranslationBackend.ONLINE_OR_SHERPA_ONNX_FALLBACK || info.code == "en") {
                    fallbackCount++
                    return@forEachIndexed
                }
                try {
                    val target = TranslateLanguage.fromLanguageTag(info.code) ?: return@forEachIndexed
                    val options = TranslatorOptions.Builder()
                        .setSourceLanguage(TranslateLanguage.ENGLISH)
                        .setTargetLanguage(target)
                        .build()
                    val client = Translation.getClient(options)
                    withTimeout(45_000L) {
                        suspendCancellableCoroutine<Unit> { cont ->
                            client.downloadModelIfNeeded(DownloadConditions.Builder().build())
                                .addOnSuccessListener { if (cont.isActive) cont.resume(Unit) }
                                .addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
                        }
                    }
                    client.close()
                    succeeded++
                } catch (_: Exception) {
                    fallbackCount++
                }
            }
            withContext(Dispatchers.Main) {
                onOverallProgress(total, total, "done")
                onComplete(succeeded, fallbackCount)
            }
        }
    }

    fun translateOffline(text: String, onResult: (String) -> Unit) {
        translator?.translate(text)?.addOnSuccessListener { onResult(it) }
    }

    fun close() {
        translator?.close()
        translator = null
    }
}

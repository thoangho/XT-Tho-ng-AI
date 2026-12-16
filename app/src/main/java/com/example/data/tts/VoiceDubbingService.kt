package com.example.data.tts

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.model.DubbingConfig
import com.example.data.network.TranslationService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import com.aistudio.dubstudio.vmqxrt.tts.EdgeTTSEngine
import com.aistudio.dubstudio.vmqxrt.tts.NeuralVoice

class VoiceDubbingService(private val context: Context) {
    private val TAG = "VoiceDubbingService"

    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private var ttsInitFailed = false
    private var isVietnameseSupported = false
    private var ttsInitError: String? = null

    var onDuckingChange: ((isDucking: Boolean) -> Unit)? = null

    private var ttsInitStarted = false

    init {
        Handler(Looper.getMainLooper()).post {
            ensureTtsInitStarted()
        }
    }

    private fun ensureTtsInitStarted() {
        if (ttsInitStarted) return
        ttsInitStarted = true
        initTts()
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val viLocale = Locale.forLanguageTag("vi-VN")
                    val result = tts?.setLanguage(viLocale)
                    isVietnameseSupported = (result != TextToSpeech.LANG_MISSING_DATA &&
                            result != TextToSpeech.LANG_NOT_SUPPORTED)
                    isInitialized = true
                    if (!isVietnameseSupported) {
                        ttsInitError = "Thiết bị chưa cài gói giọng Tiếng Việt (mã $result)"
                    }

                    // Tối ưu thông số phát âm mặc định cho tiếng Việt:
                    // Đặt tốc độ setSpeechRate(0.9f) giúp nhịp đọc chậm rãi, rõ dấu; Pitch 1.0f tự nhiên truyền cảm
                    tts?.setSpeechRate(0.9f)
                    tts?.setPitch(1.0f)
                    Log.d(TAG, "TTS initialized. Vietnamese supported: $isVietnameseSupported, speechRate: 0.9f")
                } else {
                    ttsInitFailed = true
                    ttsInitError = "Khởi tạo Android TTS thất bại (mã $status)"
                    Log.e(TAG, "TTS initialization failed with code $status")
                }
            }
        } catch (e: Exception) {
            ttsInitFailed = true
            ttsInitError = e.localizedMessage ?: "Không thể khởi tạo Android TTS"
            Log.e(TAG, "TTS init exception: $ttsInitError", e)
        }

        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                onDuckingChange?.invoke(true)
            }

            override fun onDone(utteranceId: String?) {
                onDuckingChange?.invoke(false)
            }

            override fun onError(utteranceId: String?) {
                onDuckingChange?.invoke(false)
            }
        })
    }

    /**
     * Tính toán speechRateDynamic dựa trên nhịp điệu tiếng Việt tự nhiên (baseRate = 0.9f)
     * Đảm bảo câu đọc chậm rãi, đủ thời gian phát âm tròn vành rõ chữ và nhấn nhá ngữ điệu.
     */
    fun calculateDynamicSpeechRate(
        vietnameseText: String,
        segmentDurationMs: Long,
        baseRate: Float = 0.9f,
        factor: Float = 0.30f
    ): Float {
        if (segmentDurationMs <= 0L) return baseRate
        val durationSec = (segmentDurationMs.toFloat() / 1000f).coerceAtLeast(0.5f)
        val sanitized = TranslationService.sanitizeForTts(vietnameseText)
        val words = sanitized.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val vietnameseWordsCount = words.size.coerceAtLeast(1)

        // Tính toán tốc độ đọc động: Cân đối giữa thời lượng câu và số âm tiết tiếng Việt
        val speechRateDynamic = (vietnameseWordsCount.toFloat() / durationSec) * factor
        // Giới hạn trong khoảng thong thả [0.80f..1.30f], giúp giữ nhịp đều, rõ dấu tiếng Việt
        return (speechRateDynamic * baseRate).coerceIn(0.80f, 1.30f)
    }

    /**
     * Tinh chỉnh Voice Tone & Pitch / SpeechRate cho từng giọng đọc tiếng Việt đa dạng:
     * - Quang Anh: Trẻ trung, tươi sáng, truyền cảm
     * - Gia Khiêm: Trầm ấm, điện ảnh, thuyết minh phim
     * - Dung Lồng Tiếng: Lồng tiếng diễn cảm, biến hóa drama & hoạt hình
     * - Adam: Hiện đại, công nghệ, dứt khoát
     * - Khánh Vy: Hoạt bát, năng động, review du lịch & ẩm thực, MC
     * - Bảo Anh: Ngọt ngào, dịu dàng, tâm sự, podcast lãng mạn
     * - Chi Mai: Thanh lịch, nhẹ nhàng, trong trẻo, đọc sách
     * - Kim Oanh: Trưởng thành, ấm áp, sâu lắng, tài liệu & lịch sử
     * - Nam Minh: Rõ ràng, đĩnh đạc, quảng cáo & hành động
     * - Hoài Mỹ: Chuẩn mực, mượt mà, kể chuyện & review
     * - Mai Phương: Miền Nam nhẹ nhàng, duyên dáng, mộc mạc
     */
    fun applyVoiceConfig(config: DubbingConfig, dynamicRate: Float? = null) {
        val engine = tts ?: return
        val voiceId = config.voiceId.lowercase()
        val voiceName = config.voiceName.lowercase()

        val isMale = config.isMale ||
                voiceId.contains("nam") || voiceName.contains("nam") ||
                voiceId.contains("quang") || voiceName.contains("quang") ||
                voiceId.contains("khiem") || voiceName.contains("khiêm") ||
                voiceId.contains("adam") || voiceName.contains("adam")

        try {
            // Lựa chọn Voice tiếng Việt phù hợp từ hệ thống Android TTS
            val availableVoices = engine.voices
            if (!availableVoices.isNullOrEmpty()) {
                val targetVoice = if (isMale) {
                    availableVoices.firstOrNull { v ->
                        v.locale.language == "vi" && (v.name.contains("male", ignoreCase = true) || v.name.contains("gft", ignoreCase = true))
                    } ?: availableVoices.firstOrNull { it.locale.language == "vi" && !it.name.contains("female", ignoreCase = true) }
                } else {
                    availableVoices.firstOrNull { v ->
                        v.locale.language == "vi" && (v.name.contains("female", ignoreCase = true) || v.name.contains("sfb", ignoreCase = true))
                    } ?: availableVoices.firstOrNull { it.locale.language == "vi" }
                }
                if (targetVoice != null) {
                    engine.voice = targetVoice
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Custom voice assignment: ${e.message}")
        }

        // Tinh chỉnh âm sắc (Pitch) & nhịp điệu (Rate) đặc trưng rõ rệt cho từng giọng đọc
        val basePitchModifier: Float
        val baseRateModifier: Float

        when {
            // 1. Gia Khiêm: Nam trầm ấm, điện ảnh, thuyết minh phim (trầm nhất)
            voiceName.contains("khiêm") || voiceId.contains("khiem") -> {
                basePitchModifier = 0.63f
                baseRateModifier = 0.86f
            }
            // 2. Nam Minh: Nam đĩnh đạc, rõ ràng, thời sự, quảng cáo
            voiceName.contains("nam minh") || voiceId.contains("namminh") -> {
                basePitchModifier = 0.70f
                baseRateModifier = 0.90f
            }
            // 3. Adam: Nam hiện đại, công nghệ, dứt khoát
            voiceName.contains("adam") || voiceId.contains("adam") -> {
                basePitchModifier = 0.75f
                baseRateModifier = 0.94f
            }
            // 4. Quang Anh: Nam trẻ trung, tươi sáng, truyền cảm
            voiceName.contains("quang anh") || voiceId.contains("quanganh") -> {
                basePitchModifier = 0.80f
                baseRateModifier = 0.98f
            }

            // 5. Kim Oanh: Nữ trưởng thành, ấm áp, sâu lắng, tài liệu & lịch sử
            voiceName.contains("oanh") || voiceId.contains("oanh") -> {
                basePitchModifier = 0.92f
                baseRateModifier = 0.86f
            }
            // 6. Bảo Anh: Nữ ngọt ngào, dịu dàng, tâm sự, podcast lãng mạn
            voiceName.contains("bảo anh") || voiceId.contains("baoanh") -> {
                basePitchModifier = 0.98f
                baseRateModifier = 0.88f
            }
            // 7. Hoài Mỹ: Nữ truyền cảm, mượt mà chuẩn mực
            voiceName.contains("hoài mỹ") || voiceId.contains("hoaimy") -> {
                basePitchModifier = 1.05f
                baseRateModifier = 0.92f
            }
            // 8. Mai Phương: Nữ miền Nam nhẹ nhàng, duyên dáng, mộc mạc
            voiceName.contains("phương") || voiceId.contains("phuong") -> {
                basePitchModifier = 1.10f
                baseRateModifier = 0.94f
            }
            // 9. Chi Mai: Nữ thanh lịch, nhẹ nhàng, trong trẻo, đọc sách
            voiceName.contains("chi mai") || voiceId.contains("chimai") -> {
                basePitchModifier = 1.15f
                baseRateModifier = 0.92f
            }
            // 10. Dung Lồng Tiếng: Nữ biến hóa, biểu cảm phim ảnh & hoạt hình
            voiceName.contains("dung") || voiceId.contains("dung") -> {
                basePitchModifier = 1.23f
                baseRateModifier = 0.97f
            }
            // 11. Khánh Vy: Nữ năng động, hoạt bát, review du lịch & ẩm thực, MC
            voiceName.contains("khánh vy") || voiceId.contains("khanhvy") -> {
                basePitchModifier = 1.32f
                baseRateModifier = 1.04f
            }
            else -> {
                basePitchModifier = if (isMale) 0.70f else 1.05f
                baseRateModifier = 0.92f
            }
        }

        // Tốc độ phát âm: Kết hợp giữa config.speechRate (chuẩn 0.9f) và baseRateModifier của từng giọng
        val userRate = dynamicRate ?: config.speechRate
        val effectiveRate = (userRate * baseRateModifier).coerceIn(0.65f, 1.45f)

        // Cao độ phát âm: Kết hợp giữa config.pitch (chuẩn 1.0f) và basePitchModifier của từng giọng
        // Dải pitch rộng [0.55f..1.50f] đảm bảo phân biệt rõ rệt giữa nam trầm (0.63f) và nữ cao/MC (1.32f)
        val effectivePitch = (basePitchModifier * config.pitch).coerceIn(0.55f, 1.50f)

        engine.setPitch(effectivePitch)
        engine.setSpeechRate(effectiveRate)
    }

    /**
     * Preview single sentence aloud using Edge-TTS Neural Voice, falling back to Android TTS only if available.
     * Reports real error via [onError] if both Edge-TTS and Android TTS fail.
     */
    fun speakText(
        text: String,
        config: DubbingConfig,
        durationMs: Long = 0L,
        onError: ((String) -> Unit)? = null
    ) {
        val sanitized = TranslationService.sanitizeForTts(text)
        if (sanitized.isBlank()) return
        ensureTtsInitStarted()

        val neuralVoice = NeuralVoice.fromId(config.voiceId)
        CoroutineScope(Dispatchers.Main).launch {
            val previewRes = EdgeTTSEngine.previewVoiceWithResult(context, sanitized, neuralVoice)
            if (previewRes.isFailure) {
                val edgeErr = previewRes.exceptionOrNull()?.localizedMessage ?: "Không kết nối được Edge-TTS"
                val engine = tts
                if (engine != null && isInitialized) {
                    val dynamicRate = if (durationMs > 0L) calculateDynamicSpeechRate(text, durationMs, config.speechRate) else null
                    applyVoiceConfig(config, dynamicRate)
                    val params = Bundle().apply {
                        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, config.dubVoiceVolume)
                    }
                    val speakStatus = engine.speak(sanitized, TextToSpeech.QUEUE_FLUSH, params, "preview_${UUID.randomUUID()}")
                    if (speakStatus != TextToSpeech.SUCCESS) {
                        onError?.invoke("Nghe thử giọng đọc thất bại: Edge-TTS ($edgeErr); Android TTS (mã lỗi $speakStatus).")
                    }
                } else {
                    val androidReason = ttsInitError ?: "Android TTS chưa sẵn sàng hoặc chưa cài giọng đọc"
                    onError?.invoke("Nghe thử giọng đọc thất bại: Edge-TTS ($edgeErr); $androidReason.")
                }
            }
        }
    }

    fun stopSpeaking() {
        EdgeTTSEngine.stopPreview()
        tts?.stop()
        onDuckingChange?.invoke(false)
    }

    /**
     * Tạo file lồng tiếng TTS theo lô (Batch Processing - 10 câu/lô):
     * - Chạy trên Background Thread (Dispatchers.IO)
     * - Cập nhật tiến trình % thời gian thực và thông báo từng lô
     * - Giải phóng RAM (System.gc()) và nghỉ ngắn (delay) sau mỗi lô để ngăn đơ app / văng app trên video dài 3 phút+
     */
    suspend fun synthesizeSegmentsInBatches(
        segments: List<SubtitleSegment>,
        config: DubbingConfig,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): List<Pair<SubtitleSegment, File>> = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) return@withContext emptyList()

        val activeSegments = segments.filter { it.vietnameseText.isNotBlank() }
        if (activeSegments.isEmpty()) return@withContext emptyList()

        val batchSize = 15
        val batches = activeSegments.chunked(batchSize)
        val totalBatches = batches.size
        val totalCount = activeSegments.size
        val results = mutableListOf<Pair<SubtitleSegment, File>>()
        val failedDetails = mutableListOf<String>()

        var processed = 0

        batches.forEachIndexed { bIndex, batch ->
            val batchNum = bIndex + 1
            batch.forEach { seg ->
                kotlin.coroutines.coroutineContext.ensureActive()
                val durationMs = (seg.endTimeMs - seg.startTimeMs).coerceAtLeast(500L)
                val audioResult = synthesizeSegmentWithResult(
                    text = seg.vietnameseText,
                    config = config,
                    segmentId = seg.id,
                    durationMs = durationMs
                )

                val audioFile = audioResult.getOrNull()
                if (audioFile != null && audioFile.exists() && audioFile.length() > 44L) {
                    results.add(seg to audioFile)
                } else {
                    val reason = audioResult.exceptionOrNull()?.localizedMessage
                        ?: audioResult.exceptionOrNull()?.message
                        ?: "Tệp âm thanh rỗng hoặc không tồn tại"
                    val sentenceNumber = if (seg.indexNumber > 0) seg.indexNumber else (processed + 1)
                    val snippet = seg.vietnameseText.trim().take(35)
                    failedDetails.add("Câu #$sentenceNumber (\"$snippet\"): $reason")
                }

                processed++
                val pct = (processed.toFloat() / totalCount.toFloat()).coerceIn(0.05f, 0.98f)
                val percentInt = (pct * 100).toInt()
                onProgress(pct, "Đang tạo lồng tiếng $processed/$totalCount câu ($percentInt%) - Lô $batchNum/$totalBatches")
            }

            // Giải phóng RAM sau mỗi lô
            System.gc()
            delay(80L)
        }

        if (failedDetails.isNotEmpty()) {
            throw IllegalStateException(
                "Tạo giọng đọc thất bại ở ${failedDetails.size}/$totalCount câu:\n• " +
                    failedDetails.joinToString("\n• ")
            )
        }

        onProgress(1.0f, "Hoàn tất tạo lồng tiếng 100% cho $totalCount câu thoại!")
        results
    }

    /**
     * Synthesizes audio to an actual file on disk for a subtitle segment.
     * Tries Edge-TTS Neural Voice first, then real Android native TextToSpeech.
     * Returns null if ALL real TTS engines fail (never fabricates sine-wave audio).
     */
    suspend fun synthesizeSegmentToFile(
        text: String,
        config: DubbingConfig,
        segmentId: Long,
        durationMs: Long = 0L
    ): File? = synthesizeSegmentWithResult(text, config, segmentId, durationMs).getOrNull()

    suspend fun synthesizeSegmentWithResult(
        text: String,
        config: DubbingConfig,
        segmentId: Long,
        durationMs: Long = 0L
    ): Result<File> = withContext(Dispatchers.IO) {
        val sanitized = TranslationService.sanitizeForTts(text)
        if (sanitized.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Nội dung câu thoại bị rỗng."))
        }

        val cacheDir = File(context.cacheDir, "dubbing_audio")
        if (!cacheDir.exists()) cacheDir.mkdirs()

        // 1. Nguồn thật #1: EdgeTTSEngine Neural Voice (.mp3)
        val neuralVoice = NeuralVoice.fromId(config.voiceId)
        val edgeOutputFile = File(cacheDir, "dub_seg_${segmentId}_${config.voiceId}.mp3")
        if (edgeOutputFile.exists() && edgeOutputFile.length() > 1024) {
            return@withContext Result.success(edgeOutputFile)
        }

        val edgeResult = EdgeTTSEngine.generateTtsToFileWithResult(sanitized, neuralVoice, edgeOutputFile)
        if (edgeResult.isSuccess && edgeOutputFile.exists() && edgeOutputFile.length() > 1024) {
            return@withContext Result.success(edgeOutputFile)
        }
        val edgeError = edgeResult.exceptionOrNull()?.localizedMessage ?: "Không thể kết nối Edge-TTS"

        // 2. Nguồn thật #2 (Dự phòng): Android Native TextToSpeech (.wav)
        val outputFile = File(cacheDir, "dub_seg_${segmentId}_${config.voiceId}.wav")
        if (outputFile.exists() && outputFile.length() > 44) {
            return@withContext Result.success(outputFile)
        } else if (outputFile.exists()) {
            outputFile.delete()
        }

        // Wait for TTS engine to initialize if still starting
        ensureTtsInitStarted()
        var waitInit = 0
        while (!isInitialized && !ttsInitFailed && waitInit < 3000) {
            delay(100)
            waitInit += 100
        }

        if (tts != null && isInitialized) {
            val dynamicRate = if (durationMs > 0L) calculateDynamicSpeechRate(text, durationMs, config.speechRate) else null

            for (attempt in 1..3) {
                val success = kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                    synthesizeToFileInternal(sanitized, config, outputFile, dynamicRate)
                } ?: false

                var waitFlush = 0
                while (success && (!outputFile.exists() || outputFile.length() <= 44) && waitFlush < 800) {
                    delay(50)
                    waitFlush += 50
                }

                if (success && outputFile.exists() && outputFile.length() > 44) {
                    Log.d(TAG, "Android TTS file synthesized: ${outputFile.name} (${outputFile.length()} bytes)")
                    return@withContext Result.success(outputFile)
                }
                if (outputFile.exists()) outputFile.delete()
                delay(200L * attempt)
            }
        }

        val androidError = when {
            tts == null -> "Android TTS không khả dụng trên thiết bị"
            !isInitialized -> ttsInitError ?: "Android TTS chưa khởi tạo xong"
            !isVietnameseSupported -> ttsInitError ?: "Thiết bị chưa hỗ trợ gói giọng đọc Tiếng Việt"
            else -> "Android TTS tổng hợp tệp WAV thất bại hoặc tệp rỗng"
        }

        val finalError = "Mọi nguồn TTS thật đều thất bại. Edge-TTS: [$edgeError]; Android TTS: [$androidError]."
        Log.e(TAG, finalError)
        Result.failure(IllegalStateException(finalError))
    }

    private suspend fun synthesizeToFileInternal(
        text: String,
        config: DubbingConfig,
        outputFile: File,
        dynamicRate: Float? = null
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val engine = tts
        if (engine == null || !isInitialized) {
            continuation.resume(false)
            return@suspendCancellableCoroutine
        }

        applyVoiceConfig(config, dynamicRate)
        val utteranceId = "synth_${System.currentTimeMillis()}"

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}

            override fun onDone(id: String?) {
                if (id == utteranceId && continuation.isActive) {
                    continuation.resume(true)
                }
            }

            override fun onError(id: String?) {
                if (id == utteranceId && continuation.isActive) {
                    continuation.resume(false)
                }
            }
        })

        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, config.dubVoiceVolume)
        }

        val result = engine.synthesizeToFile(text, params, outputFile, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            if (continuation.isActive) continuation.resume(false)
        }
    }

    /**
     * Garbage collection & cache cleanup: deletes all temp dubbing files
     */
    fun clearTempAudioFiles() {
        try {
            val cacheDir = File(context.cacheDir, "dubbing_audio")
            if (cacheDir.exists()) {
                cacheDir.listFiles()?.forEach { it.delete() }
            }
            Log.d(TAG, "Temp audio files cleared.")
        } catch (e: Exception) {
            Log.w(TAG, "Error clearing temp audio files: ${e.message}")
        }
    }

    fun release() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}

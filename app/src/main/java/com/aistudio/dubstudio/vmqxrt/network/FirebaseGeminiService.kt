package com.aistudio.dubstudio.vmqxrt.network

import android.util.Log
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.video.AudioExtractorHelper
import com.example.data.model.SubtitleRoi
import com.example.data.video.VideoFrameExtractor
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File

/**
 * FirebaseGeminiService - Tầng xử lý Gemini AI qua Firebase AI Logic (`Firebase.ai`) + App Check.
 * - Model chính: `gemini-4-hydrogen` (ThinkingLevel.LOW, timeout 25s)
 * - Model dự phòng tự động: `gemini-3.5-flash-lite` (ThinkingLevel.MINIMAL, timeout 35s)
 * - Chỉ chuyển model dự phòng khi gặp lỗi tạm thời (timeout, 429/quota, 503/504);
 *   không che giấu lỗi 400/401/403 hoặc App Check.
 */
object FirebaseGeminiService {
    private const val TAG = "FirebaseGeminiService"
    private const val PRIMARY_MODEL_NAME = "gemini-4-hydrogen"
    private const val FALLBACK_MODEL_NAME = "gemini-3.5-flash-lite"
    private const val PRIMARY_TIMEOUT_MS = 25_000L
    private const val FALLBACK_TIMEOUT_MS = 35_000L

    private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
    private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
    private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
        "unavailable",
        "overloaded",
        "high demand",
        "resource exhausted",
        "resource_exhausted",
        "quota",
        "rate limit",
        "too many requests",
        "deadline exceeded"
    )

    private val subtitleSegmentSchema = Schema.obj(
        properties = mapOf(
            "segments" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "start" to Schema.integer(description = "Start time in milliseconds"),
                        "end" to Schema.integer(description = "End time in milliseconds"),
                        "zh" to Schema.string(description = "Original spoken line in source language"),
                        "vi" to Schema.string(description = "Natural Vietnamese dubbing translation")
                    )
                ),
                description = "Chronological list of spoken subtitle segments"
            )
        )
    )

    private val batchTranslationSchema = Schema.obj(
        properties = mapOf(
            "translations" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "id" to Schema.integer(description = "Segment ID from input"),
                        "vi" to Schema.string(description = "Natural Vietnamese dubbing translation")
                    )
                ),
                description = "Translated subtitle lines matching input IDs"
            )
        )
    )

    private val visualExtractionSchema = Schema.obj(
        properties = mapOf(
            "items" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "start_ms" to Schema.integer(description = "Start timestamp in milliseconds"),
                        "end_ms" to Schema.integer(description = "End timestamp in milliseconds"),
                        "type" to Schema.string(description = "Must be one of: phụ đề, tiêu đề, ngày giờ, chú thích"),
                        "text" to Schema.string(description = "Exact original text shown in video. Use [?] for unclear characters.")
                    )
                ),
                description = "All text items visible in the frames, merged when repeated consecutively"
            )
        )
    )

    private val audioAsrStage2Schema = Schema.obj(
        properties = mapOf(
            "segments" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "start_ms" to Schema.integer(description = "Start time in milliseconds relative to this audio clip"),
                        "end_ms" to Schema.integer(description = "End time in milliseconds relative to this audio clip"),
                        "text" to Schema.string(description = "Exact original spoken Chinese text. Use [?] if unclear.")
                    )
                ),
                description = "Spoken Chinese speech segments inside this audio clip"
            )
        )
    )

    private val stage3GlossarySchema = Schema.obj(
        properties = mapOf(
            "terms" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "original" to Schema.string(description = "Exact proper name, place name, or law name in original Chinese text"),
                        "vietnamese" to Schema.string(description = "Consistent Vietnamese translation to use across the entire video"),
                        "category" to Schema.string(description = "Must be one of: Tên riêng, Địa danh, Tên luật")
                    )
                ),
                description = "Unified glossary of proper names, places, and law names"
            )
        )
    )

    private val stage3BatchTranslationSchema = Schema.obj(
        properties = mapOf(
            "items" to Schema.array(
                items = Schema.obj(
                    properties = mapOf(
                        "id" to Schema.integer(description = "Segment ID from input"),
                        "vi" to Schema.string(description = "Natural, proofread Vietnamese translation, max 2 lines (30-35 chars/line), ~3 words/sec, graphic violence softened, exact numbers/facts preserved"),
                        "softened_changes" to Schema.array(
                            items = Schema.obj(
                                properties = mapOf(
                                    "original" to Schema.string(description = "Original harsh/violent wording before softening"),
                                    "softened" to Schema.string(description = "Softened Vietnamese wording used in 'vi'")
                                )
                            ),
                            description = "List of softened violent/bloody terms on this line (empty array if none)"
                        )
                    )
                ),
                description = "Translated, softened, condensed, and proofread Stage 3 rows"
            )
        )
    )

    data class Stage3BatchTranslationItem(
        val vietnameseText: String,
        val softenedChanges: List<SoftenedTermChange> = emptyList()
    )

    private fun buildTextModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.2f
                topP = 0.8f
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun buildSubtitleModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.2f
                topP = 0.8f
                maxOutputTokens = 8192
                responseMimeType = "application/json"
                responseSchema = subtitleSegmentSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun buildBatchTranslationModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.2f
                topP = 0.8f
                maxOutputTokens = 4096
                responseMimeType = "application/json"
                responseSchema = batchTranslationSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun buildVisualExtractionModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.1f
                topP = 0.8f
                maxOutputTokens = 8192
                responseMimeType = "application/json"
                responseSchema = visualExtractionSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun buildAudioAsrStage2Model(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.1f
                topP = 0.8f
                maxOutputTokens = 8192
                responseMimeType = "application/json"
                responseSchema = audioAsrStage2Schema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryTextModel by lazy {
        buildTextModel(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }
    private val fallbackTextModel by lazy {
        buildTextModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private val primarySubtitleModel by lazy {
        buildSubtitleModel(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }
    private val fallbackSubtitleModel by lazy {
        buildSubtitleModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private val primaryBatchTranslationModel by lazy {
        buildBatchTranslationModel(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }
    private val fallbackBatchTranslationModel by lazy {
        buildBatchTranslationModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private val primaryVisualExtractionModel by lazy {
        buildVisualExtractionModel(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }
    private val fallbackVisualExtractionModel by lazy {
        buildVisualExtractionModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private fun buildStage3GlossaryModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.1f
                topP = 0.8f
                maxOutputTokens = 4096
                responseMimeType = "application/json"
                responseSchema = stage3GlossarySchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun buildStage3TranslationModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.2f
                topP = 0.8f
                maxOutputTokens = 8192
                responseMimeType = "application/json"
                responseSchema = stage3BatchTranslationSchema
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryAudioAsrStage2Model by lazy {
        buildAudioAsrStage2Model(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }
    private val fallbackAudioAsrStage2Model by lazy {
        buildAudioAsrStage2Model(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private val primaryStage3GlossaryModel by lazy {
        buildStage3GlossaryModel(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }
    private val fallbackStage3GlossaryModel by lazy {
        buildStage3GlossaryModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private val primaryStage3TranslationModel by lazy {
        buildStage3TranslationModel(PRIMARY_MODEL_NAME, ThinkingLevel.LOW)
    }
    private val fallbackStage3TranslationModel by lazy {
        buildStage3TranslationModel(FALLBACK_MODEL_NAME, ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model ($PRIMARY_MODEL_NAME) timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back to $FALLBACK_MODEL_NAME", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model ($PRIMARY_MODEL_NAME) hit transient error; falling back to $FALLBACK_MODEL_NAME", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    /**
     * Dịch một câu thoại đơn lẻ sang tiếng Việt tự nhiên cho lồng tiếng.
     */
    suspend fun translateSingleLine(
        chineseText: String,
        videoTitle: String = "",
        videoCategory: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val prompt = """
            Bạn là chuyên gia dịch thuật và lồng tiếng video ngắn sang Tiếng Việt cho ứng dụng Rexth.

            [Thông tin ngữ cảnh video]
            - Tiêu đề video: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn"}
            - Thể loại/Chủ đề: ${if (videoCategory.isNotBlank()) videoCategory else "Đời sống, giải trí, tin tức"}

            [Yêu cầu dịch thuật chuẩn xác]
            1. Dịch câu thoại Tiếng Trung thật tự nhiên, sát nghĩa ngữ cảnh, chuẩn văn phong lồng tiếng Việt Nam.
            2. KHÔNG bỏ sót bất kỳ câu thoại ngắn nào (kể cả từ cảm thán, tiếng đệm: 哇, 对, 走, 真的, 等等, 绝了, 尝尝, 好吃, 厉害).
            3. Giữ chính xác số liệu, số người, thời gian, địa điểm và tên riêng.
            4. Chỉ trả về DUY NHẤT câu dịch Tiếng Việt, không giải thích hay mở ngoặc.

            Câu thoại gốc: $chineseText
        """.trimIndent()

        try {
            val text = runWithFallback(primaryTextModel, fallbackTextModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString().trim()
            }
            if (text.isNotBlank()) {
                Result.success(text)
            } else {
                Result.failure(IllegalStateException("Gemini trả về kết quả rỗng."))
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Single translation timed out after fallback", e)
            Result.failure(Exception("Dịch thuật quá thời gian chờ. Vui lòng thử lại.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI single translation failed", e)
            Result.failure(e)
        }
    }

    /**
     * Dịch hàng loạt phân đoạn phụ đề sang tiếng Việt với Structured JSON Output (`responseSchema`).
     */
    suspend fun translateBatch(
        segments: List<SubtitleSegment>,
        videoTitle: String = "",
        videoCategory: String = ""
    ): Result<Map<Int, String>> = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) return@withContext Result.success(emptyMap())

        val inputLines = segments.mapIndexed { idx, seg ->
            "{\"id\": ${idx + 1}, \"zh\": ${JSONObject.quote(seg.originalChinese.trim())}}"
        }.joinToString(",\n")

        val prompt = """
            Bạn là chuyên gia dịch thuật và lồng tiếng video ngắn sang Tiếng Việt cho ứng dụng Rexth.

            [Ngữ cảnh video]
            - Tiêu đề: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn"}
            - Chủ đề: ${if (videoCategory.isNotBlank()) videoCategory else "Đời sống, giải trí, tin tức"}

            [Yêu cầu dịch thuật hàng loạt]
            1. Dịch toàn bộ các câu thoại Tiếng Trung sang Tiếng Việt, giữ đúng trường "id".
            2. Chuẩn văn phong lồng tiếng Việt Nam (tự nhiên, ngắn gọn, đúng nhịp nói).
            3. KHÔNG bỏ sót bất kỳ câu ngắn nào (kể cả câu cảm thán: 哇, 对, 走, 真的, 绝了, 好吃...).
            4. Giữ chính xác số lượng, thời gian, địa điểm và tên riêng.

            Dữ liệu cần dịch:
            [$inputLines]
        """.trimIndent()

        try {
            val jsonString = runWithFallback(primaryBatchTranslationModel, fallbackBatchTranslationModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonString.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Gemini trả về JSON dịch rỗng."))
            }

            val root = JSONObject(jsonString)
            val translationsArray = root.getJSONArray("translations")
            val resultMap = mutableMapOf<Int, String>()
            for (i in 0 until translationsArray.length()) {
                val obj = translationsArray.getJSONObject(i)
                val id = obj.optInt("id", -1)
                val vi = obj.optString("vi", "").trim()
                if (id > 0 && vi.isNotBlank()) {
                    resultMap[id] = vi
                }
            }
            Result.success(resultMap)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Batch translation timed out after fallback", e)
            Result.failure(Exception("Dịch thuật hàng loạt quá thời gian chờ.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI batch translation failed", e)
            Result.failure(e)
        }
    }

    /**
     * Bóc tách âm thanh (Multimodal Audio -> Phụ đề + Dịch tiếng Việt) bằng Firebase AI Logic.
     * Từ chối an toàn nếu tệp vượt quá 18MB thay vì cắt byte làm hỏng cấu trúc tệp.
     */
    suspend fun transcribeAndTranslateAudio(
        audioFile: File,
        videoTitle: String = "",
        projectId: String = ""
    ): Result<List<SubtitleSegment>> = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() < 1000) {
            return@withContext Result.failure(IllegalArgumentException("Tệp âm thanh không hợp lệ hoặc rỗng."))
        }

        val maxInlineBytes = 18L * 1024L * 1024L
        if (audioFile.length() > maxInlineBytes) {
            val fileMb = audioFile.length() / (1024 * 1024)
            return@withContext Result.failure(
                IllegalArgumentException(
                    "Tệp âm thanh quá lớn (${fileMb}MB, giới hạn 18MB/lượt). Hãy dùng video ngắn hơn hoặc chờ bản cập nhật chia đoạn tự động."
                )
            )
        }

        val audioBytes = try {
            audioFile.readBytes()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read audio file", e)
            return@withContext Result.failure(e)
        }

        val mimeType = when {
            audioFile.name.endsWith(".wav", ignoreCase = true) -> "audio/wav"
            audioFile.name.endsWith(".mp3", ignoreCase = true) -> "audio/mp3"
            audioFile.name.endsWith(".aac", ignoreCase = true) -> "audio/aac"
            else -> "audio/mp4"
        }

        val prompt = """
            Bạn là Chuyên gia Bóc tách Âm thanh (Speech-to-Text) và Dịch thuật Video tiếng Trung sang tiếng Việt cho ứng dụng Rexth.
            Tiêu đề video: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn"}
            Nhiệm vụ:
            1. Lắng nghe toàn bộ lời thoại trong đoạn âm thanh được cung cấp.
            2. Chia nhỏ thành từng câu thoại tự nhiên ngắn gọn (khoảng 3-10 giây mỗi câu).
            3. Xác định chính xác mốc thời gian bắt đầu (start) và kết thúc (end) theo đơn vị MILI-GIÂY (milliseconds, số nguyên).
            4. Trích xuất câu thoại gốc tiếng Trung (hoặc ngôn ngữ gốc) vào trường "zh".
            5. Dịch câu thoại đó sang tiếng Việt tự nhiên, giữ chính xác số người, thời gian, địa điểm và tên riêng vào trường "vi".
        """.trimIndent()

        try {
            val multimodalContent = content {
                inlineData(audioBytes, mimeType)
                text(prompt)
            }
            val jsonString = runWithFallback(primarySubtitleModel, fallbackSubtitleModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(multimodalContent).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonString.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Gemini trả về dữ liệu phụ đề rỗng."))
            }

            val root = JSONObject(jsonString)
            val array = root.getJSONArray("segments")
            val parsed = mutableListOf<SubtitleSegment>()

            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val start = obj.optLong("start", 0L)
                val end = obj.optLong("end", start + 1500L)
                val zh = obj.optString("zh", "").trim()
                val vi = obj.optString("vi", "").trim()

                if (zh.isNotBlank() || vi.isNotBlank()) {
                    parsed.add(
                        SubtitleSegment(
                            projectId = projectId,
                            indexNumber = i + 1,
                            startTimeMs = start,
                            endTimeMs = if (end > start) end else start + 1200L,
                            originalChinese = zh.ifBlank { "..." },
                            vietnameseText = vi.ifBlank { zh },
                            isApproved = true,
                            isEdited = false
                        )
                    )
                }
            }

            val sorted = parsed.sortedBy { it.startTimeMs }
            if (sorted.isEmpty()) {
                Result.failure(IllegalStateException("Không tìm thấy lời thoại trong tệp âm thanh."))
            } else {
                Result.success(sorted)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Audio transcription timed out after fallback", e)
            Result.failure(Exception("Bóc tách âm thanh quá thời gian chờ.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI audio transcription failed", e)
            Result.failure(e)
        }
    }

    /**
     * Giai đoạn 2 - Đọc toàn bộ chữ trên lô khung hình (1 hình/giây) bằng AI thị giác.
     * Phân loại rõ: phụ đề / tiêu đề / ngày giờ / chú thích. Chữ không rõ ghi [?].
     */
    suspend fun extractVisualTextFromFrameBatch(
        frames: List<VideoFrameExtractor.ExtractedFrameData>,
        roi: SubtitleRoi,
        videoTitle: String = ""
    ): Result<List<SubtitleExtractionMerger.RawExtractedTextItem>> = withContext(Dispatchers.IO) {
        if (frames.isEmpty()) return@withContext Result.success(emptyList())

        val totalBytes = frames.sumOf { it.fullFrameJpeg.size + (it.roiCropJpeg?.size ?: 0) }
        val maxInlineBytes = 18L * 1024L * 1024L
        if (totalBytes > maxInlineBytes) {
            return@withContext Result.failure(
                IllegalArgumentException("Lô khung hình vượt quá giới hạn 18MB (${totalBytes / (1024 * 1024)}MB).")
            )
        }

        val normRoi = roi.normalized()
        val firstTs = frames.first().timestampMs
        val lastTs = frames.last().timestampMs
        val promptHeader = """
            Bạn là hệ thống OCR thị giác chính xác cao cho ứng dụng Rexth (đọc chữ trên video ngắn tiếng Trung).
            Tiêu đề video: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn"}
            Khoảng thời gian của lô khung hình này: từ ${firstTs}ms đến ${lastTs}ms (1 khung hình/giây).
            Vùng khoanh phụ đề gốc của người dùng (tọa độ chuẩn hóa): trái=${(normRoi.left * 100).toInt()}%, trên=${(normRoi.top * 100).toInt()}%, phải=${(normRoi.right * 100).toInt()}%, dưới=${(normRoi.bottom * 100).toInt()}%.

            Nhiệm vụ bắt buộc:
            1. Đọc TẤT CẢ chữ xuất hiện trên mỗi khung hình (cả trong ảnh toàn cảnh lẫn ảnh phóng to vùng khoanh phụ đề gốc). KHÔNG ĐƯỢC BỎ SÓT đoạn chữ nào.
            2. Phân loại chính xác trường "type" chỉ dùng đúng 1 trong 4 nhãn sau:
               - "phụ đề": chữ thoại chính (ưu tiên đặc biệt chữ nằm trong vùng khoanh phụ đề gốc).
               - "tiêu đề": tiêu đề video, banner đầu mục lớn, tên chủ đề.
               - "ngày giờ": mốc ngày, tháng, năm, giờ giấc hiển thị trên màn hình.
               - "chú thích": chữ giải thích phụ, nhãn tên, địa điểm, ghi chú, tên luật/điều khoản.
            3. Giữ nguyên văn CHỮ GỐC trên hình (không dịch sang tiếng Việt ở bước này). Giữ chính xác số lượng, số người, thời gian, địa điểm, tên luật.
            4. QUY TẮC TRUNG THỰC BẮT BUỘC: Bất kỳ chữ nào bị mờ, che khuất, cắt mất nét hoặc không chắc chắn 100% thì BẮT BUỘC ghi "[?]" tại đúng vị trí đó (ví dụ: "今天[?]来" hoặc "[?]"). Tuyệt đối không tự đoán.
            5. Nếu cùng một dòng chữ xuất hiện liên tiếp qua nhiều khung hình trong lô này, hãy gộp thành 1 mục với "start_ms" là mốc khung hình đầu tiên thấy nó và "end_ms" là mốc khung hình cuối cùng thấy nó + 1000.
        """.trimIndent()

        try {
            val multimodalContent = content {
                text(promptHeader)
                for (frame in frames) {
                    text("Khung hình t=${frame.timestampMs}ms:")
                    inlineData(frame.fullFrameJpeg, "image/jpeg")
                    frame.roiCropJpeg?.let { cropBytes ->
                        text("Ảnh phóng to vùng phụ đề gốc tại t=${frame.timestampMs}ms:")
                        inlineData(cropBytes, "image/jpeg")
                    }
                }
            }

            val jsonString = runWithFallback(primaryVisualExtractionModel, fallbackVisualExtractionModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(multimodalContent).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }

            if (jsonString.isBlank()) {
                return@withContext Result.failure(IllegalStateException("AI thị giác trả về kết quả rỗng."))
            }

            val root = JSONObject(jsonString)
            val array = root.optJSONArray("items") ?: return@withContext Result.success(emptyList())
            val extracted = mutableListOf<SubtitleExtractionMerger.RawExtractedTextItem>()

            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val rawStart = obj.optLong("start_ms", firstTs).coerceIn(firstTs, lastTs + 1000L)
                val rawEnd = obj.optLong("end_ms", rawStart + 1000L).coerceAtLeast(rawStart + 900L)
                val type = SubtitleSegment.normalizeTextType(obj.optString("type", SubtitleSegment.TEXT_TYPE_SUBTITLE))
                val text = obj.optString("text", "").trim()
                if (text.isNotBlank()) {
                    extracted.add(
                        SubtitleExtractionMerger.RawExtractedTextItem(
                            startTimeMs = rawStart,
                            endTimeMs = rawEnd,
                            textType = type,
                            originalText = text,
                            source = SubtitleSegment.SOURCE_VISUAL
                        )
                    )
                }
            }
            Result.success(extracted)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Visual OCR batch timed out after fallback", e)
            Result.failure(Exception("Đọc chữ trên hình quá thời gian chờ.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Visual OCR batch failed", e)
            Result.failure(e)
        }
    }

    /**
     * Giai đoạn 2 - Nhận dạng giọng nói tiếng Trung nguyên văn theo từng đoạn âm thanh ngắn (<= 25s).
     * Giọng không rõ ghi [?]. Đoạn chỉ có nhạc nền trả về danh sách rỗng thay vì bịa lời.
     */
    suspend fun transcribeChineseAudioChunk(
        chunk: AudioExtractorHelper.AudioChunkFile,
        videoTitle: String = ""
    ): Result<List<SubtitleExtractionMerger.RawExtractedTextItem>> = withContext(Dispatchers.IO) {
        if (!chunk.file.exists() || chunk.file.length() < 1024L) {
            return@withContext Result.success(emptyList())
        }

        val maxInlineBytes = 18L * 1024L * 1024L
        if (chunk.file.length() > maxInlineBytes) {
            return@withContext Result.failure(
                IllegalArgumentException("Đoạn âm thanh #${chunk.index + 1} vượt quá giới hạn 18MB.")
            )
        }

        val audioBytes = try {
            chunk.file.readBytes()
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        val chunkDurationMs = (chunk.endTimeMs - chunk.startTimeMs).coerceAtLeast(1000L)
        val prompt = """
            Bạn là hệ thống nhận dạng giọng nói tiếng Trung (Chinese ASR) chính xác cao cho ứng dụng Rexth.
            Tiêu đề video: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn"}
            Thời lượng đoạn âm thanh này: ${chunkDurationMs}ms (bắt đầu tại 0ms của đoạn).

            Nhiệm vụ bắt buộc:
            1. Nghe toàn bộ giọng nói tiếng Trung trong đoạn âm thanh (kể cả câu ngắn, cảm thán). KHÔNG bỏ sót lời thoại.
            2. Ghi lại nguyên văn chữ gốc tiếng Trung (hoặc ngôn ngữ nói thật trong đoạn) vào trường "text". Không dịch sang tiếng Việt.
            3. Ghi chính xác mốc bắt đầu "start_ms" và kết thúc "end_ms" (tính theo mili-giây từ đầu đoạn 0..${chunkDurationMs}).
            4. Giữ chính xác số lượng, thời gian, địa điểm, tên riêng, tên luật.
            5. Nếu có chữ hoặc từ nghe không rõ, bị tạp âm che hoặc không chắc chắn: BẮT BUỘC ghi "[?]" tại đúng chỗ đó.
            6. Nếu đoạn này chỉ có nhạc nền hoặc im lặng không có lời nói, trả về "segments": []. Tuyệt đối không tự bịa lời thoại.
        """.trimIndent()

        try {
            val multimodalContent = content {
                inlineData(audioBytes, "audio/mp4")
                text(prompt)
            }

            val jsonString = runWithFallback(primaryAudioAsrStage2Model, fallbackAudioAsrStage2Model) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(multimodalContent).collect { part ->
                    buffer.append(part.text.orEmpty())
                }
                buffer.toString()
            }

            if (jsonString.isBlank()) {
                return@withContext Result.failure(IllegalStateException("AI nhận dạng giọng nói trả về kết quả rỗng."))
            }

            val root = JSONObject(jsonString)
            val array = root.optJSONArray("segments") ?: return@withContext Result.success(emptyList())
            val parsed = mutableListOf<SubtitleExtractionMerger.RawExtractedTextItem>()

            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val relStart = obj.optLong("start_ms", 0L).coerceIn(0L, chunkDurationMs)
                val relEnd = obj.optLong("end_ms", relStart + 1200L).coerceIn(relStart + 500L, chunkDurationMs + 500L)
                val text = obj.optString("text", "").trim()
                if (text.isNotBlank()) {
                    parsed.add(
                        SubtitleExtractionMerger.RawExtractedTextItem(
                            startTimeMs = chunk.startTimeMs + relStart,
                            endTimeMs = chunk.startTimeMs + relEnd,
                            textType = SubtitleSegment.TEXT_TYPE_SUBTITLE,
                            originalText = text,
                            source = SubtitleSegment.SOURCE_AUDIO
                        )
                    )
                }
            }
            Result.success(parsed)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Stage 2 ASR chunk #${chunk.index + 1} timed out", e)
            Result.failure(Exception("Nhận dạng giọng nói đoạn #${chunk.index + 1} quá thời gian chờ.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Stage 2 ASR chunk #${chunk.index + 1} failed", e)
            Result.failure(e)
        }
    }

    /**
     * Giai đoạn 3 - Bước 1: Lập Bảng thuật ngữ thống nhất (Tên riêng, Địa danh, Tên luật)
     * từ toàn bộ bảng chữ gốc Stage 2 để đảm bảo mọi đoạn dịch dùng chung một cách gọi.
     */
    suspend fun extractUnifiedGlossary(
        segments: List<SubtitleSegment>,
        videoTitle: String = ""
    ): Result<List<GlossaryEntry>> = withContext(Dispatchers.IO) {
        val nonBlankLines = segments
            .map { "[${it.textType}] ${it.originalChinese.trim()}" }
            .filter { it.isNotBlank() }
            .distinct()
        if (nonBlankLines.isEmpty()) return@withContext Result.success(emptyList())

        val combinedScript = nonBlankLines.joinToString("\n")
        val prompt = """
            Bạn là biên tập viên dịch thuật chuyên nghiệp của ứng dụng Rexth.
            Tiêu đề video: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn"}

            Nhiệm vụ: Đọc toàn bộ lời thoại & chữ trên màn hình tiếng Trung dưới đây để lập BẢNG THUẬT NGỮ THỐNG NHẤT dùng chung cho cả video.
            Chỉ trích xuất các mục thuộc đúng 3 nhóm sau:
            1. "Tên riêng" (tên người, nhân vật, cơ quan, tổ chức, nhãn hiệu).
            2. "Địa danh" (tên thành phố, tỉnh, đường phố, quốc gia, địa điểm).
            3. "Tên luật" (tên bộ luật, điều khoản, nghị định, quy định pháp luật).

            Quy tắc:
            - Dịch chuẩn, tự nhiên sang tiếng Việt; giữ nguyên số điều luật (ví dụ: Điều 232 Bộ luật Hình sự).
            - Nếu có từ chưa rõ [?] trong tên riêng không thể xác định chắc, giữ [?] hoặc bỏ qua thay vì tự bịa tên.
            - Nếu video không có tên riêng/địa danh/tên luật nào, trả về "terms": [].

            Nội dung gốc:
            $combinedScript
        """.trimIndent()

        try {
            val jsonString = runWithFallback(primaryStage3GlossaryModel, fallbackStage3GlossaryModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonString.isBlank()) {
                return@withContext Result.failure(IllegalStateException("AI lập bảng thuật ngữ trả về kết quả rỗng."))
            }

            val root = JSONObject(jsonString)
            val termsArray = root.optJSONArray("terms") ?: return@withContext Result.success(emptyList())
            val entries = mutableListOf<GlossaryEntry>()
            val seen = mutableSetOf<String>()
            for (i in 0 until termsArray.length()) {
                val obj = termsArray.optJSONObject(i) ?: continue
                val orig = obj.optString("original", "").trim()
                val vi = obj.optString("vietnamese", "").trim()
                val cat = GlossaryEntry.normalizeCategory(obj.optString("category", ""))
                if (orig.isNotBlank() && vi.isNotBlank() && seen.add(orig.lowercase())) {
                    entries.add(GlossaryEntry(originalTerm = orig, vietnameseTerm = vi, category = cat))
                }
            }
            Result.success(entries)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Stage 3 glossary extraction timed out", e)
            Result.failure(Exception("Lập bảng thuật ngữ quá thời gian chờ.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Stage 3 glossary extraction failed", e)
            Result.failure(e)
        }
    }

    /**
     * Giai đoạn 3 - Bước 2: Dịch tự nhiên theo bảng thuật ngữ + Làm mềm từ ngữ máu me/bạo lực (ghi rõ từ gốc -> từ đã đổi)
     * + Rút gọn vừa thời lượng (<= 2 dòng, 30–35 ký tự/dòng, ~3 từ/giây) + Soát chính tả, ngữ pháp, số liệu.
     */
    suspend fun translatePolishAndSoftenBatch(
        segments: List<SubtitleSegment>,
        glossary: List<GlossaryEntry>,
        videoTitle: String = ""
    ): Result<Map<Int, Stage3BatchTranslationItem>> = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) return@withContext Result.success(emptyMap())

        val glossaryBlock = if (glossary.isEmpty()) {
            "(Không có thuật ngữ cố định)"
        } else {
            glossary.joinToString("\n") { "- [${it.category}] ${it.originalTerm} => ${it.vietnameseTerm}" }
        }

        val inputJsonRows = segments.mapIndexed { idx, seg ->
            val durationSec = ((seg.durationMs.coerceAtLeast(1000L)) / 1000.0)
            val maxWords = Stage3TranslationHelper.targetMaxWordsForDuration(seg.durationMs)
            JSONObject().apply {
                put("id", idx + 1)
                put("type", seg.textType)
                put("duration_sec", String.format(java.util.Locale.US, "%.1f", durationSec))
                put("max_words", maxWords)
                put("zh", seg.originalChinese.trim())
            }.toString()
        }.joinToString(",\n")

        val prompt = """
            Bạn là biên tập viên dịch & kiểm duyệt phụ đề video ngắn chuyên nghiệp của ứng dụng Rexth.
            Tiêu đề video: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn"}

            [BẢNG THUẬT NGỮ BẮT BUỘC DÙNG THỐNG NHẤT]
            $glossaryBlock

            [5 YÊU CẦU BẮT BUỘC CHO TỪNG DÒNG]
            1. DỊCH TỰ NHIÊN & THỐNG NHẤT: Dịch sang tiếng Việt tự nhiên, dễ hiểu cho kênh video ngắn; sử dụng đúng y nguyên cách dịch trong Bảng thuật ngữ ở trên. Nếu câu gốc có [?] chưa rõ, giữ nguyên [?] đúng vị trí đó.
            2. LÀM MỀM TỪ NGỮ MÁU ME, BẠO LỰC NHƯNG GIỮ ĐÚNG SỰ THẬT:
               - Chuyển các từ quá ghê rợn/máu me/chết chóc thành cách nói nhẹ nhàng, văn minh nhưng KHÔNG làm sai lệch sự thật (Ví dụ: "5 người tử vong"/"chết" -> "5 người không qua khỏi", "máu chảy đầm đìa" -> "bị thương nặng", "giết chết" -> "ra tay sát hại/tước đoạt mạng sống" -> ưu tiên "gây hại nghiêm trọng/không qua khỏi", "thi thể/xác chết" -> "nạn nhân").
               - Nếu có đổi từ bạo lực/máu me trong dòng đó, BẮT BUỘC ghi rõ từng cặp vào "softened_changes": {"original": "<từ gốc nghĩa đen>", "softened": "<từ đã đổi trong bản dịch>"}. Nếu câu bình thường không có từ bạo lực thì để "softened_changes": [].
            3. RÚT GỌN VỪA THỜI LƯỢNG:
               - Chia tối đa 2 dòng (dùng ký tự \n nếu cần xuống dòng), mỗi dòng khoảng 30–35 ký tự (tuyệt đối không quá 35 ký tự/dòng).
               - Số từ tiếng Việt không vượt quá "max_words" (~3 từ mỗi giây theo duration_sec) để người đọc kịp và khớp khẩu hình.
            4. GIỮ NGUYÊN SỐ LIỆU & SỰ THẬT: Tuyệt đối KHÔNG làm sai lệch số lượng người, con số, ngày giờ, địa điểm, tên luật. Mọi con số Ả Rập trong "zh" phải có mặt đầy đủ, chính xác trong "vi".
            5. SOÁT CHÍNH TẢ & NGỮ PHÁP: Đảm bảo tiếng Việt chuẩn chính tả, ngắt câu hợp lý, không lặp từ vô nghĩa.

            Dữ liệu đầu vào:
            [$inputJsonRows]
        """.trimIndent()

        try {
            val jsonString = runWithFallback(primaryStage3TranslationModel, fallbackStage3TranslationModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonString.isBlank()) {
                return@withContext Result.failure(IllegalStateException("AI dịch Giai đoạn 3 trả về kết quả rỗng."))
            }

            val root = JSONObject(jsonString)
            val itemsArray = root.optJSONArray("items")
                ?: return@withContext Result.failure(IllegalStateException("Phản hồi JSON thiếu danh sách items."))

            val resultMap = mutableMapOf<Int, Stage3BatchTranslationItem>()
            for (i in 0 until itemsArray.length()) {
                val obj = itemsArray.optJSONObject(i) ?: continue
                val id = obj.optInt("id", -1)
                val rawVi = obj.optString("vi", "").trim()
                if (id <= 0 || rawVi.isBlank()) continue

                val formattedVi = Stage3TranslationHelper.normalizeProofreadText(rawVi)
                val changesList = mutableListOf<SoftenedTermChange>()
                val changesArray = obj.optJSONArray("softened_changes")
                if (changesArray != null) {
                    for (j in 0 until changesArray.length()) {
                        val cObj = changesArray.optJSONObject(j) ?: continue
                        val orig = cObj.optString("original", "").trim()
                        val soft = cObj.optString("softened", "").trim()
                        if (orig.isNotBlank() && soft.isNotBlank()) {
                            changesList.add(SoftenedTermChange(orig, soft))
                        }
                    }
                }
                resultMap[id] = Stage3BatchTranslationItem(
                    vietnameseText = formattedVi,
                    softenedChanges = changesList
                )
            }

            if (resultMap.isEmpty()) {
                Result.failure(IllegalStateException("AI không trả về bản dịch hợp lệ nào cho lô này."))
            } else {
                Result.success(resultMap)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Stage 3 batch translation timed out", e)
            Result.failure(Exception("Dịch & làm mềm từ ngữ quá thời gian chờ.", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Stage 3 batch translation failed", e)
            Result.failure(e)
        }
    }
}

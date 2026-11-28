package com.aistudio.dubstudio.vmqxrt.network

import android.util.Log
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File

/**
 * FirebaseGeminiService - Tầng xử lý Gemini AI chính thức qua Firebase AI Logic (Firebase.ai).
 * Sử dụng model mặc định `gemini-3.8-flash` được bảo vệ bởi Firebase App Check (không cần API Key).
 */
object FirebaseGeminiService {
    private const val TAG = "FirebaseGeminiService"
    private const val MODEL_NAME = "gemini-3.8-flash"
    private const val AI_TIMEOUT_MS = 60_000L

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

    private val textModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                temperature = 0.2f
                topP = 0.8f
                maxOutputTokens = 1024
            }
        )
    }

    private val subtitleModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                temperature = 0.2f
                topP = 0.8f
                maxOutputTokens = 8192
                responseMimeType = "application/json"
                responseSchema = subtitleSegmentSchema
            }
        )
    }

    private val batchTranslationModel by lazy {
        Firebase.ai.generativeModel(
            modelName = MODEL_NAME,
            generationConfig = generationConfig {
                temperature = 0.2f
                topP = 0.8f
                maxOutputTokens = 4096
                responseMimeType = "application/json"
                responseSchema = batchTranslationSchema
            }
        )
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
            Bạn là chuyên gia dịch thuật và lồng tiếng video ngắn Douyin/TikTok sang Tiếng Việt cho hệ thống XT Thoáng AI.

            [Thông tin ngữ cảnh video]
            - Tiêu đề video: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn Douyin/TikTok"}
            - Thể loại/Chủ đề: ${if (videoCategory.isNotBlank()) videoCategory else "Ẩm thực, công nghệ, hài kịch, vlog đời sống"}

            [Yêu cầu dịch thuật chuẩn xác]
            1. Dịch câu thoại Tiếng Trung thật tự nhiên, sát nghĩa ngữ cảnh, chuẩn văn phong lồng tiếng Việt Nam (ngắn gọn, giàu cảm xúc, đúng nhịp nói nhân vật).
            2. KHÔNG bỏ sót bất kỳ câu thoại ngắn nào (kể cả từ cảm thán, tiếng đệm: 哇, 对, 走, 真的, 等等, 绝了, 尝尝, 好吃, 厉害).
            3. Giữ trọn nghĩa và chuyển hóa mượt mà các từ lóng và thành ngữ giới trẻ Douyin.
            4. Chỉ trả về DUY NHẤT câu dịch Tiếng Việt, không giải thích hay mở ngoặc.

            Câu thoại gốc: $chineseText
        """.trimIndent()

        try {
            val response = withTimeout(AI_TIMEOUT_MS) {
                textModel.generateContent(prompt)
            }
            val text = response.text?.trim()
            if (!text.isNullOrBlank()) {
                Result.success(text)
            } else {
                Result.failure(IllegalStateException("Gemini returned an empty response."))
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Single translation timed out", e)
            Result.failure(Exception("Dịch thuật quá thời gian chờ (60 giây). Vui lòng thử lại.", e))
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
            Bạn là chuyên gia dịch thuật và lồng tiếng video ngắn Douyin/TikTok sang Tiếng Việt cho hệ thống XT Thoáng AI.

            [Ngữ cảnh video]
            - Tiêu đề: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn Douyin/TikTok"}
            - Chủ đề: ${if (videoCategory.isNotBlank()) videoCategory else "Đời sống, hài kịch, ẩm thực, công nghệ"}

            [Yêu cầu dịch thuật hàng loạt]
            1. Dịch toàn bộ các câu thoại Tiếng Trung sang Tiếng Việt, giữ đúng trường "id".
            2. Chuẩn văn phong lồng tiếng Việt Nam (tự nhiên, biểu cảm, ngắn gọn, đúng nhịp miệng).
            3. KHÔNG bỏ sót bất kỳ câu ngắn nào (kể cả câu cảm thán: 哇, 对, 走, 真的, 绝了, 好吃...).

            Dữ liệu cần dịch:
            [$inputLines]
        """.trimIndent()

        try {
            val response = withTimeout(AI_TIMEOUT_MS) {
                batchTranslationModel.generateContent(prompt)
            }
            val jsonString = response.text
                ?: return@withContext Result.failure(IllegalStateException("Gemini returned an empty batch response."))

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
            Log.e(TAG, "Batch translation timed out", e)
            Result.failure(Exception("Dịch thuật hàng loạt quá thời gian chờ (60 giây).", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI batch translation failed", e)
            Result.failure(e)
        }
    }

    /**
     * Bóc tách âm thanh (Multimodal Audio -> Phụ đề + Dịch tiếng Việt) bằng Firebase AI Logic.
     * Giữ payload inline dưới 20MB theo quy chuẩn.
     */
    suspend fun transcribeAndTranslateAudio(
        audioFile: File,
        videoTitle: String = "",
        projectId: String = ""
    ): Result<List<SubtitleSegment>> = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() < 1000) {
            return@withContext Result.failure(IllegalArgumentException("Tệp âm thanh không hợp lệ hoặc rỗng."))
        }

        val audioBytes = try {
            audioFile.readBytes()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read audio file", e)
            return@withContext Result.failure(e)
        }

        // Keep inline media under 20MB to avoid HTTP 413 payload errors
        val maxInlineBytes = 18 * 1024 * 1024
        val safeBytes = if (audioBytes.size > maxInlineBytes) {
            Log.w(TAG, "Audio file (${audioBytes.size} bytes) exceeds 18MB; truncating inline payload.")
            audioBytes.copyOfRange(0, maxInlineBytes)
        } else {
            audioBytes
        }

        val mimeType = when {
            audioFile.name.endsWith(".wav", ignoreCase = true) -> "audio/wav"
            audioFile.name.endsWith(".mp3", ignoreCase = true) -> "audio/mp3"
            audioFile.name.endsWith(".aac", ignoreCase = true) -> "audio/aac"
            else -> "audio/mp4"
        }

        val prompt = """
            Bạn là Chuyên gia Bóc tách Âm thanh (Speech-to-Text) và Dịch thuật Video phim/Douyin sang tiếng Việt chuyên nghiệp.
            Tiêu đề video: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn Douyin/TikTok"}
            Nhiệm vụ:
            1. Lắng nghe toàn bộ lời thoại trong đoạn âm thanh được cung cấp.
            2. Chia nhỏ thành từng câu thoại tự nhiên ngắn gọn (khoảng 3-10 giây mỗi câu).
            3. Xác định chính xác mốc thời gian bắt đầu (start) và kết thúc (end) theo đơn vị MILI-GIÂY (milliseconds, số nguyên).
            4. Trích xuất câu thoại gốc tiếng Trung (hoặc ngôn ngữ gốc) vào trường "zh".
            5. Dịch câu thoại đó sang tiếng Việt tự nhiên, chuẩn văn phong đời sống/điện ảnh, nhấn nhá cảm xúc vào trường "vi".
        """.trimIndent()

        try {
            val multimodalContent = content {
                inlineData(safeBytes, mimeType)
                text(prompt)
            }
            val response = withTimeout(AI_TIMEOUT_MS) {
                subtitleModel.generateContent(multimodalContent)
            }
            val jsonString = response.text
                ?: return@withContext Result.failure(IllegalStateException("Gemini returned empty subtitle JSON."))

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
            Log.e(TAG, "Audio transcription timed out", e)
            Result.failure(Exception("Bóc tách âm thanh quá thời gian chờ (60 giây).", e))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI audio transcription failed", e)
            Result.failure(e)
        }
    }
}

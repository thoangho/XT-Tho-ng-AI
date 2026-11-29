package com.example.data.network

import android.util.Log
import com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.network.FirebaseGeminiService
import com.example.data.repository.TranslationRepository
import com.example.data.subtitle.SubtitleFileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

class ApiKeyException(message: String) : Exception(message)
class TranslationException(message: String, cause: Throwable? = null) : Exception(message, cause)

object TranslationService {
    private const val TAG = "TranslationService"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun hasConfiguredApiKey(userKey: String?): Boolean {
        // Firebase AI Logic hoạt động trực tiếp không cần người dùng nhập API Key
        return true
    }

    /**
     * Lấy danh sách các API Key tuỳ chọn do người dùng nhập (nếu muốn dùng key cá nhân dự phòng)
     */
    fun getEffectiveApiKeys(userKey: String?): List<String> {
        return ApiKeyManager.getActiveApiKeys(null, userKey)
    }

    fun getEffectiveApiKey(userKey: String?): String? {
        val keys = getEffectiveApiKeys(userKey)
        if (keys.isEmpty()) return null
        // Sử dụng xoay vòng nếu có nhiều key
        val index = Math.floorMod(System.currentTimeMillis().toInt(), keys.size)
        return keys[index]
    }

    /**
     * Lọc bỏ hoàn toàn từ trùng lặp / lặp từ liên tiếp do AI bị lặp nhại từ
     */
    fun cleanRepeatedWords(rawText: String): String {
        if (rawText.isBlank()) return ""
        var cleaned = rawText.trim()

        // 1. Khử lặp từ đơn liên tiếp: ví dụ "ngon ngon ngon ngon" -> "ngon"
        cleaned = cleaned.replace(Regex("(?i)\\b(\\w+)(?:\\s+\\1){2,}\\b"), "$1")
        // 2. Khử lặp cụm từ 2-4 từ liên tiếp: ví dụ "rất là ngon rất là ngon" -> "rất là ngon"
        cleaned = cleaned.replace(Regex("(?i)(.+?)\\s+\\1(?:\\s+\\1)+"), "$1")
        // 3. Khử lặp dấu câu liên tiếp: ví dụ "!!!" -> "!"
        cleaned = cleaned.replace(Regex("([!?.])\\1+"), "$1")
        // 4. Bỏ khoảng trắng thừa
        cleaned = cleaned.replace(Regex("\\s+"), " ").trim()

        return cleaned
    }

    /**
     * Sanitize text before feeding into TTS or rendering
     * Removes emojis, bracket markers, hashtags, unwanted control characters and repeated words
     */
    fun sanitizeForTts(rawText: String): String {
        if (rawText.isBlank()) return ""

        var cleaned = rawText
        // Khử từ lặp liên tiếp
        cleaned = cleanRepeatedWords(cleaned)
        // Remove common hashtag patterns #...
        cleaned = cleaned.replace(Regex("#[\\w\\u4e00-\\u9fa5]+"), "")
        // Remove brackets: 【...】 [ ... ] ( ... )
        cleaned = cleaned.replace(Regex("[【\\[\\(][^】\\]\\)]*[】\\]\\)]"), "")
        // Remove emojis and non-standard symbols
        val emojiPattern = Pattern.compile("[\\p{So}\\p{Cn}\\p{Cs}\\p{Co}]")
        cleaned = emojiPattern.matcher(cleaned).replaceAll("")
        // Replace special Chinese punctuations with standard Vietnamese ones
        cleaned = cleaned
            .replace("，", ", ")
            .replace("。", ". ")
            .replace("！", "! ")
            .replace("？", "? ")
            .replace("：", ": ")
            .replace("；", "; ")
            .replace("“", "\"")
            .replace("”", "\"")
            .replace("’", "'")
            .replace("‘", "'")
            .replace("…", "...")
            .replace("、", ", ")
        // Collapse multiple whitespace
        cleaned = cleanRepeatedWords(cleaned)
        return cleaned
    }

    /**
     * Multi-pass High Accuracy Translation:
     * - Pass 1: Literal & Contextual Draft translation
     * - Pass 2: Polishing & Dubbing Rhythm Refinement
     * - Pass 3: Short-Segment & Completeness Preservation Check (NEVER omit short phrases)
     */
    suspend fun translateAccuratelyMultiPass(
        chineseText: String,
        passCount: Int = 3,
        userApiKey: String? = null,
        videoTitle: String = "",
        videoCategory: String = ""
    ): TranslationResult = withContext(Dispatchers.IO) {
        val trimmed = chineseText.trim()
        if (trimmed.isBlank()) {
            return@withContext TranslationResult(
                vietnameseText = "",
                engineUsed = "Empty",
                isSuccess = true
            )
        }

        // Check instant short-phrase dictionary for 100% precision on short utterances (1-8 chars)
        val directMatch = SHORT_PHRASES_DICT[trimmed]
        if (directMatch != null) {
            return@withContext TranslationResult(
                vietnameseText = directMatch,
                engineUsed = "Từ điển XThoáng AI (100%)",
                isSuccess = true
            )
        }

        val effectiveKeys = getEffectiveApiKeys(userApiKey)
        val effectiveKey = effectiveKeys.firstOrNull()
        var currentTranslation: String? = null
        var engineUsed = ""
        val tierErrors = mutableListOf<String>()

        // PASS 1A: Firebase AI Logic (gemini-3.8-flash) - hoạt động trực tiếp không cần API Key
        val firebaseResult = FirebaseGeminiService.translateSingleLine(
            chineseText = trimmed,
            videoTitle = videoTitle,
            videoCategory = videoCategory
        )
        firebaseResult.onSuccess { rawText ->
            val sanitized = TranslationRepository.sanitizeTranslatedSubtitles(rawText)
            if (sanitized.isNotBlank()) {
                currentTranslation = sanitized
                engineUsed = "XThoáng AI (Firebase AI Logic - Gemini 3.8 Flash)"
            } else {
                tierErrors.add("Firebase AI trả về nội dung rỗng")
            }
        }.onFailure { err ->
            val msg = err.localizedMessage ?: err.message ?: "Lỗi Firebase AI"
            Log.w(TAG, "Firebase AI Logic single translation failed: $msg")
            tierErrors.add("Firebase AI: $msg")
        }

        // PASS 1B: Fallback sang key cá nhân nếu người dùng có cấu hình thêm
        if (currentTranslation.isNullOrBlank() && effectiveKeys.isNotEmpty()) {
            try {
                val geminiResult = tryTranslateWithGemini(
                    chineseText = trimmed,
                    apiKey = effectiveKey ?: "",
                    videoTitle = videoTitle,
                    videoCategory = videoCategory,
                    allCandidateKeys = effectiveKeys
                )
                if (!geminiResult.isNullOrBlank()) {
                    currentTranslation = geminiResult
                    engineUsed = "XThoáng AI (Gemini 3.8 Flash)"
                } else {
                    tierErrors.add("Key cá nhân Gemini không trả về kết quả")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: e.message ?: "Lỗi key cá nhân"
                Log.w(TAG, "Custom Gemini key failed: $msg, falling back to Google Clients5...")
                tierErrors.add("Key Gemini: $msg")
            }
        }

        // Tầng 2: Google Clients5 Direct (nguồn dự phòng thật)
        if (currentTranslation.isNullOrBlank()) {
            val clients5Result = retryWithBackoff(maxRetries = 2) {
                tryTranslateGoogleClients5(trimmed)
            }
            if (!clients5Result.isNullOrBlank()) {
                currentTranslation = clients5Result
                engineUsed = "Google Neural Direct"
            } else {
                tierErrors.add("Google Clients5 thất bại")
            }
        }

        // Tầng 3: MyMemory Translation API dự phòng thật
        if (currentTranslation.isNullOrBlank()) {
            val myMemoryResult = tryTranslateMyMemory(trimmed)
            if (!myMemoryResult.isNullOrBlank()) {
                currentTranslation = myMemoryResult
                engineUsed = "MyMemory Engine"
            } else {
                tierErrors.add("MyMemory thất bại")
            }
        }

        // Tầng 4: Google GTX Direct dự phòng thật
        if (currentTranslation.isNullOrBlank()) {
            val gtxResult = tryTranslateGoogleGtx(trimmed)
            if (!gtxResult.isNullOrBlank()) {
                currentTranslation = gtxResult
                engineUsed = "Google GTX Direct"
            } else {
                tierErrors.add("Google GTX thất bại")
            }
        }

        // Nếu TẤT CẢ nguồn dịch thật đều thất bại -> Không tạo bản dịch giả, trả về lỗi thật!
        if (currentTranslation.isNullOrBlank()) {
            val failureDetail = tierErrors.distinct().joinToString(" | ").ifBlank {
                "Không thể kết nối tới bất kỳ máy chủ dịch thuật nào."
            }
            return@withContext TranslationResult(
                vietnameseText = "",
                engineUsed = "Thất bại",
                isSuccess = false,
                warning = "Mọi nguồn dịch AI và dự phòng đều thất bại: $failureDetail"
            )
        }

        // PASS 2: Multi-Pass Polish & Localization (Văn phong lồng tiếng Việt Nam)
        var polished = currentTranslation ?: ""
        if (passCount >= 2 && polished.isNotBlank()) {
            polished = polishVietnameseDubbing(polished, trimmed)
        }

        // PASS 3: Short Segment & Exclamation Verification (Bảo toàn câu ngắn, tiếng đệm)
        val finalResult = sanitizeForTts(verifyAndPreserveShortUtterances(trimmed, polished))
        if (finalResult.isBlank()) {
            return@withContext TranslationResult(
                vietnameseText = "",
                engineUsed = engineUsed.ifBlank { "Thất bại" },
                isSuccess = false,
                warning = "Kết quả dịch sau chuẩn hóa bị rỗng."
            )
        }

        TranslationResult(
            vietnameseText = finalResult,
            engineUsed = engineUsed,
            isSuccess = true
        )
    }

    /**
     * Standard wrapper
     */
    suspend fun translateChineseToVietnamese(
        chineseText: String,
        userApiKey: String? = null,
        videoTitle: String = "",
        videoCategory: String = ""
    ): TranslationResult = translateAccuratelyMultiPass(
        chineseText = chineseText,
        passCount = 3,
        userApiKey = userApiKey,
        videoTitle = videoTitle,
        videoCategory = videoCategory
    )

    /**
     * Generate 3 varied translation alternatives for fine-tuning
     */
    suspend fun getTranslationAlternatives(chineseText: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = chineseText.trim()
        val baseRes = translateAccuratelyMultiPass(trimmed, passCount = 2)
        if (!baseRes.isSuccess || baseRes.vietnameseText.isBlank()) {
            return@withContext emptyList()
        }
        val base = baseRes.vietnameseText
        val alternatives = mutableListOf<String>()
        alternatives.add(base)

        // Alternative 1: Conversational / Enthusiastic
        val enthusiastic = polishForStyle(base, trimmed, "enthusiastic")
        if (enthusiastic != base) alternatives.add(enthusiastic)

        // Alternative 2: Concise / Mouth-flap sync
        val concise = polishForStyle(base, trimmed, "concise")
        if (concise != base && !alternatives.contains(concise)) alternatives.add(concise)

        // Alternative 3: Natural / Formal
        val natural = polishForStyle(base, trimmed, "natural")
        if (natural != base && !alternatives.contains(natural)) alternatives.add(natural)

        alternatives.distinct().take(3)
    }

    /**
     * Polish Vietnamese translation for dubbing naturalness
     */
    private fun polishVietnameseDubbing(text: String, originalChinese: String): String {
        var polished = text

        // Replace common stiff machine-translation artifacts
        val stiffReplacements = mapOf(
            "Của tôi" to "mình",
            "của tôi" to "của mình",
            "Bạn bè" to "các bạn",
            "Mọi người cùng nhau" to "cả nhà cùng",
            "Lão thiết" to "cả nhà ơi",
            "Nhất định phải" to "nhớ phải",
            "Cực độ" to "vô cùng",
            "Phi thường" to "cực kỳ",
            "Chế tạo" to "làm",
            "Điểm khen" to "thả tim",
            "Điểm tán" to "bấm like",
            "Đăng ký chú ý" to "bấm theo dõi",
            "Nếm thử" to "ăn thử",
            "Mùi vị" to "hương vị",
            "Một cái" to "một",
            "Chúng ta" to "chúng mình",
            "Tôi" to "mình"
        )

        stiffReplacements.forEach { (stiff, natural) ->
            polished = polished.replace(stiff, natural)
        }

        // Apply specialized Douyin slang replacements
        DOUYIN_SLANG_MAP.forEach { (cn, vn) ->
            if (originalChinese.contains(cn) && !polished.contains(vn)) {
                // If slang was lost in translation, weave in the natural phrase
                if (originalChinese.startsWith(cn)) {
                    polished = "$vn, $polished"
                }
            }
        }

        return polished.trim()
    }

    private fun polishForStyle(base: String, chinese: String, style: String): String {
        return when (style) {
            "enthusiastic" -> {
                var res = base
                if (!res.endsWith("!") && !res.endsWith("?")) res += " nè!"
                if (chinese.contains("好吃") || chinese.contains("香")) res = res.replace("ngon", "siêu ngon luôn")
                if (chinese.contains("绝")) res = res.replace("đỉnh", "đỉnh nóc kịch trần")
                res
            }
            "concise" -> {
                // Shorten for mouth flap sync
                base.replace("thực sự là", "")
                    .replace("vô cùng", "rất")
                    .replace("hãy nhớ rằng", "nhớ")
                    .replace("chúng ta hãy cùng", "cùng")
                    .trim()
            }
            else -> base
        }
    }

    /**
     * Strictly verifies and preserves short utterances (1-4 Chinese characters)
     */
    private fun verifyAndPreserveShortUtterances(chinese: String, translated: String): String {
        val trimmedCn = chinese.trim()

        // 1. Direct dictionary check
        SHORT_PHRASES_DICT[trimmedCn]?.let { return it }

        // 2. Check if original starts with a short exclamation: "哇", "等等", "对", "走"
        if (translated.isBlank() || translated.matches(Regex("[\\p{Punct}\\s]+"))) {
            return ""
        }

        for ((cnExcl, vnExcl) in SHORT_EXCLAMATIONS) {
            if (trimmedCn.startsWith(cnExcl) && !translated.contains(vnExcl, ignoreCase = true)) {
                return "$vnExcl, ${translated.replaceFirstChar { it.lowercase() }}"
            }
        }

        return translated
    }

    private fun tryTranslateGoogleClients5(chineseText: String): String? {
        return try {
            val encoded = URLEncoder.encode(chineseText, "UTF-8")
            val url = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=zh-CN&tl=vi&q=$encoded"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bodyStr = response.body?.string() ?: return null
                val array = JSONArray(bodyStr)
                if (array.length() > 0) {
                    val sb = StringBuilder()
                    for (i in 0 until array.length()) {
                        val item = array.optString(i, "").trim()
                        if (item.isNotBlank()) {
                            if (sb.isNotEmpty()) sb.append(" ")
                            sb.append(item)
                        }
                    }
                    val res = sb.toString().trim()
                    if (res.isNotBlank()) res else null
                } else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Clients5 Translation exception: ${e.message}")
            null
        }
    }

    private fun tryTranslateMyMemory(chineseText: String): String? {
        return try {
            val encoded = URLEncoder.encode(chineseText, "UTF-8")
            val url = "https://api.mymemory.translated.net/get?q=$encoded&langpair=zh|vi"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bodyStr = response.body?.string() ?: return null
                val json = JSONObject(bodyStr)
                val resData = json.optJSONObject("responseData") ?: return null
                val text = resData.optString("translatedText", "").trim()
                if (text.isNotBlank() && !text.equals(chineseText, ignoreCase = true) && !text.startsWith("MYMEMORY WARNING")) {
                    text
                } else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "MyMemory Translation exception: ${e.message}")
            null
        }
    }

    private fun tryTranslateGoogleGtx(chineseText: String): String? {
        return try {
            val encoded = URLEncoder.encode(chineseText, "UTF-8")
            val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=zh-CN&tl=vi&dt=t&q=$encoded"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bodyStr = response.body?.string() ?: return null
                if (bodyStr.startsWith("<")) return null // HTML block page
                parseGtxJson(bodyStr)
            }
        } catch (e: Exception) {
            Log.w(TAG, "GTX Translation exception: ${e.message}")
            null
        }
    }

    private fun parseGtxJson(jsonStr: String): String? {
        return try {
            val root = JSONArray(jsonStr)
            val sentences = root.getJSONArray(0)
            val sb = StringBuilder()
            for (i in 0 until sentences.length()) {
                val item = sentences.getJSONArray(i)
                sb.append(item.getString(0))
            }
            sb.toString().trim()
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing GTX JSON: ${e.message}")
            null
        }
    }

    private fun tryTranslateWithGemini(
        chineseText: String,
        apiKey: String,
        videoTitle: String = "",
        videoCategory: String = "",
        allCandidateKeys: List<String> = emptyList()
    ): String? {
        val keysToTry = if (allCandidateKeys.isNotEmpty()) allCandidateKeys else listOf(apiKey)
        
        for ((idx, currentKey) in keysToTry.withIndex()) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent?key=$currentKey"

            val prompt = """
                Bạn là chuyên gia dịch thuật và lồng tiếng video ngắn Douyin/TikTok sang Tiếng Việt cho hệ thống XThoáng AI.
                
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

            val jsonBody = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply {
                                put("text", prompt)
                            })
                        })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.2)
                    put("topP", 0.8)
                    put("maxOutputTokens", 512)
                })
            }

            val request = Request.Builder()
                .url(url)
                .post(jsonBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    if (response.code in 400..403 || response.code == 429) {
                        val errBody = response.body?.string() ?: ""
                        Log.w(TAG, "Gemini API Key #$idx bị giới hạn/từ chối (${response.code}). Chuyển sang key tiếp theo...")
                        return@use // thử key tiếp theo trong vòng lặp
                    }
                    if (!response.isSuccessful) {
                        Log.w(TAG, "Gemini HTTP error ${response.code}")
                        return@use
                    }
                    val responseStr = response.body?.string() ?: return@use
                    val responseJson = JSONObject(responseStr)
                    val candidates = responseJson.optJSONArray("candidates") ?: return@use
                    val firstCandidate = candidates.optJSONObject(0) ?: return@use
                    val content = firstCandidate.optJSONObject("content") ?: return@use
                    val parts = content.optJSONArray("parts") ?: return@use
                    val part = parts.optJSONObject(0) ?: return@use
                    val rawText = part.optString("text")?.trim().orEmpty()
                    if (rawText.isNotBlank()) {
                        return com.example.data.repository.TranslationRepository.sanitizeTranslatedSubtitles(rawText)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Lỗi mạng khi gọi Gemini với Key #$idx: ${e.message}. Đang thử key dự phòng...")
            }
        }
        return null
    }

    /**
     * Dịch thuật theo lô (Batch Processing - 10 câu/lô):
     * - Tiền xử lý bắt buộc tách bỏ hoàn toàn số thứ tự, mốc thời gian, HTML tag, bracket, hashtag
     * - Chia nhỏ danh sách phụ đề thành các lô (mỗi lô 10 câu)
     * - Chạy trên Background Thread (Dispatchers.IO)
     * - Giải phóng RAM (System.gc()) và nghỉ ngắn (delay) sau mỗi lô để chống tràn bộ nhớ và ANR
     * - Cập nhật tiến trình phần trăm (%) theo thời gian thực
     */
    suspend fun translateBatchSegments(
        segments: List<SubtitleSegment>,
        userApiKey: String? = null,
        videoTitle: String = "",
        videoCategory: String = "",
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): List<SubtitleSegment> = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) return@withContext emptyList()

        onProgress(0.05f, "Bắt đầu tiền xử lý văn bản và chia lô (10 câu/lô) cho ${segments.size} câu phụ đề...")

        // Tiền xử lý văn bản thuần túy trước khi mang đi dịch
        val cleanedSegments = segments.map { seg ->
            val pureText = SubtitleFileService.extractPureTextForTranslation(seg.originalChinese)
            seg.copy(originalChinese = if (pureText.isNotBlank()) pureText else seg.originalChinese)
        }

        val effectiveKeys = getEffectiveApiKeys(userApiKey)
        val batchSize = 15
        val batches = cleanedSegments.chunked(batchSize)
        val totalBatches = batches.size
        val totalSegments = cleanedSegments.size
        val finalResults = mutableListOf<SubtitleSegment>()

        var processedCount = 0
        var failedCount = 0
        var lastErrorReason: String? = null
        val nonBlankCount = cleanedSegments.count { it.originalChinese.isNotBlank() }

        batches.forEachIndexed { bIndex, batch ->
            val batchNumber = bIndex + 1
            val startPct = (processedCount.toFloat() / totalSegments.toFloat()).coerceIn(0.05f, 0.95f)
            onProgress(
                startPct,
                "Đang xử lý Lô $batchNumber/$totalBatches (${processedCount}/$totalSegments câu)..."
            )

            var batchTranslatedMap: Map<Int, String>? = null

            // Tầng 1A: Dịch lô bằng Firebase AI Logic (gemini-3.8-flash) - không cần API Key
            val firebaseBatchResult = FirebaseGeminiService.translateBatch(
                segments = batch,
                videoTitle = videoTitle,
                videoCategory = videoCategory
            )
            firebaseBatchResult.onSuccess { map ->
                if (map.isNotEmpty()) {
                    batchTranslatedMap = map.mapValues { (_, v) ->
                        TranslationRepository.sanitizeTranslatedSubtitles(v)
                    }
                }
            }.onFailure { err ->
                lastErrorReason = err.localizedMessage ?: err.message
                Log.w(TAG, "Firebase AI Logic batch translation failed for batch $batchNumber: $lastErrorReason")
            }

            // Tầng 1B: Dự phòng bằng key cá nhân nếu người dùng có cấu hình thêm
            if (batchTranslatedMap.isNullOrEmpty() && effectiveKeys.isNotEmpty()) {
                try {
                    batchTranslatedMap = tryTranslateBatchGemini(batch, effectiveKeys.first(), videoTitle, videoCategory, effectiveKeys)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastErrorReason = e.localizedMessage ?: e.message
                    Log.w(TAG, "Custom Gemini Batch translation failed for batch $batchNumber: $lastErrorReason")
                }
            }

            // Tầng 2 -> 4: Dịch từng câu trong lô bằng các nguồn dự phòng thật nếu Gemini Batch không có kết quả
            batch.forEachIndexed { idxInBatch, seg ->
                val batchId = idxInBatch + 1
                val rawVi = batchTranslatedMap?.get(batchId)
                val finalVi: String = if (seg.originalChinese.isBlank()) {
                    ""
                } else if (!rawVi.isNullOrBlank()) {
                    val polished = polishVietnameseDubbing(rawVi, seg.originalChinese)
                    verifyAndPreserveShortUtterances(seg.originalChinese, polished)
                } else {
                    val multiPassRes = translateAccuratelyMultiPass(
                        chineseText = seg.originalChinese,
                        passCount = 2,
                        userApiKey = userApiKey,
                        videoTitle = videoTitle,
                        videoCategory = videoCategory
                    )
                    if (multiPassRes.isSuccess && multiPassRes.vietnameseText.isNotBlank()) {
                        multiPassRes.vietnameseText
                    } else {
                        failedCount++
                        lastErrorReason = multiPassRes.warning ?: lastErrorReason
                        ""
                    }
                }

                finalResults.add(seg.copy(vietnameseText = sanitizeForTts(finalVi), isEdited = false))
                processedCount++

                val progress = (processedCount.toFloat() / totalSegments.toFloat()).coerceIn(0.05f, 0.98f)
                val percentInt = (progress * 100).toInt()
                onProgress(progress, "Đã dịch $processedCount/$totalSegments câu ($percentInt%) - Lô $batchNumber/$totalBatches")
            }

            // GIẢI PHÓNG BỘ NHỚ RAM NGAY SAU KHI HOÀN THÀNH MỖI LÔ
            System.gc()
            delay(80L)
        }

        if (failedCount > 0 && nonBlankCount > 0) {
            throw TranslationException(
                "Dịch thuật thất bại ở $failedCount/$nonBlankCount câu phụ đề sau khi đã thử Firebase AI Logic và toàn bộ nguồn dự phòng thật. Chi tiết: ${lastErrorReason ?: "Vui lòng kiểm tra kết nối mạng."}"
            )
        }

        onProgress(1.0f, "Hoàn tất dịch thuật 100% cho $totalSegments câu phụ đề!")
        finalResults
    }

    /**
     * Bóc tách âm thanh video thành danh sách phụ đề (Speech-to-Text & Translation) qua Firebase AI Logic (Gemini 3.8 Flash).
     */
    suspend fun transcribeAndTranslateAudioWithGemini(
        audioFile: java.io.File,
        userApiKey: String?,
        videoTitle: String = "",
        projectId: String
    ): List<SubtitleSegment>? = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() < 1000) {
            return@withContext null
        }

        val firebaseAudioRes = FirebaseGeminiService.transcribeAndTranslateAudio(
            audioFile = audioFile,
            videoTitle = videoTitle,
            projectId = projectId
        )
        firebaseAudioRes.getOrNull()?.let { segments ->
            if (segments.isNotEmpty()) {
                return@withContext segments.map { seg ->
                    val sanitizedVi = TranslationRepository.sanitizeTranslatedSubtitles(seg.vietnameseText)
                    val polishedVi = polishVietnameseDubbing(sanitizedVi, seg.originalChinese)
                    val finalVi = verifyAndPreserveShortUtterances(seg.originalChinese, polishedVi)
                    seg.copy(vietnameseText = sanitizeForTts(finalVi))
                }
            }
        }
        firebaseAudioRes.exceptionOrNull()?.let { err ->
            Log.w(TAG, "Firebase AI Logic audio transcription failed: ${err.message}")
        }

        val effectiveKeys = getEffectiveApiKeys(userApiKey)
        if (effectiveKeys.isEmpty()) {
            return@withContext null
        }

        val audioBytes = try {
            audioFile.readBytes()
        } catch (e: Exception) {
            Log.e(TAG, "Cannot read audio bytes: ${e.message}")
            return@withContext null
        }

        if (audioBytes.size > 15 * 1024 * 1024) {
            Log.w(TAG, "Audio file too large for inline data (${audioBytes.size} bytes)")
            return@withContext null
        }

        val base64Audio = android.util.Base64.encodeToString(audioBytes, android.util.Base64.NO_WRAP)

        val prompt = """
            Bạn là chuyên gia bóc tách lời thoại và phiên dịch video ngắn Douyin/TikTok sang Tiếng Việt cho hệ thống XThoáng AI.
            Hãy lắng nghe thật kỹ tệp âm thanh này và bóc tách TOÀN BỘ lời thoại tiếng Trung thành các phân đoạn phụ đề có mốc thời gian chính xác, đồng thời dịch sang Tiếng Việt chuẩn văn phong lồng tiếng (tự nhiên, biểu cảm, đúng nhịp).
            Tiêu đề video: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn Douyin/TikTok"}

            Yêu cầu định dạng:
            BẮT BUỘC chỉ trả về duy nhất một JSON Array hợp lệ, tuyệt đối không có lời dẫn nào khác ngoài JSON.
            Mỗi object gồm các trường:
            - "id": số nguyên thứ tự (1, 2, 3...)
            - "start": thời điểm bắt đầu bằng mili-giây (ms, ví dụ: 500)
            - "end": thời điểm kết thúc bằng mili-giây (ms, ví dụ: 2500)
            - "zh": câu thoại gốc tiếng Trung
            - "vi": bản dịch Tiếng Việt tự nhiên

            Ví dụ đầu ra:
            [{"id": 1, "start": 300, "end": 2100, "zh": "哇，太好吃了！", "vi": "Oa, ngon xuất sắc luôn!"}]
        """.trimIndent()

        val jsonBody = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply {
                            put("inlineData", JSONObject().apply {
                                put("mimeType", "audio/mp4")
                                put("data", base64Audio)
                            })
                        })
                        put(JSONObject().apply {
                            put("text", prompt)
                        })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.2)
                put("topP", 0.8)
                put("maxOutputTokens", 4096)
            })
        }

        for ((idx, currentKey) in effectiveKeys.withIndex()) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent?key=$currentKey"
            val request = Request.Builder()
                .url(url)
                .post(jsonBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    if (response.code in 400..403 || response.code == 429) {
                        Log.w(TAG, "Gemini Audio Key #$idx rejected (${response.code}). Trying next key...")
                        return@use
                    }
                    if (!response.isSuccessful) return@use
                    val responseStr = response.body?.string() ?: return@use
                    val responseJson = JSONObject(responseStr)
                    val candidates = responseJson.optJSONArray("candidates") ?: return@use
                    val firstCandidate = candidates.optJSONObject(0) ?: return@use
                    val content = firstCandidate.optJSONObject("content") ?: return@use
                    val parts = content.optJSONArray("parts") ?: return@use
                    val part = parts.optJSONObject(0) ?: return@use
                    val rawText = part.optString("text")?.trim() ?: return@use

                    val cleanedJson = rawText.replace(Regex("^```json\\s*", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("^```\\s*"), "")
                        .replace(Regex("\\s*```$"), "")
                        .trim()

                    val startIdx = cleanedJson.indexOf('[')
                    val endIdx = cleanedJson.lastIndexOf(']')
                    if (startIdx == -1 || endIdx == -1 || endIdx <= startIdx) return@use

                    val jsonArrayStr = cleanedJson.substring(startIdx, endIdx + 1)
                    val array = JSONArray(jsonArrayStr)
                    val segmentsList = mutableListOf<SubtitleSegment>()

                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        val start = obj.optLong("start", 0L)
                        val end = obj.optLong("end", start + 1500L)
                        val zh = obj.optString("zh", "").trim()
                        val vi = obj.optString("vi", "").trim()

                        if (zh.isNotBlank() || vi.isNotBlank()) {
                            val sanitizedVi = com.example.data.repository.TranslationRepository.sanitizeTranslatedSubtitles(vi)
                            val polishedVi = polishVietnameseDubbing(sanitizedVi, zh)
                            val finalVi = verifyAndPreserveShortUtterances(zh, polishedVi)
                            segmentsList.add(
                                SubtitleSegment(
                                    projectId = projectId,
                                    indexNumber = i + 1,
                                    startTimeMs = start,
                                    endTimeMs = if (end > start) end else start + 1200L,
                                    originalChinese = zh.ifBlank { "..." },
                                    vietnameseText = sanitizeForTts(finalVi),
                                    isApproved = true,
                                    isEdited = false
                                )
                            )
                        }
                    }

                    if (segmentsList.isNotEmpty()) {
                        return@withContext segmentsList.sortedBy { it.startTimeMs }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Network error during Gemini Audio Transcribe with Key #$idx: ${e.message}")
            }
        }
        return@withContext null
    }

    private fun tryTranslateBatchGemini(
        segments: List<SubtitleSegment>,
        apiKey: String,
        videoTitle: String,
        videoCategory: String,
        allCandidateKeys: List<String> = emptyList()
    ): Map<Int, String>? {
        val keysToTry = if (allCandidateKeys.isNotEmpty()) allCandidateKeys else listOf(apiKey)

        val inputJsonArray = JSONArray()
        segments.forEachIndexed { idx, seg ->
            val item = JSONObject().apply {
                put("id", idx + 1)
                put("zh", seg.originalChinese.trim())
            }
            inputJsonArray.put(item)
        }

        val prompt = """
            Bạn là chuyên gia dịch thuật và lồng tiếng video ngắn Douyin/TikTok sang Tiếng Việt cho hệ thống XT Thoáng AI.
            
            [Ngữ cảnh video]
            - Tiêu đề: ${if (videoTitle.isNotBlank()) videoTitle else "Video ngắn Douyin/TikTok"}
            - Chủ đề: ${if (videoCategory.isNotBlank()) videoCategory else "Đời sống, hài kịch, ẩm thực, công nghệ"}
            
            [Yêu cầu dịch thuật hàng loạt]
            1. Dịch toàn bộ mảng JSON các câu thoại Tiếng Trung sang Tiếng Việt, giữ đúng trường "id".
            2. Chuẩn văn phong lồng tiếng Việt Nam (tự nhiên, biểu cảm, ngắn gọn, đúng nhịp miệng).
            3. KHÔNG bỏ sót bất kỳ câu ngắn nào (kể cả câu cảm thán: 哇, 对, 走, 真的, 绝了, 好吃...).
            4. BẮT BUỘC chỉ trả về duy nhất một JSON Array hợp lệ gồm các object có trường "id" (số nguyên) và "vi" (chuỗi Tiếng Việt). Tuyệt đối không thêm lời dẫn giải ngoài JSON.
            
            Ví dụ định dạng đầu ra:
            [{"id": 1, "vi": "Oa, thơm quá!"}, {"id": 2, "vi": "Chào mọi người!"}]

            Dữ liệu cần dịch:
            ${inputJsonArray.toString()}
        """.trimIndent()

        val jsonBody = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply {
                            put("text", prompt)
                        })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.2)
                put("topP", 0.8)
                put("maxOutputTokens", 2048)
            })
        }

        for ((idx, currentKey) in keysToTry.withIndex()) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent?key=$currentKey"
            val request = Request.Builder()
                .url(url)
                .post(jsonBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            try {
                httpClient.newCall(request).execute().use { response ->
                    if (response.code in 400..403 || response.code == 429) {
                        val errBody = response.body?.string() ?: ""
                        Log.w(TAG, "Gemini Batch Key #$idx rejected/quota exceeded (${response.code}). Falling back to next key...")
                        return@use // thử key tiếp theo
                    }
                    if (!response.isSuccessful) return@use
                    val responseStr = response.body?.string() ?: return@use
                    val responseJson = JSONObject(responseStr)
                    val candidates = responseJson.optJSONArray("candidates") ?: return@use
                    val firstCandidate = candidates.optJSONObject(0) ?: return@use
                    val content = firstCandidate.optJSONObject("content") ?: return@use
                    val parts = content.optJSONArray("parts") ?: return@use
                    val part = parts.optJSONObject(0) ?: return@use
                    val rawText = part.optString("text")?.trim() ?: return@use

                    val cleanedJson = rawText.replace(Regex("^```json\\s*", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("^```\\s*"), "")
                        .replace(Regex("\\s*```$"), "")
                        .trim()

                    val startIdx = cleanedJson.indexOf('[')
                    val endIdx = cleanedJson.lastIndexOf(']')
                    if (startIdx == -1 || endIdx == -1 || endIdx <= startIdx) return@use

                    val jsonArrayStr = cleanedJson.substring(startIdx, endIdx + 1)
                    val array = JSONArray(jsonArrayStr)
                    val result = mutableMapOf<Int, String>()
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        val id = obj.optInt("id", -1)
                        val vi = obj.optString("vi", "").trim()
                        if (id != -1 && vi.isNotBlank()) {
                            val sanitizedVi = com.example.data.repository.TranslationRepository.sanitizeTranslatedSubtitles(vi)
                            result[id] = sanitizedVi
                        }
                    }
                    if (result.isNotEmpty()) {
                        return result
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Lỗi mạng khi gọi Gemini Batch với Key #$idx: ${e.message}")
            }
        }
        return null
    }

    private suspend fun <T> retryWithBackoff(
        maxRetries: Int = 3,
        initialDelayMs: Long = 400,
        factor: Double = 1.6,
        block: () -> T?
    ): T? {
        var currentDelay = initialDelayMs
        repeat(maxRetries) { attempt ->
            val result = block()
            if (result != null) return result
            if (attempt < maxRetries - 1) {
                delay(currentDelay)
                currentDelay = (currentDelay * factor).toLong()
            }
        }
        return null
    }

    // High-frequency short utterances (1-8 chars) ensuring ZERO skipped short segments
    private val SHORT_PHRASES_DICT = mapOf(
        "哇！" to "Oa!",
        "哇" to "Oa!",
        "哇塞" to "Trời ơi đỉnh quá!",
        "对！" to "Chuẩn luôn!",
        "对" to "Đúng vậy!",
        "对啊" to "Chuẩn rồi đấy!",
        "对对对" to "Đúng đúng đúng!",
        "走！" to "Đi thôi!",
        "走吧" to "Cùng đi nào!",
        "快走" to "Mau lên nào!",
        "绝了！" to "Đỉnh thật sự!",
        "绝了" to "Quá đỉnh luôn!",
        "太绝了！" to "Quá đỉnh luôn!",
        "太绝了" to "Đỉnh chóp thật sự!",
        "绝绝子" to "Đỉnh nóc kịch trần!",
        "真的假的？" to "Thật hay đùa vậy?",
        "真的假的" to "Thật hay đùa vậy?",
        "真的吗？" to "Thật á?",
        "真的吗" to "Thật sao?",
        "确实" to "Quả thực là vậy!",
        "等等！" to "Khoan đã!",
        "等等" to "Từ từ đã nào!",
        "别急" to "Đừng vội nhé!",
        "慢点" to "Chậm lại một chút!",
        "不是吧？" to "Không phải chứ?",
        "不是吧" to "Không đùa chứ?",
        "不会吧" to "Không thể nào?",
        "天呐" to "Trời đất ơi!",
        "我的天" to "Trời ơi là trời!",
        "救命" to "Ai cứu tôi với!",
        "太难了！" to "Khó quá đi!",
        "太难了" to "Sao mà khó dữ vậy!",
        "好嘞" to "Được luôn nhé!",
        "好的" to "Dạ vâng được ạ!",
        "好" to "Được rồi!",
        "来了！" to "Tới rồi đây!",
        "来了" to "Tới rồi đây!",
        "来咯" to "Đến đây nào!",
        "喂！" to "Alo!",
        "喂" to "Này bạn ơi!",
        "当然！" to "Dạ đương nhiên rồi!",
        "当然" to "Chắc chắn rồi!",
        "尴尬！" to "Ngại chín mặt!",
        "尴尬" to "Ngại ngùng ghê!",
        "太香了！" to "Thích quá đi!",
        "太香了" to "Thơm quá!",
        "尝尝！" to "Ăn thử đi nào!",
        "尝尝" to "Thử miếng xem sao!",
        "好吃！" to "Ngon tuyệt cú mèo!",
        "太好吃了" to "Ngon xuất sắc luôn!",
        "赶紧试试！" to "Thử ngay đi nào!",
        "赶紧的" to "Nhanh tay lên nào!",
        "太棒了" to "Tuyệt vời quá!",
        "厉害" to "Lợi hại thật sự!",
        "牛" to "Quá đỉnh luôn!",
        "安排" to "Triển khai ngay!",
        "搞定" to "Xong xuôi cả rồi!",
        "翻车" to "Toang thật rồi!",
        "拜拜！" to "Tạm biệt nha!",
        "拜拜" to "Chào tạm biệt nhé!"
    )

    private val SHORT_EXCLAMATIONS = listOf(
        "哇！" to "Oa",
        "哇" to "Oa",
        "等等" to "Khoan đã",
        "对" to "Đúng vậy",
        "走" to "Đi thôi",
        "来" to "Đến đây"
    )

    private val DOUYIN_SLANG_MAP = mapOf(
        "绝绝子" to "đỉnh nóc kịch trần",
        "老铁" to "cả nhà ơi",
        "老铁们" to "cả nhà mình ơi",
        "打卡" to "ghé thử",
        "拔草" to "thử ngay",
        "避坑" to "tránh bẫy",
        "翻车" to "toang",
        "剁手" to "chốt đơn",
        "YYDS" to "đỉnh của chóp",
        "破防" to "cay cú",
        "抠出三室一厅" to "muốn độn thổ"
    )
}

data class TranslationResult(
    val vietnameseText: String,
    val engineUsed: String,
    val isSuccess: Boolean,
    val warning: String? = null
)

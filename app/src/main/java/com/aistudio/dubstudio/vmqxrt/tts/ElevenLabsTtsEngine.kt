package com.aistudio.dubstudio.vmqxrt.tts

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class ElevenLabsVoiceCandidate(
    val voiceId: String,
    val name: String,
    val gender: String,
    val age: String,
    val descriptor: String
)

/**
 * ElevenLabsTtsEngine - Bộ tạo giọng đọc tiếng Việt dùng ElevenLabs API.
 * - Khóa đọc từ `BuildConfig.ELEVENLABS_API_KEY` (khai báo trong Secrets / .env.example).
 * - Model chính: `eleven_v3` (hỗ trợ tiếng Việt + biểu cảm), dự phòng tự động `eleven_flash_v2_5`.
 * - Không giả lập âm thanh khi thiếu khóa hoặc lỗi mạng (`Rule 4`).
 */
object ElevenLabsTtsEngine {
    private const val TAG = "ElevenLabsTtsEngine"
    private const val BASE_URL = "https://api.elevenlabs.io/v1"
    private const val MODEL_PRIMARY = "eleven_v3"
    private const val MODEL_FALLBACK = "eleven_flash_v2_5"
    private const val PLACEHOLDER_KEY = "ELEVENLABS_API_KEY_DEFAULT_VALUE"

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private var activeMediaPlayer: MediaPlayer? = null

    fun resolveApiKey(): String? {
        val raw = BuildConfig.ELEVENLABS_API_KEY.trim()
        if (raw.isBlank() || raw == PLACEHOLDER_KEY) return null
        return raw
    }

    fun requireApiKey(): String {
        return resolveApiKey()
            ?: throw IllegalStateException(
                "Chưa có khóa ELEVENLABS_API_KEY trong mục Secrets của AI Studio. Hãy thêm khóa ElevenLabs vào Secrets rồi build lại app."
            )
    }

    /**
     * Chọn 3 giọng khác nhau từ danh sách JSON `/v1/voices` phù hợp nhất với (nam/nữ, độ tuổi).
     */
    fun selectTopThreeVoicesFromJson(
        voicesJson: String,
        preferences: ElevenLabsVoicePreferences
    ): List<ElevenLabsVoiceCandidate> {
        val root = JSONObject(voicesJson)
        val arr = root.optJSONArray("voices") ?: return emptyList()
        val candidates = mutableListOf<Pair<Int, ElevenLabsVoiceCandidate>>()

        val wantedGender = preferences.gender.elevenLabsLabel
        val wantedAge = preferences.age.elevenLabsLabel

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val voiceId = obj.optString("voice_id", "").trim()
            val name = obj.optString("name", "").trim()
            if (voiceId.isBlank() || name.isBlank()) continue

            val labels = obj.optJSONObject("labels")
            val gender = labels?.optString("gender", "")?.trim()?.lowercase().orEmpty()
            val age = labels?.optString("age", "")?.trim()?.lowercase().orEmpty()
            val desc = labels?.optString("description", "")?.trim().orEmpty()
            val accent = labels?.optString("accent", "")?.trim().orEmpty()

            var score = 0
            if (gender == wantedGender) {
                score += 100
            } else if (gender.isBlank()) {
                score += 10
            }

            if (age == wantedAge) {
                score += 45
            } else if (
                (wantedAge == "young" && age == "middle_aged") ||
                (wantedAge == "middle_aged" && (age == "young" || age == "old")) ||
                (wantedAge == "old" && age == "middle_aged")
            ) {
                score += 15
            }

            val combinedMeta = "$desc $accent $name".lowercase()
            if ("vietnam" in combinedMeta || "multi" in combinedMeta || "warm" in combinedMeta || "clear" in combinedMeta) {
                score += 10
            }

            val descriptor = listOfNotNull(
                if (gender == "male") "Nam" else if (gender == "female") "Nữ" else null,
                when (age) {
                    "young" -> "Trẻ"
                    "middle_aged" -> "Trung niên"
                    "old" -> "Chín chắn"
                    else -> null
                },
                desc.ifBlank { accent.ifBlank { null } }
            ).joinToString(" • ").ifBlank { "Giọng ElevenLabs" }

            candidates.add(
                score to ElevenLabsVoiceCandidate(
                    voiceId = voiceId,
                    name = name,
                    gender = gender,
                    age = age,
                    descriptor = descriptor
                )
            )
        }

        return candidates
            .sortedByDescending { it.first }
            .map { it.second }
            .distinctBy { it.voiceId }
            .take(3)
    }

    suspend fun fetchMatchingTop3Voices(
        preferences: ElevenLabsVoicePreferences,
        apiKey: String = requireApiKey()
    ): Result<List<ElevenLabsVoiceCandidate>> = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url("$BASE_URL/voices")
                .addHeader("xi-api-key", apiKey)
                .addHeader("Accept", "application/json")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(formatHttpError(response.code, bodyStr))
                    )
                }
                val top3 = selectTopThreeVoicesFromJson(bodyStr, preferences)
                if (top3.size < 3) {
                    return@withContext Result.failure(
                        IllegalStateException("Tài khoản ElevenLabs chỉ trả về ${top3.size}/3 giọng khả dụng.")
                    )
                }
                Result.success(top3)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to fetch ElevenLabs voices", e)
            Result.failure(e)
        }
    }

    suspend fun generateThreeSampleAuditions(
        context: Context,
        projectId: String,
        sampleText: String,
        preferences: ElevenLabsVoicePreferences
    ): Result<List<ElevenLabsVoiceSample>> = withContext(Dispatchers.IO) {
        val apiKey = try {
            requireApiKey()
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        val voices = fetchMatchingTop3Voices(preferences, apiKey).getOrElse { err ->
            return@withContext Result.failure(err)
        }

        val sampleDir = File(context.cacheDir, "elevenlabs_samples/${projectId.ifBlank { "default" }}")
        if (sampleDir.exists()) {
            sampleDir.deleteRecursively()
        }
        sampleDir.mkdirs()

        val samples = mutableListOf<ElevenLabsVoiceSample>()
        for ((idx, candidate) in voices.withIndex()) {
            val outFile = File(sampleDir, "sample_${idx + 1}_${candidate.voiceId}.mp3")
            val synthRes = synthesizeSpeechToFile(
                text = sampleText,
                voiceId = candidate.voiceId,
                preferences = preferences,
                outputFile = outFile,
                apiKey = apiKey,
                forceOverwrite = true
            )
            val file = synthRes.getOrElse { err ->
                return@withContext Result.failure(
                    IllegalStateException("Lỗi tạo mẫu #${idx + 1} (${candidate.name}): ${err.localizedMessage ?: err.message}", err)
                )
            }
            val durationMs = probeAudioDurationMs(file)
            samples.add(
                ElevenLabsVoiceSample(
                    sampleNumber = idx + 1,
                    voiceId = candidate.voiceId,
                    voiceName = candidate.name,
                    voiceDescriptor = candidate.descriptor,
                    audioFilePath = file.absolutePath,
                    durationMs = durationMs
                )
            )
        }
        Result.success(samples)
    }

    suspend fun synthesizeSpeechToFile(
        text: String,
        voiceId: String,
        preferences: ElevenLabsVoicePreferences,
        outputFile: File,
        apiKey: String = requireApiKey(),
        forceOverwrite: Boolean = false
    ): Result<File> = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Nội dung lời đọc bị rỗng."))
        }
        if (voiceId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Chưa chọn giọng ElevenLabs hợp lệ."))
        }

        outputFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
        if (!forceOverwrite && outputFile.exists() && outputFile.length() > 1024L) {
            return@withContext Result.success(outputFile)
        }
        if (outputFile.exists()) {
            outputFile.delete()
        }

        // Thử model chính eleven_v3 (biểu cảm tiếng Việt); nếu HTTP 400/422 thử eleven_flash_v2_5
        val primaryAttempt = executeTtsPost(
            text = cleanText,
            voiceId = voiceId,
            modelId = MODEL_PRIMARY,
            preferences = preferences,
            outputFile = outputFile,
            apiKey = apiKey
        )
        if (primaryAttempt.isSuccess) {
            return@withContext primaryAttempt
        }

        val errCode = (primaryAttempt.exceptionOrNull() as? ElevenLabsHttpException)?.statusCode
        if (errCode == 400 || errCode == 404 || errCode == 422) {
            Log.w(TAG, "Model $MODEL_PRIMARY returned HTTP $errCode; retrying with $MODEL_FALLBACK")
            return@withContext executeTtsPost(
                text = cleanText,
                voiceId = voiceId,
                modelId = MODEL_FALLBACK,
                preferences = preferences,
                outputFile = outputFile,
                apiKey = apiKey
            )
        }

        primaryAttempt
    }

    private fun executeTtsPost(
        text: String,
        voiceId: String,
        modelId: String,
        preferences: ElevenLabsVoicePreferences,
        outputFile: File,
        apiKey: String
    ): Result<File> {
        return try {
            val payload = JSONObject().apply {
                put("text", text)
                put("model_id", modelId)
                put("language_code", "vi")
                put("voice_settings", JSONObject().apply {
                    put("stability", preferences.emotion.stability.toDouble())
                    put("similarity_boost", preferences.emotion.similarityBoost.toDouble())
                    put("style", preferences.emotion.style.toDouble())
                    put("speed", preferences.speed.factor.coerceIn(0.7f, 1.2f).toDouble())
                    put("use_speaker_boost", true)
                })
            }.toString()

            val request = Request.Builder()
                .url("$BASE_URL/text-to-speech/$voiceId?output_format=mp3_44100_128")
                .addHeader("xi-api-key", apiKey)
                .addHeader("Accept", "audio/mpeg")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    return Result.failure(
                        ElevenLabsHttpException(response.code, formatHttpError(response.code, errBody))
                    )
                }
                val audioBytes = response.body?.bytes()
                    ?: return Result.failure(IllegalStateException("ElevenLabs trả về dữ liệu rỗng."))
                if (audioBytes.size <= 1024) {
                    return Result.failure(IllegalStateException("File âm thanh ElevenLabs quá nhỏ (${audioBytes.size} bytes)."))
                }

                FileOutputStream(outputFile).use { fos ->
                    fos.write(audioBytes)
                    fos.flush()
                    fos.fd.sync()
                }
                if (outputFile.exists() && outputFile.length() > 1024L) {
                    Result.success(outputFile)
                } else {
                    Result.failure(IllegalStateException("Không ghi được file MP3 ra bộ nhớ."))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "ElevenLabs TTS request failed ($modelId)", e)
            Result.failure(e)
        }
    }

    fun probeAudioDurationMs(file: File): Long {
        if (!file.exists() || file.length() <= 1024L) return 0L
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    fun playAudioFile(
        filePath: String,
        onComplete: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        val file = File(filePath)
        if (!file.exists() || file.length() <= 1024L) {
            onError("Không tìm thấy tệp âm thanh để phát.")
            return
        }
        stopAudioPlayback()
        try {
            activeMediaPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                setOnCompletionListener {
                    stopAudioPlayback()
                    onComplete()
                }
                setOnErrorListener { _, what, extra ->
                    stopAudioPlayback()
                    onError("Lỗi phát âm thanh (mã $what/$extra).")
                    true
                }
                start()
            }
        } catch (e: Exception) {
            stopAudioPlayback()
            onError(e.localizedMessage ?: "Không thể phát tệp âm thanh.")
        }
    }

    fun stopAudioPlayback() {
        try {
            activeMediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            activeMediaPlayer?.release()
        } catch (_: Exception) {
        }
        activeMediaPlayer = null
    }

    private fun formatHttpError(code: Int, body: String): String {
        return when (code) {
            401 -> "Khóa ELEVENLABS_API_KEY không hợp lệ hoặc đã hết hạn (HTTP 401)."
            402 -> "Tài khoản ElevenLabs không đủ gói cước hoặc ký tự (HTTP 402)."
            429 -> "ElevenLabs giới hạn tốc độ hoặc hết ký tự trong tháng (HTTP 429)."
            else -> "ElevenLabs trả lỗi HTTP $code: ${body.take(180)}"
        }
    }

    private class ElevenLabsHttpException(val statusCode: Int, message: String) : IllegalStateException(message)
}

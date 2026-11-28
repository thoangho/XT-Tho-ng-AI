package com.aistudio.dubstudio.vmqxrt.network

import android.content.Context
import android.util.Log
import com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.example.data.network.TranslationService
import com.example.data.video.AudioExtractorHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * GeminiAudioSubtitler - Hệ thống bóc tách âm thanh và tạo phụ đề tự động (STT + Dịch thuật)
 * Sử dụng Firebase AI Logic (`Firebase.ai`) với model `gemini-3.8-flash` (không cần API Key).
 */
class GeminiAudioSubtitler(
    private val apiKeyManager: ApiKeyManager = ApiKeyManager
) {
    companion object {
        private const val TAG = "GeminiAudioSubtitler"

        val defaultInstance: GeminiAudioSubtitler by lazy {
            GeminiAudioSubtitler(ApiKeyManager.instance)
        }
    }

    /**
     * Bóc tách âm thanh từ video/audio và tạo phụ đề bằng Firebase AI Logic.
     */
    suspend fun extractAudioAndGenerateSubtitles(
        context: Context,
        audioOrVideoFile: File,
        userApiKey: String? = null,
        videoTitle: String = "",
        projectId: String = ""
    ): Result<List<SubtitleSegment>> = withContext(Dispatchers.IO) {
        if (!audioOrVideoFile.exists() || audioOrVideoFile.length() < 1000) {
            return@withContext Result.failure(IllegalArgumentException("Tệp đầu vào không tồn tại hoặc rỗng."))
        }

        val name = audioOrVideoFile.name.lowercase()
        val isAudioOnly = name.endsWith(".m4a") || name.endsWith(".wav") || name.endsWith(".mp3") || name.endsWith(".aac")

        val targetAudioFile = if (isAudioOnly) {
            audioOrVideoFile
        } else {
            Log.d(TAG, "Đang bóc tách âm thanh từ video: ${audioOrVideoFile.name}...")
            val audioResult = AudioExtractorHelper.extractAudioFromVideo(context, audioOrVideoFile)
            if (audioResult == null || !audioResult.audioFile.exists()) {
                return@withContext Result.failure(IllegalStateException("Không thể trích xuất luồng âm thanh từ video."))
            }
            audioResult.audioFile
        }

        generateSubtitlesFromAudioFile(
            context = context,
            audioFile = targetAudioFile,
            userApiKey = userApiKey,
            videoTitle = videoTitle,
            projectId = projectId
        )
    }

    /**
     * Gửi tệp âm thanh (M4A/WAV/MP3) qua Firebase AI Logic (`gemini-3.8-flash`)
     * để bóc tách lời thoại và mốc thời gian.
     */
    suspend fun generateSubtitlesFromAudioFile(
        context: Context? = null,
        audioFile: File,
        userApiKey: String? = null,
        videoTitle: String = "",
        projectId: String = ""
    ): Result<List<SubtitleSegment>> = withContext(Dispatchers.IO) {
        if (!audioFile.exists() || audioFile.length() < 1000) {
            return@withContext Result.failure(IllegalArgumentException("Tệp âm thanh không hợp lệ."))
        }

        val result = FirebaseGeminiService.transcribeAndTranslateAudio(
            audioFile = audioFile,
            videoTitle = videoTitle,
            projectId = projectId
        )

        result.map { segments ->
            segments.map { seg ->
                seg.copy(vietnameseText = TranslationService.sanitizeForTts(seg.vietnameseText))
            }
        }
    }

    /**
     * Xuất danh sách phụ đề ra định dạng tệp chuẩn SRT
     */
    fun formatSegmentsToSrt(segments: List<SubtitleSegment>): String {
        val sb = StringBuilder()
        segments.sortedBy { it.startTimeMs }.forEachIndexed { index, seg ->
            sb.append("${index + 1}\n")
            sb.append("${formatTimestamp(seg.startTimeMs)} --> ${formatTimestamp(seg.endTimeMs)}\n")
            sb.append("${seg.vietnameseText.ifBlank { seg.originalChinese }}\n\n")
        }
        return sb.toString().trim()
    }

    private fun formatTimestamp(ms: Long): String {
        val totalSec = ms / 1000
        val millis = ms % 1000
        val hours = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        val secs = totalSec % 60
        return String.format("%02d:%02d:%02d,%03d", hours, mins, secs, millis)
    }
}

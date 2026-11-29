package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager
import com.aistudio.dubstudio.vmqxrt.model.DubbingConfig
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.network.GeminiAudioSubtitler
import com.aistudio.dubstudio.vmqxrt.tts.EdgeTTSEngine
import com.aistudio.dubstudio.vmqxrt.tts.NeuralVoice
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * DubbingViewModel - Quản lý tiến trình Lồng tiếng Neural AI & Ghép Video FFmpeg an toàn tuyệt đối
 *
 * QUY TẮC AN TOÀN:
 * 1. Không dùng bất kỳ import nào từ com.example.data.*
 * 2. Chặn đứng bẫy file 0-byte: Nếu có BẤT KỲ câu nào thất bại -> HỦY TIẾN TRÌNH FFMPEG NGAY LẬP TỨC.
 * 3. Chỉ thực thi ghép video khi 100% tệp âm thanh đạt chuẩn (> 1024 bytes).
 */
class DubbingViewModel(application: Application? = null) : AndroidViewModel(application ?: Application()) {

    private val TAG = "DubbingViewModel"
    private var appContext: Context? = application?.applicationContext
    private var dubbingConfig: DubbingConfig = DubbingConfig()

    private val _dubbingProgress = MutableStateFlow(0)
    val dubbingProgress: StateFlow<Int> = _dubbingProgress.asStateFlow()

    private val _statusText = MutableStateFlow("Sẵn sàng")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _isDubbing = MutableStateFlow(false)
    val isDubbing: StateFlow<Boolean> = _isDubbing.asStateFlow()

    private val _generatedAudioFiles = MutableStateFlow<List<File>>(emptyList())
    val generatedAudioFiles: StateFlow<List<File>> = _generatedAudioFiles.asStateFlow()

    fun initService(context: Context) {
        this.appContext = context.applicationContext
    }

    fun updateDubbingConfig(config: DubbingConfig) {
        this.dubbingConfig = config
    }

    /**
     * Bóc tách phụ đề và dịch thuật tự động bằng Gemini AI Multimodal
     */
    fun extractSubtitlesWithGemini(
        context: Context,
        audioOrVideoFile: File,
        videoTitle: String = "",
        projectId: String = "",
        onResult: (Result<List<SubtitleSegment>>) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val userApiKey = ApiKeyManager.instance.getApiKey(context)
            val result = GeminiAudioSubtitler.defaultInstance.extractAudioAndGenerateSubtitles(
                context = context,
                audioOrVideoFile = audioOrVideoFile,
                userApiKey = userApiKey,
                videoTitle = videoTitle,
                projectId = projectId
            )
            withContext(Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    /**
     * Làm sạch văn bản trước khi đưa vào bộ đọc TTS
     */
    private fun sanitizeForTts(text: String): String {
        return text.trim()
            .replace(Regex("[\\[\\]()（）{}【】]"), " ")
            .replace(Regex("[#*~`_^|\\\\]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Tạo file âm thanh lồng tiếng cho từng câu thoại riêng biệt
     * Đảm bảo tệp được flush hoàn toàn xuống ổ đĩa và dung lượng > 1024 bytes.
     */
    suspend fun generateTTSAudioForSentence(text: String, segmentId: Long = 0L): File? {
        return generateTTSAudioForSentenceWithResult(text, segmentId).getOrNull()
    }

    suspend fun generateTTSAudioForSentenceWithResult(text: String, segmentId: Long = 0L): Result<File> = withContext(Dispatchers.IO) {
        val sanitized = sanitizeForTts(text)
        if (sanitized.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Câu thoại trống sau khi làm sạch."))
        }

        val cacheBase = appContext?.cacheDir ?: File("/tmp")
        val cacheDir = File(cacheBase, "dubbing_audio").apply { if (!exists()) mkdirs() }
        val voice = NeuralVoice.fromId(dubbingConfig.voiceId)

        val outputFile = File(cacheDir, "dub_seg_${segmentId}_${System.currentTimeMillis()}_${voice.voiceId}.mp3")

        val genResult = EdgeTTSEngine.generateTtsToFileWithResult(sanitized, voice, outputFile)
        if (genResult.isSuccess && outputFile.exists() && outputFile.length() > 1024) {
            Result.success(outputFile)
        } else {
            if (outputFile.exists()) {
                outputFile.delete()
            }
            Result.failure(
                genResult.exceptionOrNull()
                    ?: IllegalStateException("Không tạo được file âm thanh > 1KB từ Edge-TTS.")
            )
        }
    }

    /**
     * Tiến trình lồng tiếng theo danh sách SubtitleSegment (Kiểm tra toàn vẹn 100%)
     */
    fun processSegmentsDubbing(segments: List<SubtitleSegment>, config: DubbingConfig? = null) {
        val currentConfig = config ?: dubbingConfig
        this.dubbingConfig = currentConfig

        viewModelScope.launch {
            if (segments.isEmpty()) {
                _statusText.value = "Danh sách phụ đề trống"
                _dubbingProgress.value = 0
                return@launch
            }

            _isDubbing.value = true
            _dubbingProgress.value = 0
            val total = segments.size
            val audioResults = mutableListOf<File>()

            for (index in segments.indices) {
                val segment = segments[index]
                val current = index + 1
                val percentInt = ((current.toFloat() / total) * 100).toInt().coerceIn(0, 99)
                _statusText.value = "Đang tạo giọng đọc $current/$total: \"${segment.vietnameseText.take(20)}...\""
                _dubbingProgress.value = percentInt

                val audioResult = generateTTSAudioForSentenceWithResult(segment.vietnameseText, segment.id)
                val audioFile = audioResult.getOrNull()

                // BẪY KIỂM ĐỊNH TOÀN VẸN: NẾU BẤT KỲ CÂU NÀO LỖI HOẶC <= 1024 BYTES -> HỦY NGAY LẬP TỨC
                if (audioFile == null || !audioFile.exists() || audioFile.length() <= 1024) {
                    val reason = audioResult.exceptionOrNull()?.localizedMessage ?: "Tệp âm thanh <= 1KB"
                    Log.e(TAG, "LỖI CHẶN ĐỨNG: Câu #$current tạo thất bại ($reason)! Hủy tiến trình.")
                    _isDubbing.value = false
                    _dubbingProgress.value = 0
                    _statusText.value = "LỖI: Câu #$current (\"${segment.vietnameseText.take(15)}...\"): $reason. Đã hủy tiến trình!"

                    audioResults.forEach { if (it.exists()) it.delete() }
                    _generatedAudioFiles.value = emptyList()
                    return@launch
                }

                audioResults.add(audioFile)
            }

            // Đạt chuẩn 100% tệp âm thanh
            _generatedAudioFiles.value = audioResults
            _isDubbing.value = false
            _dubbingProgress.value = 100
            _statusText.value = "Tạo lồng tiếng hoàn tất 100% (${audioResults.size}/$total câu đạt chuẩn)!"
        }
    }

    /**
     * Ghép danh sách âm thanh lồng tiếng vào video gốc bằng FFmpeg:
     * 1. Kiểm tra 100% file âm thanh hợp lệ (> 1024 bytes).
     * 2. Sinh concat_list.txt chuẩn.
     * 3. Thực thi FFmpeg ghép nối master audio và mux vào video với -shortest.
     */
    fun stitchDubbedAudioWithVideo(
        context: Context,
        inputVideo: File,
        audioFiles: List<File>,
        outputFile: File,
        onComplete: (Boolean, File?) -> Unit
    ) {
        viewModelScope.launch {
            val validFiles = audioFiles.filter { it.exists() && it.length() > 1024 }
            if (!inputVideo.exists() || validFiles.size != audioFiles.size || validFiles.isEmpty()) {
                _statusText.value = "LỖI: Danh sách âm thanh không đạt chuẩn hoặc video gốc không tồn tại"
                _isDubbing.value = false
                onComplete(false, null)
                return@launch
            }

            _isDubbing.value = true
            _statusText.value = "Bước 1/2: Đang ghép nối ${validFiles.size} đoạn âm thanh lồng tiếng..."
            _dubbingProgress.value = 30

            var concatError: String? = null
            val mergedAudioFile = withContext(Dispatchers.IO) {
                var concatListFile: File? = null
                val masterAudio = File(context.cacheDir, "master_dubbed_${System.currentTimeMillis()}.m4a")
                try {
                    val cacheDir = context.cacheDir
                    concatListFile = File(cacheDir, "concat_list_${System.currentTimeMillis()}.txt")

                    val sb = StringBuilder()
                    for (file in validFiles) {
                        val safePath = file.absolutePath.replace("'", "'\\''")
                        sb.append("file '$safePath'\n")
                    }
                    concatListFile.writeText(sb.toString())

                    val concatCmd = "-f concat -safe 0 -i \"${concatListFile.absolutePath}\" -c:a aac -b:a 192k -ar 44100 \"${masterAudio.absolutePath}\" -y"
                    val session = FFmpegKit.execute(concatCmd)

                    if (ReturnCode.isSuccess(session.returnCode) && masterAudio.exists() && masterAudio.length() > 1024) {
                        masterAudio
                    } else {
                        if (masterAudio.exists()) masterAudio.delete()
                        concatError = session.output.ifBlank { "Mã lỗi FFmpeg: ${session.returnCode.value}" }
                        null
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    if (masterAudio.exists()) masterAudio.delete()
                    throw e
                } catch (t: Throwable) {
                    if (masterAudio.exists()) masterAudio.delete()
                    concatError = t.localizedMessage ?: t.message ?: "Ngoại lệ khi ghép âm thanh"
                    Log.e(TAG, "Lỗi tạo file master audio: $concatError", t)
                    null
                } finally {
                    concatListFile?.delete()
                }
            }

            if (mergedAudioFile == null || !mergedAudioFile.exists() || mergedAudioFile.length() <= 1024) {
                _isDubbing.value = false
                _dubbingProgress.value = 0
                _statusText.value = "Lỗi ghép âm thanh lồng tiếng: ${concatError ?: "Không tạo được tệp master audio"}"
                onComplete(false, null)
                return@launch
            }

            _statusText.value = "Bước 2/2: Đang hòa trộn âm thanh vào video gốc..."
            _dubbingProgress.value = 75

            var mergeError: String? = null
            val success = withContext(Dispatchers.IO) {
                try {
                    val mergeCmd = "-i \"${inputVideo.absolutePath}\" -i \"${mergedAudioFile.absolutePath}\" " +
                            "-c:v copy -c:a aac -b:a 192k -map 0:v:0 -map 1:a:0 -shortest \"${outputFile.absolutePath}\" -y"
                    val session = FFmpegKit.execute(mergeCmd)
                    val ok = ReturnCode.isSuccess(session.returnCode) && outputFile.exists() && outputFile.length() > 1024
                    if (!ok) {
                        if (outputFile.exists()) outputFile.delete()
                        mergeError = session.output.ifBlank { "Mã lỗi FFmpeg: ${session.returnCode.value}" }
                    }
                    ok
                } catch (e: kotlinx.coroutines.CancellationException) {
                    if (outputFile.exists()) outputFile.delete()
                    throw e
                } catch (t: Throwable) {
                    if (outputFile.exists()) outputFile.delete()
                    mergeError = t.localizedMessage ?: t.message ?: "Ngoại lệ khi ghép video & audio"
                    Log.e(TAG, "Lỗi merge video & audio: $mergeError", t)
                    false
                } finally {
                    mergedAudioFile.delete()
                }
            }

            _isDubbing.value = false
            _dubbingProgress.value = if (success) 100 else 0
            _statusText.value = if (success) {
                "Hoàn tất ghép video lồng tiếng thành công!"
            } else {
                "Ghép video thất bại: ${mergeError ?: "Không rõ nguyên nhân"}"
            }
            onComplete(success, if (success) outputFile else null)
        }
    }

    /**
     * Nghe thử giọng đọc trước khi lồng tiếng bằng EdgeTTSEngine
     */
    fun previewVoice(context: Context, text: String, onFinished: (() -> Unit)? = null) {
        viewModelScope.launch {
            val voice = NeuralVoice.fromId(dubbingConfig.voiceId)
            val result = EdgeTTSEngine.previewVoiceWithResult(context, text, voice, onFinished)
            if (result.isFailure) {
                val err = result.exceptionOrNull()?.localizedMessage ?: "Không thể phát giọng đọc thử"
                _statusText.value = "Lỗi nghe thử giọng (${voice.displayName}): $err"
                onFinished?.invoke()
            }
        }
    }

    fun stopDubbing() {
        EdgeTTSEngine.stopPreview()
        _isDubbing.value = false
        _dubbingProgress.value = 0
        _statusText.value = "Đã dừng lồng tiếng"
    }

    override fun onCleared() {
        super.onCleared()
        EdgeTTSEngine.stopPreview()
    }
}

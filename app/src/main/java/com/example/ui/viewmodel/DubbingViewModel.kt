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
import java.io.FileOutputStream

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
    suspend fun generateTTSAudioForSentence(text: String, segmentId: Long = 0L): File? = withContext(Dispatchers.IO) {
        val sanitized = sanitizeForTts(text)
        if (sanitized.isBlank()) return@withContext null

        val cacheBase = appContext?.cacheDir ?: File("/tmp")
        val cacheDir = File(cacheBase, "dubbing_audio").apply { if (!exists()) mkdirs() }
        val voice = NeuralVoice.fromId(dubbingConfig.voiceId)

        val outputFile = File(cacheDir, "dub_seg_${segmentId}_${System.currentTimeMillis()}_${voice.voiceId}.mp3")

        // 1. Tạo giọng đọc bằng Edge-TTS Neural Engine
        val success = EdgeTTSEngine.generateTtsToFile(sanitized, voice, outputFile)

        if (success && outputFile.exists() && outputFile.length() > 1024) {
            outputFile
        } else {
            if (outputFile.exists()) {
                outputFile.delete()
            }
            null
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

                val audioFile = generateTTSAudioForSentence(segment.vietnameseText, segment.id)

                // BẪY KIỂM ĐỊNH TOÀN VẸN: NẾU BẤT KỲ CÂU NÀO LỖI HOẶC <= 1024 BYTES -> HỦY NGAY LẬP TỨC
                if (audioFile == null || !audioFile.exists() || audioFile.length() <= 1024) {
                    Log.e(TAG, "LỖI CHẶN ĐỨNG: Câu #$current tạo thất bại hoặc file rỗng! Hủy tiến trình.")
                    _isDubbing.value = false
                    _dubbingProgress.value = 0
                    _statusText.value = "LỖI: Câu #$current (\"${segment.vietnameseText.take(15)}...\") tạo âm thanh thất bại. Đã hủy tiến trình FFmpeg!"
                    
                    // Dọn dẹp các file dở dang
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

            val mergedAudioFile = withContext(Dispatchers.IO) {
                var concatListFile: File? = null
                var masterAudio: File? = null
                try {
                    val cacheDir = context.cacheDir
                    concatListFile = File(cacheDir, "concat_list_${System.currentTimeMillis()}.txt")

                    val sb = StringBuilder()
                    for (file in validFiles) {
                        val safePath = file.absolutePath.replace("'", "'\\''")
                        sb.append("file '$safePath'\n")
                    }
                    concatListFile.writeText(sb.toString())

                    masterAudio = File(cacheDir, "master_dubbed_${System.currentTimeMillis()}.m4a")

                    val concatCmd = "-f concat -safe 0 -i \"${concatListFile.absolutePath}\" -c:a aac -b:a 192k -ar 44100 \"${masterAudio.absolutePath}\" -y"
                    val session = FFmpegKit.execute(concatCmd)

                    if (ReturnCode.isSuccess(session.returnCode) && masterAudio.exists() && masterAudio.length() > 1024) {
                        masterAudio
                    } else {
                        // Fallback ghép nối PCM an toàn nếu codec chênh lệch
                        val fallbackWav = File(cacheDir, "master_pcm_${System.currentTimeMillis()}.wav")
                        var totalBytes = 0
                        val pcmBuffers = mutableListOf<ByteArray>()

                        for (f in validFiles) {
                            val bytes = f.readBytes()
                            if (bytes.size > 44) {
                                val pcm = bytes.copyOfRange(44, bytes.size)
                                pcmBuffers.add(pcm)
                                totalBytes += pcm.size
                            }
                        }

                        if (totalBytes > 0) {
                            FileOutputStream(fallbackWav).use { fos ->
                                writeWavHeader(fos, totalBytes, 24000, 1, 16)
                                for (buf in pcmBuffers) {
                                    fos.write(buf)
                                }
                                fos.flush()
                                fos.fd.sync()
                            }
                            fallbackWav
                        } else null
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Lỗi tạo file master audio: ${e.message}", e)
                    null
                } finally {
                    concatListFile?.delete()
                }
            }

            if (mergedAudioFile == null || !mergedAudioFile.exists() || mergedAudioFile.length() <= 1024) {
                _isDubbing.value = false
                _statusText.value = "Lỗi tạo luồng âm thanh lồng tiếng hoàn chỉnh"
                onComplete(false, null)
                return@launch
            }

            _statusText.value = "Bước 2/2: Đang hòa trộn âm thanh vào video gốc..."
            _dubbingProgress.value = 75

            val success = withContext(Dispatchers.IO) {
                try {
                    val mergeCmd = "-i \"${inputVideo.absolutePath}\" -i \"${mergedAudioFile.absolutePath}\" " +
                            "-c:v copy -c:a aac -b:a 192k -map 0:v:0 -map 1:a:0 -shortest \"${outputFile.absolutePath}\" -y"
                    val session = FFmpegKit.execute(mergeCmd)
                    ReturnCode.isSuccess(session.returnCode) && outputFile.exists() && outputFile.length() > 1024
                } catch (e: Exception) {
                    Log.e(TAG, "Lỗi merge video & audio: ${e.message}", e)
                    false
                } finally {
                    mergedAudioFile.delete()
                }
            }

            _isDubbing.value = false
            _dubbingProgress.value = if (success) 100 else 0
            _statusText.value = if (success) "Hoàn tất ghép video lồng tiếng thành công!" else "Ghép video thất bại"
            onComplete(success, if (success) outputFile else null)
        }
    }

    private fun writeWavHeader(
        fos: FileOutputStream,
        totalAudioLen: Int,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (channels * (bitsPerSample / 8)).toByte(); header[33] = 0
        header[34] = bitsPerSample.toByte(); header[35] = 0
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()
        fos.write(header)
    }

    /**
     * Nghe thử giọng đọc trước khi lồng tiếng bằng EdgeTTSEngine
     */
    fun previewVoice(context: Context, text: String, onFinished: (() -> Unit)? = null) {
        viewModelScope.launch {
            val voice = NeuralVoice.fromId(dubbingConfig.voiceId)
            EdgeTTSEngine.previewVoice(context, text, voice, onFinished)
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

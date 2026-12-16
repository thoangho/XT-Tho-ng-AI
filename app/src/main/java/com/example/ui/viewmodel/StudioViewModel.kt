package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.StudioDatabase
import com.example.data.remote.CloudProject
import com.example.data.remote.CloudSubtitleSegment
import com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.network.FirebaseGeminiService
import com.aistudio.dubstudio.vmqxrt.network.GeminiAudioSubtitler
import com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry
import com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper
import com.aistudio.dubstudio.vmqxrt.network.SubtitleExtractionMerger
import com.aistudio.dubstudio.vmqxrt.model.DubbingConfig
import com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsTtsEngine
import com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsVoicePreferences
import com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsVoiceSample
import com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec
import com.aistudio.dubstudio.vmqxrt.tts.Stage4VoiceChunkHelper
import com.aistudio.dubstudio.vmqxrt.tts.VoiceChunkStatus
import com.aistudio.dubstudio.vmqxrt.tts.VoiceGenderOption
import com.aistudio.dubstudio.vmqxrt.tts.VoiceScriptChunk
import com.example.data.model.MaskConfig
import com.example.data.model.SubtitleConfig
import com.example.data.model.SubtitleRoi
import com.example.data.model.VideoProject
import com.example.data.model.VoiceOption
import com.example.data.network.TranslationService
import com.example.data.repository.TranslationRepository
import com.example.data.subtitle.SubtitleFileService
import com.example.data.tts.VoiceDubbingService
import com.aistudio.dubstudio.vmqxrt.video.AudioExtractorHelper
import com.aistudio.dubstudio.vmqxrt.video.Stage5ExportHelper
import com.example.data.video.FFmpegOptions
import com.example.data.video.VideoExportService
import com.example.data.video.VideoFrameExtractor
import com.example.data.video.VideoImportService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import com.example.data.network.ApiKeyException
import com.example.util.BatteryHelper
import com.example.util.BatteryInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import android.widget.Toast
import java.io.File

data class StudioUiState(
    val activeProject: VideoProject? = null,
    val allProjects: List<VideoProject> = emptyList(),
    val segments: List<SubtitleSegment> = emptyList(),
    val currentPlaybackTimeMs: Long = 0,
    val isPlaying: Boolean = false,
    val isProcessing: Boolean = false,
    val processingStage: Int = 1,
    val processingStageTitle: String = "",
    val processingProgress: Float = 0f,
    val processingLogs: List<String> = emptyList(),
    val processingTitle: String = "Tiến trình Xử lý Rexth",
    val processingSubtitle: String = "Đang xử lý nền theo từng đoạn nhỏ",
    val processingStep1Label: String = "[1/2] Tách khung hình & Đọc chữ trên hình",
    val processingStep2Label: String = "[2/2] Nhận dạng giọng nói & Gộp bảng chữ gốc",
    val selectedTab: Int = 0, // 0: Khoanh vùng, 1: Bảng chữ gốc, 2: Duyệt dịch, 3: Lồng tiếng, 4: Xuất bản
    val stage3Glossary: List<GlossaryEntry> = emptyList(),
    val voicePreferences: ElevenLabsVoicePreferences = ElevenLabsVoicePreferences(),
    val voiceSamples: List<ElevenLabsVoiceSample> = emptyList(),
    val selectedSampleVoiceId: String = "",
    val isGeneratingVoiceSamples: Boolean = false,
    val voiceSampleStatusMessage: String = "",
    val lockedVoiceSpec: LockedVoiceSpec = LockedVoiceSpec(),
    val voiceChunks: List<VoiceScriptChunk> = emptyList(),
    val playingAudioTag: String? = null,
    val availableVoices: List<VoiceOption> = VoiceOption.ALL_VOICES,
    val lastExportedSrt: File? = null,
    val lastExportedVideo: File? = null,
    val lastExportedTxt: File? = null,
    val isSpeakingPreview: Boolean = false,
    val userNotice: String? = null,
    val ffmpegOptions: FFmpegOptions = FFmpegOptions(),
    val isRenderingFFmpeg: Boolean = false,
    val ffmpegRenderProgress: Float = 0f,
    val ffmpegStatusMessage: String = "",
    val lastDownloadedFileName: String? = null,
    val isRetranslatingAll: Boolean = false,
    val retranslateProgress: Float = 0f,
    val retranslateStatusMessage: String = "",
    val translationSuccessful: Boolean = false,
    val userApiKey: String = "",
    val savedApiKeys: List<String> = emptyList(),
    val errorAlertTitle: String? = null,
    val errorAlertMessage: String? = null,
    val showApiKeyDialog: Boolean = false,
    val isTestingApiKey: Boolean = false,
    val apiKeyValidationMessage: String? = null,
    val isApiKeyValid: Boolean? = null,
    val exportSuccessMessage: String? = null,
    val isSubtitlesConfirmed: Boolean = false,
    val isDubbingPlaying: Boolean = false,
    val isDubbingGenerating: Boolean = false,
    val dubbingGenerationProgress: Float = 0f,
    val dubbingProgressInt: Int = 0,
    val dubbingStatusMessage: String = "",
    val lastGeneratedAudioFile: File? = null,
    val hasVideoLoaded: Boolean = false,
    val batteryInfo: BatteryInfo = BatteryInfo(),
    val showLowBatteryExportWarningDialog: Boolean = false,
    val pendingExportDirect: Boolean = false,
    val isBatteryBannerDismissed: Boolean = false
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val database = StudioDatabase.getInstance(application)
    private val projectDao = database.projectDao()
    private val subtitleDao = database.subtitleDao()
    val dubbingService = VoiceDubbingService(application)
    private val prefs = application.getSharedPreferences("xthoang_ai_prefs", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    private val _dubbingProgress = MutableStateFlow(0)
    val dubbingProgress: StateFlow<Int> = _dubbingProgress.asStateFlow()

    private val _dubbingStatusText = MutableStateFlow("Sẵn sàng")
    val dubbingStatusText: StateFlow<String> = _dubbingStatusText.asStateFlow()

    private var processingJob: Job? = null
    private var renderJob: Job? = null
    private var playbackJob: Job? = null
    private var dubbingGenerationJob: Job? = null
    private var lastSpokenSegmentId: Long? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val savedKeys = ApiKeyManager.getSavedApiKeys(application)
            val savedKeyText = savedKeys.joinToString("\n")
            _uiState.update { it.copy(userApiKey = savedKeyText, savedApiKeys = savedKeys) }
        }

        // Quan sát danh sách dự án từ Room DB nhưng KHÔNG tự động nạp activeProject khi khởi động
        // Mặc định ban đầu luôn là màn hình chờ yêu cầu người dùng bấm chọn hoặc thêm video
        viewModelScope.launch {
            projectDao.getAllProjects().collect { projects ->
                _uiState.update { it.copy(allProjects = projects) }
            }
        }

        dubbingService.onDuckingChange = { isSpeaking ->
            _uiState.update { it.copy(isSpeakingPreview = isSpeaking) }
        }

        // Quan sát mức pin và nguồn sạc theo thời gian thực để bảo vệ render
        viewModelScope.launch {
            BatteryHelper.observeBattery(application)
                .flowOn(Dispatchers.IO)
                .collect { battery ->
                    _uiState.update { it.copy(batteryInfo = battery) }
                }
        }
    }

    fun testApiKey(rawKeyInput: String) {
        val parsedKeys = ApiKeyManager.parseApiKeys(rawKeyInput)
        if (parsedKeys.isEmpty()) {
            _uiState.update {
                it.copy(
                    isTestingApiKey = false,
                    isApiKeyValid = false,
                    apiKeyValidationMessage = "Vui lòng nhập ít nhất 1 API Key hợp lệ trước khi kiểm tra."
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTestingApiKey = true,
                    isApiKeyValid = null,
                    apiKeyValidationMessage = "Đang kiểm tra kết nối lần lượt ${parsedKeys.size} API Key với máy chủ Google AI Studio..."
                )
            }
            var successCount = 0
            val errors = mutableListOf<String>()

            for ((i, key) in parsedKeys.withIndex()) {
                val res = ApiKeyManager.validateGeminiApiKey(key)
                if (res.isSuccess) {
                    successCount++
                } else {
                    val err = res.exceptionOrNull()?.localizedMessage ?: "Lỗi kết nối"
                    errors.add("Key #${i + 1}: $err")
                }
            }

            if (successCount > 0) {
                _uiState.update {
                    it.copy(
                        isTestingApiKey = false,
                        isApiKeyValid = true,
                        apiKeyValidationMessage = "✅ Xác thực thành công $successCount/${parsedKeys.size} API Key! Đã kích hoạt cơ chế xoay vòng Round-Robin tự động."
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isTestingApiKey = false,
                        isApiKeyValid = false,
                        apiKeyValidationMessage = "❌ Tất cả ${parsedKeys.size} API Key đều không khả dụng: ${errors.joinToString("; ")}"
                    )
                }
            }
        }
    }

    fun saveApiKey(keyInput: String) {
        val parsedKeys = ApiKeyManager.parseApiKeys(keyInput)
        if (parsedKeys.isEmpty()) {
            ApiKeyManager.clearApiKey(getApplication())
            _uiState.update {
                it.copy(
                    userApiKey = "",
                    savedApiKeys = emptyList(),
                    showApiKeyDialog = false,
                    isTestingApiKey = false,
                    apiKeyValidationMessage = null,
                    isApiKeyValid = null
                )
            }
            showNotice("Đã xoá API Key cá nhân. Hệ thống tiếp tục sử dụng Firebase AI Logic (Gemini 3.8 Flash) tích hợp sẵn.")
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTestingApiKey = true,
                    isApiKeyValid = null,
                    apiKeyValidationMessage = "Đang xác thực ${parsedKeys.size} API Key với Google AI Studio..."
                )
            }
            // Kiểm tra key đầu tiên hoặc ít nhất 1 key hoạt động
            var activeKeyFound = false
            for (key in parsedKeys) {
                val validation = ApiKeyManager.validateGeminiApiKey(key)
                if (validation.isSuccess) {
                    activeKeyFound = true
                    break
                }
            }

            if (activeKeyFound) {
                ApiKeyManager.saveApiKeys(getApplication(), parsedKeys)
                val fullText = parsedKeys.joinToString("\n")
                _uiState.update {
                    it.copy(
                        userApiKey = fullText,
                        savedApiKeys = parsedKeys,
                        showApiKeyDialog = false,
                        isTestingApiKey = false,
                        isApiKeyValid = true,
                        apiKeyValidationMessage = null
                    )
                }
                showNotice("✅ Đã lưu thành công ${parsedKeys.size} API Key! Hệ thống tự động chuyển đổi xoay vòng khi hết hạn ngạch (Quota/429).")
            } else {
                // Cho phép lưu dự phòng nếu người dùng muốn
                ApiKeyManager.saveApiKeys(getApplication(), parsedKeys)
                val fullText = parsedKeys.joinToString("\n")
                _uiState.update {
                    it.copy(
                        userApiKey = fullText,
                        savedApiKeys = parsedKeys,
                        showApiKeyDialog = false,
                        isTestingApiKey = false,
                        isApiKeyValid = false,
                        apiKeyValidationMessage = null
                    )
                }
                showNotice("⚠️ Đã lưu ${parsedKeys.size} API Key. Vui lòng kiểm tra lại hạn ngạch mạng.")
            }
        }
    }

    fun saveApiKeyDirectlyWithoutValidation(keyInput: String) {
        val parsedKeys = ApiKeyManager.parseApiKeys(keyInput)
        ApiKeyManager.saveApiKeys(getApplication(), parsedKeys)
        val fullText = parsedKeys.joinToString("\n")
        _uiState.update {
            it.copy(
                userApiKey = fullText,
                savedApiKeys = parsedKeys,
                showApiKeyDialog = false,
                isTestingApiKey = false,
                apiKeyValidationMessage = null,
                isApiKeyValid = null
            )
        }
        showNotice("Đã lưu ${parsedKeys.size} API Key.")
    }

    fun clearApiKey() {
        ApiKeyManager.clearApiKey(getApplication())
        _uiState.update {
            it.copy(
                userApiKey = "",
                savedApiKeys = emptyList(),
                showApiKeyDialog = false,
                isTestingApiKey = false,
                apiKeyValidationMessage = null,
                isApiKeyValid = null
            )
        }
        showNotice("Đã xoá API Key cá nhân. Hệ thống sử dụng Firebase AI Logic (Gemini 3.8 Flash) tích hợp sẵn.")
    }

    fun openApiKeyDialog() {
        _uiState.update {
            it.copy(
                showApiKeyDialog = true,
                apiKeyValidationMessage = null,
                isApiKeyValid = null,
                isTestingApiKey = false
            )
        }
    }

    fun closeApiKeyDialog() {
        _uiState.update {
            it.copy(
                showApiKeyDialog = false,
                apiKeyValidationMessage = null,
                isApiKeyValid = null,
                isTestingApiKey = false
            )
        }
    }

    fun clearErrorAlert() {
        _uiState.update { it.copy(errorAlertTitle = null, errorAlertMessage = null) }
    }

    fun clearExportSuccess() {
        _uiState.update { it.copy(exportSuccessMessage = null) }
    }

    /**
     * Quản lý trạng thái hiển thị của các nút hành động (Dịch Phụ Đề, Xuất video)
     * - false: Ẩn hoàn toàn (GONE) khi chưa chọn/nạp video
     * - true: Hiển thị lại (VISIBLE) khi đã tải hoặc chọn video thành công
     */
    fun updateActionButtonVisibility(hasVideo: Boolean) {
        _uiState.update { it.copy(hasVideoLoaded = hasVideo) }
    }

    fun selectTab(index: Int) {
        _uiState.update { it.copy(selectedTab = index) }
    }

    fun closeCurrentProject() {
        playbackJob?.cancel()
        dubbingService.stopSpeaking()
        ElevenLabsTtsEngine.stopAudioPlayback()
        _uiState.update {
            it.copy(
                activeProject = null,
                hasVideoLoaded = false,
                segments = emptyList(),
                stage3Glossary = emptyList(),
                voiceSamples = emptyList(),
                selectedSampleVoiceId = "",
                lockedVoiceSpec = LockedVoiceSpec(),
                voiceChunks = emptyList(),
                playingAudioTag = null,
                currentPlaybackTimeMs = 0L,
                isPlaying = false,
                isDubbingPlaying = false,
                isSubtitlesConfirmed = false,
                translationSuccessful = false
            )
        }
        showNotice("Đã đóng video và trở về màn hình chờ.")
    }

    fun loadSample(sampleId: String = "") {
        // Đã xóa bỏ video mẫu - không nạp dữ liệu mẫu
    }

    fun loadProject(projectId: String) {
        viewModelScope.launch {
            val project = projectDao.getProjectById(projectId)
            if (project != null) {
                val segments = subtitleDao.getSubtitlesList(projectId)
                val allApproved = segments.isNotEmpty() && segments.all { it.isApproved && it.vietnameseText.isNotBlank() }
                val restoredLock = LockedVoiceSpec.fromJson(project.lockedVoiceJson)
                val restoredChunks = Stage4VoiceChunkHelper.parseChunks(project.stage4ChunksJson)
                _uiState.update {
                    it.copy(
                        activeProject = project,
                        hasVideoLoaded = true,
                        segments = segments,
                        stage3Glossary = Stage3TranslationHelper.parseGlossary(project.glossaryJson),
                        lockedVoiceSpec = restoredLock,
                        voicePreferences = if (restoredLock.isLocked) restoredLock.preferences else it.voicePreferences,
                        selectedSampleVoiceId = restoredLock.voiceId,
                        voiceSamples = emptyList(),
                        voiceChunks = restoredChunks,
                        playingAudioTag = null,
                        translationSuccessful = segments.any { s -> s.vietnameseText.isNotBlank() },
                        isSubtitlesConfirmed = allApproved,
                        isDubbingPlaying = false,
                        currentPlaybackTimeMs = 0,
                        isPlaying = false,
                        selectedTab = 0
                    )
                }
            }
        }
    }

    fun importCustomVideo(uri: Uri, context: Context) {
        processingJob?.cancel()
        processingJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingStage = 1,
                    processingStageTitle = "Đang nạp video từ thiết bị...",
                    processingProgress = 0.05f,
                    processingLogs = listOf("Khởi động luồng nhập video người dùng...")
                )
            }
            try {
                val result = VideoImportService.importVideoFromUri(context, uri) { pct, msg ->
                    _uiState.update {
                        it.copy(
                            processingProgress = pct,
                            processingStageTitle = msg,
                            processingLogs = it.processingLogs + msg
                        )
                    }
                }
                projectDao.insertProject(result.project)
                subtitleDao.insertSubtitles(result.segments)
                val allApproved = result.segments.isNotEmpty() && result.segments.all { it.isApproved && it.vietnameseText.isNotBlank() }
                ElevenLabsTtsEngine.stopAudioPlayback()
                _uiState.update {
                    it.copy(
                        activeProject = result.project,
                        hasVideoLoaded = true,
                        segments = result.segments,
                        stage3Glossary = Stage3TranslationHelper.parseGlossary(result.project.glossaryJson),
                        voiceSamples = emptyList(),
                        selectedSampleVoiceId = "",
                        voiceSampleStatusMessage = "",
                        lockedVoiceSpec = LockedVoiceSpec(),
                        voiceChunks = emptyList(),
                        playingAudioTag = null,
                        currentPlaybackTimeMs = 0,
                        isPlaying = false,
                        isDubbingPlaying = false,
                        isSubtitlesConfirmed = allApproved,
                        isProcessing = false,
                        selectedTab = 0
                    )
                }
                showNotice("✅ Đã nạp thành công: \"${result.project.title}\" (${result.project.durationMs / 1000}s, ${result.segments.size} câu phụ đề)!")
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(isProcessing = false, processingProgress = 0f) }
            } catch (t: Throwable) {
                _uiState.update { it.copy(isProcessing = false) }
                showNotice("❌ Không thể nạp video: ${t.localizedMessage ?: t.message ?: "Vui lòng thử lại"}")
            }
        }
    }

    fun importVideoFromUrl(videoUrl: String, customTitle: String?, context: Context) {
        processingJob?.cancel()
        processingJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingStage = 1,
                    processingStageTitle = "Đang tải video từ đường dẫn...",
                    processingProgress = 0.05f,
                    processingLogs = listOf("Đang kết nối: $videoUrl")
                )
            }
            try {
                val result = VideoImportService.importVideoFromUrl(context, videoUrl, customTitle) { pct, msg ->
                    _uiState.update {
                        it.copy(
                            processingProgress = pct,
                            processingStageTitle = msg,
                            processingLogs = it.processingLogs + msg
                        )
                    }
                }
                projectDao.insertProject(result.project)
                subtitleDao.insertSubtitles(result.segments)
                val allApproved = result.segments.isNotEmpty() && result.segments.all { it.isApproved && it.vietnameseText.isNotBlank() }
                ElevenLabsTtsEngine.stopAudioPlayback()
                _uiState.update {
                    it.copy(
                        activeProject = result.project,
                        hasVideoLoaded = true,
                        segments = result.segments,
                        stage3Glossary = Stage3TranslationHelper.parseGlossary(result.project.glossaryJson),
                        voiceSamples = emptyList(),
                        selectedSampleVoiceId = "",
                        voiceSampleStatusMessage = "",
                        lockedVoiceSpec = LockedVoiceSpec(),
                        voiceChunks = emptyList(),
                        playingAudioTag = null,
                        currentPlaybackTimeMs = 0,
                        isPlaying = false,
                        isDubbingPlaying = false,
                        isSubtitlesConfirmed = allApproved,
                        isProcessing = false,
                        selectedTab = 0
                    )
                }
                showNotice("✅ Đã tải video thành công: \"${result.project.title}\"!")
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(isProcessing = false, processingProgress = 0f) }
            } catch (t: Throwable) {
                _uiState.update { it.copy(isProcessing = false) }
                showNotice("❌ Lỗi khi tải video từ liên kết: ${t.localizedMessage ?: t.message ?: "Vui lòng thử lại"}")
            }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            projectDao.deleteProjectById(projectId)
            subtitleDao.deleteSubtitlesForProject(projectId)
            val remaining = projectDao.getAllProjectsList()
            if (remaining.isNotEmpty()) {
                loadProject(remaining.first().id)
            } else {
                // Khi danh sách video = TRỐNG: Chuyển về Trang chủ trống, tuyệt đối không tự phát hay nạp video mẫu
                _uiState.update {
                    it.copy(
                        activeProject = null,
                        hasVideoLoaded = false,
                        segments = emptyList(),
                        currentPlaybackTimeMs = 0L,
                        isPlaying = false,
                        isDubbingPlaying = false,
                        isDubbingGenerating = false,
                        isSubtitlesConfirmed = false,
                        translationSuccessful = false,
                        stage3Glossary = emptyList(),
                        voiceSamples = emptyList(),
                        selectedSampleVoiceId = "",
                        lockedVoiceSpec = LockedVoiceSpec(),
                        voiceChunks = emptyList(),
                        playingAudioTag = null,
                        selectedTab = 0
                    )
                }
            }
            Toast.makeText(getApplication(), "Đã xóa video thành công.", Toast.LENGTH_SHORT).show()
            showNotice("Đã xóa video thành công.")
        }
    }

    fun updateMaskConfig(newConfig: MaskConfig) {
        val current = _uiState.value.activeProject ?: return
        val updated = current.copy(maskConfig = newConfig, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(activeProject = updated) }
        viewModelScope.launch {
            projectDao.updateProject(updated)
        }
    }

    fun updateSubtitleConfig(newConfig: SubtitleConfig) {
        val current = _uiState.value.activeProject ?: return
        val updated = current.copy(subtitleConfig = newConfig, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(activeProject = updated) }
        viewModelScope.launch {
            projectDao.updateProject(updated)
        }
    }

    fun updateSubtitleRoi(newRoi: SubtitleRoi) {
        val current = _uiState.value.activeProject ?: return
        val normalized = newRoi.normalized()
        val updated = current.copy(subtitleRoi = normalized, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(activeProject = updated) }
        viewModelScope.launch {
            projectDao.updateProject(updated)
        }
    }

    fun updateDubbingConfig(newConfig: DubbingConfig) {
        val current = _uiState.value.activeProject ?: return
        val updated = current.copy(dubbingConfig = newConfig, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(activeProject = updated) }
        viewModelScope.launch {
            projectDao.updateProject(updated)
        }
    }

    fun selectVoice(voice: VoiceOption) {
        val current = _uiState.value.activeProject ?: return
        val currentDub = current.dubbingConfig
        val updatedDub = currentDub.copy(
            voiceId = voice.id,
            voiceName = "${voice.name} (${voice.gender} - ${voice.region})",
            isMale = voice.gender == "Nam"
        )
        updateDubbingConfig(updatedDub)

        val introSentence = when {
            voice.name.contains("Khiêm", ignoreCase = true) ->
                "Tôi là Gia Khiêm, giọng nam trầm ấm thuyết minh phim điện ảnh."
            voice.name.contains("Nam Minh", ignoreCase = true) ->
                "Tôi là Nam Minh, giọng đọc thời sự và quảng cáo đĩnh đạc."
            voice.name.contains("Quang Anh", ignoreCase = true) ->
                "Xin chào các bạn, mình là Quang Anh, giọng nam trẻ trung và năng động."
            voice.name.contains("Adam", ignoreCase = true) ->
                "Tôi là Adam, giọng đọc hiện đại cho công nghệ và đời sống."
            voice.name.contains("Khánh Vy", ignoreCase = true) ->
                "Chào mọi người, mình là Khánh Vy, rất vui được lồng tiếng cho video của bạn!"
            voice.name.contains("Dung", ignoreCase = true) ->
                "Xin chào, tôi là Dung, giọng lồng tiếng phim truyền hình và hoạt hình chuyên nghiệp."
            voice.name.contains("Bảo Anh", ignoreCase = true) ->
                "Xin chào, mình là Bảo Anh, giọng đọc tâm sự và podcast đêm muộn."
            voice.name.contains("Chi Mai", ignoreCase = true) ->
                "Xin chào quý thính giả, tôi là Chi Mai, giọng đọc sách và bản tin."
            voice.name.contains("Kim Oanh", ignoreCase = true) ->
                "Kính chào quý khán giả, tôi là Kim Oanh, thuyết minh phim tài liệu và lịch sử."
            voice.name.contains("Phương", ignoreCase = true) ->
                "Dạ em là Mai Phương, giọng nữ miền Nam duyên dáng và mộc mạc."
            else ->
                "Xin chào, tôi là Hoài Mỹ, giọng đọc truyền cảm chuẩn mực."
        }
        dubbingService.speakText(
            text = introSentence,
            config = updatedDub,
            onError = { err -> showNotice("❌ $err") }
        )
    }

    fun updateSegmentText(segmentId: Long, newVietnameseText: String) {
        viewModelScope.launch {
            val segments = _uiState.value.segments.toMutableList()
            val index = segments.indexOfFirst { it.id == segmentId }
            if (index != -1) {
                val updatedSeg = segments[index].copy(
                    vietnameseText = newVietnameseText,
                    isEdited = true,
                    isApproved = false
                )
                segments[index] = updatedSeg
                val allApproved = segments.isNotEmpty() && segments.all { it.isApproved && it.vietnameseText.isNotBlank() }
                _uiState.update { it.copy(segments = segments, isSubtitlesConfirmed = allApproved) }
                subtitleDao.updateSubtitle(updatedSeg)
            }
        }
    }

    fun updateSegmentChineseText(segmentId: Long, newChineseText: String) {
        viewModelScope.launch {
            val segments = _uiState.value.segments.toMutableList()
            val index = segments.indexOfFirst { it.id == segmentId }
            if (index != -1) {
                val updatedSeg = segments[index].copy(
                    originalChinese = newChineseText,
                    isEdited = true
                )
                segments[index] = updatedSeg
                _uiState.update { it.copy(segments = segments) }
                subtitleDao.updateSubtitle(updatedSeg)
            }
        }
    }

    fun updateSegmentTextType(segmentId: Long, newType: String) {
        val normalizedType = SubtitleSegment.normalizeTextType(newType)
        viewModelScope.launch {
            val segments = _uiState.value.segments.toMutableList()
            val index = segments.indexOfFirst { it.id == segmentId }
            if (index != -1) {
                val updatedSeg = segments[index].copy(
                    textType = normalizedType,
                    isEdited = true
                )
                segments[index] = updatedSeg
                _uiState.update { it.copy(segments = segments) }
                subtitleDao.updateSubtitle(updatedSeg)
            }
        }
    }

    fun updateSegmentTiming(segmentId: Long, newStartMs: Long, newEndMs: Long) {
        viewModelScope.launch {
            val segments = _uiState.value.segments.toMutableList()
            val index = segments.indexOfFirst { it.id == segmentId }
            if (index != -1) {
                val updatedSeg = segments[index].copy(
                    startTimeMs = newStartMs,
                    endTimeMs = newEndMs.coerceAtLeast(newStartMs + 500)
                )
                segments[index] = updatedSeg
                _uiState.update { it.copy(segments = segments.sortedBy { s -> s.startTimeMs }) }
                subtitleDao.updateSubtitle(updatedSeg)
            }
        }
    }

    fun retranslateSegment(segment: SubtitleSegment) {
        viewModelScope.launch {
            showNotice("Đang dịch chuẩn (3 lượt): \"${segment.originalChinese}\"...")
            val result = TranslationService.translateAccuratelyMultiPass(
                chineseText = segment.originalChinese,
                passCount = 3,
                userApiKey = _uiState.value.userApiKey,
                videoTitle = _uiState.value.activeProject?.title ?: ""
            )
            if (!result.isSuccess || result.vietnameseText.isBlank()) {
                val errMsg = result.warning ?: "Mọi nguồn dịch thuật AI và dự phòng đều thất bại."
                _uiState.update {
                    it.copy(
                        errorAlertTitle = "Lỗi dịch thuật",
                        errorAlertMessage = errMsg
                    )
                }
                showNotice("❌ $errMsg")
                return@launch
            }

            val updated = segment.copy(
                vietnameseText = result.vietnameseText,
                isEdited = false
            )
            val segments = _uiState.value.segments.toMutableList()
            val idx = segments.indexOfFirst { it.id == segment.id }
            if (idx != -1) {
                segments[idx] = updated
                _uiState.update { it.copy(segments = segments) }
                subtitleDao.updateSubtitle(updated)
                showNotice("✅ Đã dịch chuẩn (${result.engineUsed}): \"${result.vietnameseText}\"")
                val dubConfig = _uiState.value.activeProject?.dubbingConfig ?: DubbingConfig()
                val segDuration = (segment.endTimeMs - segment.startTimeMs).coerceAtLeast(500L)
                dubbingService.speakText(
                    text = result.vietnameseText,
                    config = dubConfig,
                    durationMs = segDuration,
                    onError = { err -> showNotice("❌ $err") }
                )
            }
        }
    }

    fun retranslateAllSegmentsAccurately() {
        val segments = _uiState.value.segments
        if (segments.isEmpty()) {
            showNotice("Không có câu phụ đề nào để dịch!")
            return
        }

        val project = _uiState.value.activeProject
        val userApiKeyInput = _uiState.value.userApiKey
        val videoCategory = "Ẩm thực, hài kịch & Đời sống Douyin"

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRetranslatingAll = true,
                    retranslateProgress = 0.05f,
                    retranslateStatusMessage = "Bắt đầu quy trình dịch hàng loạt JSON Array cho ${segments.size} câu thoại..."
                )
            }

            try {
                val updatedList = TranslationService.translateBatchSegments(
                    segments = segments,
                    userApiKey = userApiKeyInput,
                    videoTitle = project?.title ?: "Video ngắn",
                    videoCategory = videoCategory
                ) { pct, msg ->
                    _uiState.update {
                        it.copy(
                            retranslateProgress = pct,
                            retranslateStatusMessage = msg
                        )
                    }
                }

                // Làm sạch phụ đề trùng lặp và template loops qua TranslationRepository
                val cleanedList = TranslationRepository.cleanSubtitleSegments(updatedList)

                // Cập nhật Database
                cleanedList.forEach { subtitleDao.updateSubtitle(it) }

                _uiState.update {
                    it.copy(
                        segments = cleanedList,
                        isRetranslatingAll = false,
                        retranslateProgress = 1.0f,
                        retranslateStatusMessage = "Hoàn tất dịch chuẩn 100%!"
                    )
                }
                showNotice("✅ Đã dịch chuẩn lại toàn bộ ${updatedList.size} câu (Tối ưu 1 lần gọi API hàng loạt)!")
            } catch (e: Exception) {
                val errMsg = e.localizedMessage ?: e.message ?: "Mọi nguồn dịch thuật đều thất bại"
                _uiState.update {
                    it.copy(
                        isRetranslatingAll = false,
                        translationSuccessful = false,
                        retranslateStatusMessage = "Lỗi khi dịch: $errMsg",
                        errorAlertTitle = "Lỗi dịch thuật hàng loạt",
                        errorAlertMessage = "Không thể dịch hàng loạt: $errMsg"
                    )
                }
                showNotice("❌ Lỗi khi dịch: $errMsg")
            }
        }
    }

    /**
     * Tải file phụ đề (.srt / .vtt) từ bộ nhớ thiết bị
     * Thực thi thuật toán co giãn thời gian (Time Stretching):
     * Tỷ lệ = Thời lượng Video / Thời điểm kết thúc của dòng phụ đề cuối
     * Nhân toàn bộ mốc Start/End time của từng dòng với Tỷ lệ này để vừa khít 100% video
     */
    fun importSubtitleFileFromUri(uri: Uri, context: Context) {
        val project = _uiState.value.activeProject
        if (project == null) {
            showNotice("Vui lòng chọn hoặc nạp video trước khi tải file phụ đề!")
            return
        }

        if (project.durationMs <= 0L) {
            showNotice("Thời lượng video hiện tại bằng 0 hoặc chưa sẵn sàng. Vui lòng phát video một vài giây để hệ thống nhận diện thời lượng trước khi nạp phụ đề.")
            return
        }

        processingJob?.cancel()
        processingJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingStage = 2,
                    processingStageTitle = "Đang nạp file phụ đề & đồng bộ co giãn thời gian...",
                    processingProgress = 0.4f
                )
            }

            try {
                val result = SubtitleFileService.loadAndStretchFromUri(
                    context = context,
                    uri = uri,
                    videoDurationMs = project.durationMs,
                    projectId = project.id
                )

                // Cập nhật cơ sở dữ liệu Room
                subtitleDao.deleteSubtitlesForProject(project.id)
                subtitleDao.insertSubtitles(result.segments)

                // Cập nhật giao diện và Video Player ngay lập tức
                _uiState.update {
                    it.copy(
                        segments = result.segments,
                        translationSuccessful = true,
                        isSubtitlesConfirmed = false,
                        currentPlaybackTimeMs = 0,
                        isPlaying = false,
                        isProcessing = false,
                        selectedTab = 2 // Chuyển sang Tab Duyệt dịch để người dùng duyệt trước khi lồng tiếng
                    )
                }

                val ratioPercent = (result.stretchRatio * 100).toInt()
                val originalDurationSec = result.lastOriginalEndMs / 1000
                val targetDurationSec = project.durationMs / 1000
                val successMessage = "✅ Đã tải thành công ${result.segments.size} câu phụ đề!\n" +
                        "Thuật toán co giãn: ${originalDurationSec}s ➔ ${targetDurationSec}s (Tỷ lệ $ratioPercent%, vừa khít 100% video)."
                showNotice(successMessage)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update { it.copy(isProcessing = false, processingProgress = 0f) }
            } catch (t: Throwable) {
                _uiState.update { it.copy(isProcessing = false) }
                showNotice("Lỗi khi tải file phụ đề: ${t.localizedMessage ?: t.message}")
            }
        }
    }

    fun addShortSegment(chinese: String = "哇！", vietnamese: String = "Oa, hấp dẫn quá!") {
        val currentProject = _uiState.value.activeProject ?: return
        val currentMs = _uiState.value.currentPlaybackTimeMs
        viewModelScope.launch {
            val currentSegments = _uiState.value.segments
            val duration = 1200L
            val newStart = currentMs
            val newEnd = (currentMs + duration).coerceAtMost(currentProject.durationMs.coerceAtLeast(currentMs + duration))
            val newSeg = SubtitleSegment(
                projectId = currentProject.id,
                indexNumber = currentSegments.size + 1,
                startTimeMs = newStart,
                endTimeMs = newEnd,
                originalChinese = chinese,
                vietnameseText = vietnamese
            )
            val newId = subtitleDao.insertSubtitle(newSeg)
            val updated = (currentSegments + newSeg.copy(id = newId)).sortedBy { it.startTimeMs }
            _uiState.update { it.copy(segments = updated) }
            showNotice("Đã thêm câu ngắn \"$chinese\" tại ${SubtitleSegment.formatTimestamp(newStart)}")
        }
    }

    fun previewVoiceForSegment(segment: SubtitleSegment) {
        val dubConfig = _uiState.value.activeProject?.dubbingConfig ?: DubbingConfig()
        dubbingService.speakText(
            text = segment.vietnameseText,
            config = dubConfig,
            onError = { err -> showNotice("❌ $err") }
        )
    }

    fun stopSpeaking() {
        dubbingService.stopSpeaking()
    }

    fun addNewSegment() {
        val currentProject = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            val currentSegments = _uiState.value.segments
            val lastEnd = currentSegments.maxOfOrNull { it.endTimeMs } ?: 0L
            val newStart = lastEnd + 300L
            val newEnd = newStart + 3000L

            val newSeg = SubtitleSegment(
                projectId = currentProject.id,
                indexNumber = currentSegments.size + 1,
                startTimeMs = newStart,
                endTimeMs = newEnd,
                originalChinese = "",
                vietnameseText = ""
            )
            val newId = subtitleDao.insertSubtitle(newSeg)
            val updatedList = currentSegments + newSeg.copy(id = newId)
            _uiState.update { it.copy(segments = updatedList) }
            showNotice("Đã thêm đoạn phụ đề mới ở ${SubtitleSegment.formatTimestamp(newStart)}")
        }
    }

    fun deleteSegment(segment: SubtitleSegment) {
        viewModelScope.launch {
            subtitleDao.deleteSubtitle(segment)
            val updated = _uiState.value.segments.filter { it.id != segment.id }
            val allApproved = updated.isNotEmpty() && updated.all { it.isApproved && it.vietnameseText.isNotBlank() }
            _uiState.update { it.copy(segments = updated, isSubtitlesConfirmed = allApproved) }
            showNotice("Đã xóa đoạn phụ đề số ${segment.indexNumber}")
        }
    }

    fun confirmAndApproveAllSubtitles() {
        val project = _uiState.value.activeProject ?: return
        val currentSegs = _uiState.value.segments
        if (currentSegs.isEmpty()) {
            showNotice("⚠️ Chưa có phụ đề nào để duyệt! Vui lòng quét và dịch trước.")
            return
        }

        val blankRows = currentSegs.filter { it.vietnameseText.isBlank() }
        if (blankRows.isNotEmpty()) {
            showNotice("⚠️ Còn ${blankRows.size} dòng chưa có bản dịch tiếng Việt. Vui lòng dịch hoặc nhập đủ trước khi duyệt.")
            return
        }

        val numberMismatchRows = currentSegs.filter {
            Stage3TranslationHelper.analyzeSegmentQuality(it).hasNumberMismatch
        }
        if (numberMismatchRows.isNotEmpty()) {
            val firstBad = numberMismatchRows.first()
            val metrics = Stage3TranslationHelper.analyzeSegmentQuality(firstBad)
            val detail = buildString {
                if (metrics.missingNumbers.isNotEmpty()) append("thiếu số ${metrics.missingNumbers.joinToString(", ")} ")
                if (metrics.extraNumbers.isNotEmpty()) append("dư số ${metrics.extraNumbers.joinToString(", ")}")
            }.trim()
            _uiState.update {
                it.copy(
                    errorAlertTitle = "Cảnh báo lệch số liệu",
                    errorAlertMessage = "Không thể duyệt toàn bảng vì dòng #${firstBad.indexNumber} bị thay đổi số liệu ($detail). Vui lòng sửa lại đúng sự thật rồi bấm Duyệt."
                )
            }
            return
        }

        viewModelScope.launch {
            val approvedSegs = currentSegs.map { it.copy(isApproved = true) }
            subtitleDao.insertSubtitles(approvedSegs)
            _uiState.update {
                it.copy(
                    segments = approvedSegs,
                    isSubtitlesConfirmed = true,
                    selectedTab = 3 // Chuyển tuần tự sang Tab Lồng tiếng AI
                )
            }
            showNotice("✅ Đã duyệt toàn bộ ${approvedSegs.size} dòng dịch & chốt bảng! Sẵn sàng chọn giọng lồng tiếng.")
        }
    }

    fun toggleSegmentApproval(segmentId: Long) {
        viewModelScope.launch {
            val segments = _uiState.value.segments.toMutableList()
            val index = segments.indexOfFirst { it.id == segmentId }
            if (index != -1) {
                val target = segments[index]
                val willApprove = !target.isApproved
                if (willApprove) {
                    if (target.vietnameseText.isBlank()) {
                        showNotice("⚠️ Dòng #${target.indexNumber} chưa có nội dung tiếng Việt nên chưa thể duyệt.")
                        return@launch
                    }
                    val metrics = Stage3TranslationHelper.analyzeSegmentQuality(target)
                    if (metrics.hasNumberMismatch) {
                        showNotice("⚠️ Dòng #${target.indexNumber} bị đổi số liệu so với chữ gốc (gốc: ${metrics.sourceNumbers.joinToString()}). Hãy sửa lại đúng số trước khi bấm Duyệt.")
                        return@launch
                    }
                }
                val updated = target.copy(isApproved = willApprove)
                segments[index] = updated
                val allApproved = segments.isNotEmpty() && segments.all { it.isApproved && it.vietnameseText.isNotBlank() }
                _uiState.update { it.copy(segments = segments, isSubtitlesConfirmed = allApproved) }
                subtitleDao.updateSubtitle(updated)
            }
        }
    }

    fun approveAllSegments() {
        confirmAndApproveAllSubtitles()
    }

    fun addOrUpdateGlossaryEntry(originalTerm: String, vietnameseTerm: String, category: String) {
        val project = _uiState.value.activeProject ?: return
        val orig = originalTerm.trim()
        val vi = vietnameseTerm.trim()
        if (orig.isBlank() || vi.isBlank()) return
        val cat = GlossaryEntry.normalizeCategory(category)

        val current = _uiState.value.stage3Glossary.toMutableList()
        val existingIdx = current.indexOfFirst { it.originalTerm.equals(orig, ignoreCase = true) }
        val newEntry = GlossaryEntry(orig, vi, cat)
        if (existingIdx >= 0) {
            current[existingIdx] = newEntry
        } else {
            current.add(newEntry)
        }
        val json = Stage3TranslationHelper.serializeGlossary(current)
        val updatedProject = project.copy(glossaryJson = json, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(stage3Glossary = current, activeProject = updatedProject) }
        viewModelScope.launch {
            projectDao.updateProject(updatedProject)
        }
    }

    fun removeGlossaryEntry(originalTerm: String) {
        val project = _uiState.value.activeProject ?: return
        val updatedList = _uiState.value.stage3Glossary.filterNot {
            it.originalTerm.equals(originalTerm, ignoreCase = true)
        }
        val json = Stage3TranslationHelper.serializeGlossary(updatedList)
        val updatedProject = project.copy(glossaryJson = json, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(stage3Glossary = updatedList, activeProject = updatedProject) }
        viewModelScope.launch {
            projectDao.updateProject(updatedProject)
        }
    }

    fun autoWrapSegmentToTwoLines(segmentId: Long) {
        viewModelScope.launch {
            val segments = _uiState.value.segments.toMutableList()
            val index = segments.indexOfFirst { it.id == segmentId }
            if (index != -1) {
                val seg = segments[index]
                val wrapped = Stage3TranslationHelper.formatToMaxTwoLines(seg.vietnameseText)
                val updated = seg.copy(vietnameseText = wrapped, isEdited = true, isApproved = false)
                segments[index] = updated
                _uiState.update { it.copy(segments = segments, isSubtitlesConfirmed = false) }
                subtitleDao.updateSubtitle(updated)
            }
        }
    }

    /**
     * GIAI ĐOẠN 3:
     * 1. Lập bảng thuật ngữ (Tên riêng, Địa danh, Tên luật) dùng thống nhất toàn video.
     * 2. Dịch tự nhiên + Làm mềm từ ngữ máu me/bạo lực (giữ đúng sự thật, ghi rõ từ gốc -> từ đã đổi).
     * 3. Rút gọn tối đa 2 dòng (30-35 ký tự/dòng, ~3 từ/giây), soát chính tả, ngữ pháp, số liệu.
     * 4. Mở màn hình Duyệt dịch (Tab 2) để người dùng tự sửa & bấm Duyệt từng dòng trước khi sang Lồng tiếng.
     */
    fun runStage3TranslationAndPrepareReview() {
        val project = _uiState.value.activeProject
        if (project == null) {
            _uiState.update {
                it.copy(
                    errorAlertTitle = "Chưa có video",
                    errorAlertMessage = "Vui lòng tải lên video MP4 trước."
                )
            }
            return
        }

        val sourceSegments = _uiState.value.segments.ifEmpty { emptyList() }
        if (sourceSegments.isEmpty()) {
            _uiState.update {
                it.copy(
                    errorAlertTitle = "Chưa có bảng chữ gốc",
                    errorAlertMessage = "Hãy quét chữ & giọng nói ở Giai đoạn 2 trước khi sang Giai đoạn 3."
                )
            }
            return
        }

        processingJob?.cancel()
        processingJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingStage = 1,
                    processingTitle = "Dịch & Làm mềm từ ngữ (GĐ 3)",
                    processingSubtitle = "Lập thuật ngữ -> Dịch rút gọn -> Kiểm tra số liệu",
                    processingStep1Label = "[1/2] Lập bảng thuật ngữ (Tên riêng / Địa danh / Tên luật)",
                    processingStep2Label = "[2/2] Dịch tự nhiên, làm mềm & rút gọn 2 dòng (~3 từ/giây)",
                    processingStageTitle = "Đang lập bảng thuật ngữ thống nhất...",
                    processingProgress = 0.08f,
                    processingLogs = listOf("Bắt đầu xử lý ${sourceSegments.size} dòng chữ gốc...")
                )
            }

            try {
                // Bước 1: Lập bảng thuật ngữ thống nhất
                val glossaryRes = FirebaseGeminiService.extractUnifiedGlossary(
                    segments = sourceSegments,
                    videoTitle = project.title
                )
                val glossary = glossaryRes.getOrElse { err ->
                    throw err
                }
                val glossaryJson = Stage3TranslationHelper.serializeGlossary(glossary)
                val updatedProject = project.copy(
                    glossaryJson = glossaryJson,
                    updatedAt = System.currentTimeMillis()
                )
                projectDao.updateProject(updatedProject)
                addLog("-> Đã lập ${glossary.size} thuật ngữ thống nhất (tên riêng, địa danh, tên luật).")

                // Bước 2: Chia từng đoạn nhỏ (10 dòng/lô) dịch + làm mềm + rút gọn + soát lỗi
                val batches = sourceSegments.chunked(10)
                val translatedSegments = mutableListOf<SubtitleSegment>()
                var failedBatches = 0
                var lastBatchError: Throwable? = null

                for ((batchIdx, batch) in batches.withIndex()) {
                    _uiStateupdateSafe(
                        stage = 2,
                        progress = 0.25f + ((batchIdx.toFloat() / batches.size.coerceAtLeast(1)) * 0.70f),
                        title = "Dịch & làm mềm lô ${batchIdx + 1}/${batches.size}..."
                    )
                    addLog("Đang xử lý lô ${batchIdx + 1}/${batches.size} (${batch.size} dòng)...")

                    val batchRes = FirebaseGeminiService.translatePolishAndSoftenBatch(
                        segments = batch,
                        glossary = glossary,
                        videoTitle = project.title
                    )

                    batchRes.onSuccess { resultMap ->
                        batch.forEachIndexed { localIdx, seg ->
                            val item = resultMap[localIdx + 1]
                            val viText = item?.vietnameseText?.ifBlank { seg.vietnameseText } ?: seg.vietnameseText
                            val softenedJson = if (item != null && item.softenedChanges.isNotEmpty()) {
                                Stage3TranslationHelper.serializeSoftenedChanges(item.softenedChanges)
                            } else {
                                ""
                            }
                            translatedSegments.add(
                                seg.copy(
                                    vietnameseText = viText,
                                    softenedChangesJson = softenedJson,
                                    isEdited = false,
                                    isApproved = false // Bắt buộc người dùng kiểm tra & bấm Duyệt
                                )
                            )
                        }
                        addLog("-> Xong lô ${batchIdx + 1}/${batches.size}.")
                    }.onFailure { err ->
                        failedBatches++
                        lastBatchError = err
                        addLog("⚠️ Lô ${batchIdx + 1} gặp lỗi: ${err.localizedMessage ?: err.message}")
                        batch.forEach { seg ->
                            translatedSegments.add(seg.copy(isApproved = false))
                        }
                    }
                }

                if (failedBatches >= batches.size && lastBatchError != null) {
                    throw lastBatchError!!
                }

                subtitleDao.deleteSubtitlesForProject(project.id)
                subtitleDao.insertSubtitles(translatedSegments)
                val savedSegments = subtitleDao.getSubtitlesList(project.id)

                val softenedRowCount = savedSegments.count {
                    Stage3TranslationHelper.parseSoftenedChanges(it.softenedChangesJson).isNotEmpty()
                }
                val mismatchCount = savedSegments.count {
                    Stage3TranslationHelper.analyzeSegmentQuality(it).hasNumberMismatch
                }

                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        processingStage = 2,
                        processingProgress = 1.0f,
                        processingStageTitle = "Hoàn tất bản dịch! Mời bạn kiểm tra & bấm Duyệt.",
                        activeProject = updatedProject,
                        stage3Glossary = glossary,
                        segments = savedSegments,
                        translationSuccessful = true,
                        isSubtitlesConfirmed = false,
                        selectedTab = 2 // Mở màn hình Duyệt dịch
                    )
                }

                val summaryNotice = buildString {
                    append("Đã dịch xong ${savedSegments.size} dòng (${glossary.size} thuật ngữ, làm mềm $softenedRowCount dòng).")
                    if (mismatchCount > 0) {
                        append(" ⚠️ Có $mismatchCount dòng cần kiểm tra lại số liệu!")
                    } else {
                        append(" Hãy kiểm tra và bấm Duyệt từng dòng.")
                    }
                }
                showNotice(summaryNotice)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        processingProgress = 0f,
                        processingStageTitle = "Đã hủy dịch Giai đoạn 3."
                    )
                }
            } catch (t: Throwable) {
                val detail = t.localizedMessage ?: t.message ?: "Lỗi dịch AI"
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        errorAlertTitle = "Dịch Giai đoạn 3 thất bại",
                        errorAlertMessage = "Không thể dịch và xử lý bản dịch: $detail"
                    )
                }
            }
        }
    }

    // ==================== GIAI ĐOẠN 4: ELEVENLABS VOICE ====================

    fun updateElevenLabsVoicePreferences(newPrefs: ElevenLabsVoicePreferences) {
        if (_uiState.value.lockedVoiceSpec.isLocked) {
            showNotice("Giọng đọc đã bị KHÓA. Hãy bấm \"Mở khóa để đổi giọng\" nếu muốn chọn lại.")
            return
        }
        _uiState.update {
            it.copy(
                voicePreferences = newPrefs,
                voiceSamples = emptyList(),
                selectedSampleVoiceId = "",
                voiceSampleStatusMessage = ""
            )
        }
    }

    fun selectElevenLabsVoiceSample(voiceId: String) {
        if (_uiState.value.lockedVoiceSpec.isLocked) {
            showNotice("Giọng đọc đã KHÓA. Không thể đổi giữa chừng.")
            return
        }
        _uiState.update { it.copy(selectedSampleVoiceId = voiceId) }
    }

    fun generateThreeElevenLabsSamples() {
        val project = _uiState.value.activeProject ?: return
        if (_uiState.value.lockedVoiceSpec.isLocked) {
            showNotice("Giọng đọc đã được KHÓA. Mở khóa trước nếu muốn nghe thử lại.")
            return
        }

        val allNonBlank = _uiState.value.segments.filter { it.vietnameseText.isNotBlank() }
        val approvedSegs = allNonBlank.filter { it.isApproved }
        if (!_uiState.value.isSubtitlesConfirmed || approvedSegs.isEmpty() || approvedSegs.size < allNonBlank.size) {
            showNotice("⚠️ Cần bấm Duyệt đủ bảng dịch ở Giai đoạn 3 trước khi tạo mẫu giọng!")
            _uiState.update { it.copy(selectedTab = 2) }
            return
        }

        val prefs = _uiState.value.voicePreferences
        val sampleText = Stage4VoiceChunkHelper.buildSampleAuditionText(approvedSegs, prefs)

        dubbingGenerationJob?.cancel()
        ElevenLabsTtsEngine.stopAudioPlayback()
        _uiState.update {
            it.copy(
                isGeneratingVoiceSamples = true,
                voiceSampleStatusMessage = "Đang gọi ElevenLabs tạo 3 mẫu giọng (15–20 giây)...",
                playingAudioTag = null
            )
        }

        dubbingGenerationJob = viewModelScope.launch {
            val res = ElevenLabsTtsEngine.generateThreeSampleAuditions(
                context = getApplication(),
                projectId = project.id,
                sampleText = sampleText,
                preferences = prefs
            )
            res.onSuccess { samples ->
                _uiState.update {
                    it.copy(
                        isGeneratingVoiceSamples = false,
                        voiceSamples = samples,
                        selectedSampleVoiceId = samples.firstOrNull()?.voiceId.orEmpty(),
                        voiceSampleStatusMessage = "✅ Đã tạo xong 3 mẫu giọng (15–20 giây). Bấm nghe từng mẫu rồi chọn khóa!"
                    )
                }
                showNotice("Đã tạo 3 mẫu giọng ElevenLabs. Nghe thử và chọn 1 giọng ưng ý để KHÓA.")
            }.onFailure { err ->
                val msg = err.localizedMessage ?: err.message ?: "Không tạo được mẫu giọng ElevenLabs."
                _uiState.update {
                    it.copy(
                        isGeneratingVoiceSamples = false,
                        voiceSampleStatusMessage = "❌ $msg",
                        errorAlertTitle = "Lỗi tạo 3 mẫu ElevenLabs",
                        errorAlertMessage = msg
                    )
                }
            }
        }
    }

    fun playOrStopStage4Audio(tag: String, filePath: String) {
        if (_uiState.value.playingAudioTag == tag) {
            ElevenLabsTtsEngine.stopAudioPlayback()
            _uiState.update { it.copy(playingAudioTag = null) }
            return
        }
        _uiState.update { it.copy(playingAudioTag = tag) }
        ElevenLabsTtsEngine.playAudioFile(
            filePath = filePath,
            onComplete = {
                _uiState.update { state ->
                    if (state.playingAudioTag == tag) state.copy(playingAudioTag = null) else state
                }
            },
            onError = { err ->
                _uiState.update { it.copy(playingAudioTag = null) }
                showNotice("❌ $err")
            }
        )
    }

    fun lockSelectedVoiceAndPlanChunks() {
        val project = _uiState.value.activeProject ?: return
        val selectedId = _uiState.value.selectedSampleVoiceId
        val chosenSample = _uiState.value.voiceSamples.firstOrNull { it.voiceId == selectedId }
        if (chosenSample == null) {
            showNotice("Vui lòng tạo và chọn 1 trong 3 mẫu giọng trước khi KHÓA!")
            return
        }

        val approvedSegs = _uiState.value.segments.filter { it.isApproved && it.vietnameseText.isNotBlank() }
        if (approvedSegs.isEmpty() || !_uiState.value.isSubtitlesConfirmed) {
            showNotice("Cần duyệt bảng dịch ở Giai đoạn 3 trước.")
            _uiState.update { it.copy(selectedTab = 2) }
            return
        }

        val prefs = _uiState.value.voicePreferences
        val lockSpec = LockedVoiceSpec(
            isLocked = true,
            voiceId = chosenSample.voiceId,
            voiceName = chosenSample.voiceName,
            preferences = prefs
        )
        val plannedChunks = Stage4VoiceChunkHelper.planChunksFor10To20Seconds(
            segments = approvedSegs,
            lockedVoiceId = lockSpec.voiceId
        )

        val updatedDubConfig = project.dubbingConfig.copy(
            voiceId = lockSpec.voiceId,
            voiceName = "${lockSpec.voiceName} (${prefs.gender.label}, ${prefs.emotion.label})",
            isMale = prefs.gender == VoiceGenderOption.MALE,
            speechRate = prefs.speed.factor
        )
        val updatedProject = project.copy(
            dubbingConfig = updatedDubConfig,
            lockedVoiceJson = lockSpec.toJson(),
            stage4ChunksJson = Stage4VoiceChunkHelper.serializeChunks(plannedChunks),
            updatedAt = System.currentTimeMillis()
        )

        _uiState.update {
            it.copy(
                activeProject = updatedProject,
                lockedVoiceSpec = lockSpec,
                voiceChunks = plannedChunks
            )
        }
        viewModelScope.launch {
            projectDao.updateProject(updatedProject)
        }
        showNotice("🔒 Đã KHÓA giọng \"${lockSpec.voiceName}\" và chia thành ${plannedChunks.size} đoạn (10–20 giây).")
    }

    fun unlockElevenLabsVoice() {
        val project = _uiState.value.activeProject ?: return
        ElevenLabsTtsEngine.stopAudioPlayback()
        dubbingGenerationJob?.cancel()
        val unlocked = LockedVoiceSpec(
            isLocked = false,
            voiceId = "",
            voiceName = "",
            preferences = _uiState.value.voicePreferences
        )
        val chunkDir = File(getApplication<Application>().cacheDir, "elevenlabs_chunks/${project.id}")
        if (chunkDir.exists()) chunkDir.deleteRecursively()

        val updatedProject = project.copy(
            lockedVoiceJson = unlocked.toJson(),
            stage4ChunksJson = "[]",
            updatedAt = System.currentTimeMillis()
        )
        _uiState.update {
            it.copy(
                activeProject = updatedProject,
                lockedVoiceSpec = unlocked,
                voiceChunks = emptyList(),
                playingAudioTag = null,
                isDubbingGenerating = false
            )
        }
        viewModelScope.launch {
            projectDao.updateProject(updatedProject)
        }
        showNotice("🔓 Đã mở khóa giọng. Bạn có thể chọn lại thông số và tạo 3 mẫu mới.")
    }

    fun generateAllStage4VoiceChunks() {
        val project = _uiState.value.activeProject ?: return
        val lockSpec = _uiState.value.lockedVoiceSpec
        if (!lockSpec.isLocked || lockSpec.voiceId.isBlank()) {
            showNotice("⚠️ Bạn cần chọn và KHÓA giọng đọc trước khi tạo âm thanh các đoạn!")
            return
        }

        val currentChunks = _uiState.value.voiceChunks.ifEmpty {
            val approved = _uiState.value.segments.filter { it.isApproved && it.vietnameseText.isNotBlank() }
            Stage4VoiceChunkHelper.planChunksFor10To20Seconds(approved, lockSpec.voiceId)
        }
        if (currentChunks.isEmpty()) {
            showNotice("Chưa có lời đọc đã duyệt để chia đoạn.")
            return
        }

        dubbingGenerationJob?.cancel()
        ElevenLabsTtsEngine.stopAudioPlayback()
        val total = currentChunks.size
        val chunkDir = File(getApplication<Application>().cacheDir, "elevenlabs_chunks/${project.id}").apply {
            if (!exists()) mkdirs()
        }

        _uiState.update {
            it.copy(
                isDubbingGenerating = true,
                dubbingGenerationProgress = 0.05f,
                dubbingProgressInt = 5,
                dubbingStatusMessage = "Đang tạo đoạn 1/$total bằng giọng đã khóa: ${lockSpec.voiceName}...",
                voiceChunks = currentChunks,
                playingAudioTag = null
            )
        }

        dubbingGenerationJob = viewModelScope.launch {
            val workingList = currentChunks.toMutableList()
            var errorCount = 0

            try {
                for (i in workingList.indices) {
                    val chunk = workingList[i]
                    if (chunk.status == VoiceChunkStatus.READY &&
                        chunk.lockedVoiceId == lockSpec.voiceId &&
                        !chunk.audioFilePath.isNullOrBlank() &&
                        File(chunk.audioFilePath).let { f -> f.exists() && f.length() > 1024L }
                    ) {
                        continue
                    }

                    workingList[i] = chunk.copy(status = VoiceChunkStatus.GENERATING, errorMessage = null)
                    _uiState.update {
                        val pct = ((i.toFloat() / total) * 0.9f + 0.05f).coerceIn(0.05f, 0.95f)
                        it.copy(
                            voiceChunks = workingList.toList(),
                            dubbingGenerationProgress = pct,
                            dubbingProgressInt = (pct * 100).toInt(),
                            dubbingStatusMessage = "Đang tạo Đoạn #${chunk.chunkIndex}/$total (${chunk.timeRangeFormatted})..."
                        )
                    }

                    val outFile = File(chunkDir, "chunk_${chunk.chunkIndex}_${lockSpec.voiceId}.mp3")
                    val synthRes = ElevenLabsTtsEngine.synthesizeSpeechToFile(
                        text = chunk.scriptText,
                        voiceId = lockSpec.voiceId,
                        preferences = lockSpec.preferences,
                        outputFile = outFile,
                        forceOverwrite = true
                    )

                    if (synthRes.isSuccess) {
                        val file = synthRes.getOrThrow()
                        val actualDur = ElevenLabsTtsEngine.probeAudioDurationMs(file)
                        workingList[i] = chunk.copy(
                            lockedVoiceId = lockSpec.voiceId,
                            audioFilePath = file.absolutePath,
                            actualAudioDurationMs = actualDur,
                            status = VoiceChunkStatus.READY,
                            errorMessage = null
                        )
                    } else {
                        errorCount++
                        val errMsg = synthRes.exceptionOrNull()?.localizedMessage ?: "Lỗi ElevenLabs"
                        workingList[i] = chunk.copy(
                            lockedVoiceId = lockSpec.voiceId,
                            audioFilePath = null,
                            status = VoiceChunkStatus.FAILED,
                            errorMessage = errMsg
                        )
                    }

                    val updatedProj = (_uiState.value.activeProject ?: project).copy(
                        stage4ChunksJson = Stage4VoiceChunkHelper.serializeChunks(workingList),
                        updatedAt = System.currentTimeMillis()
                    )
                    projectDao.updateProject(updatedProj)
                    _uiState.update { it.copy(activeProject = updatedProj, voiceChunks = workingList.toList()) }
                }

                val isDoneAll = Stage4VoiceChunkHelper.isStage4Complete(workingList, lockSpec)
                _uiState.update {
                    it.copy(
                        isDubbingGenerating = false,
                        dubbingGenerationProgress = if (isDoneAll) 1f else 0.95f,
                        dubbingProgressInt = if (isDoneAll) 100 else 95,
                        dubbingStatusMessage = if (isDoneAll) {
                            "✅ Đủ $total/$total đoạn âm thanh cùng giọng ${lockSpec.voiceName}!"
                        } else {
                            "⚠️ Có $errorCount đoạn lỗi. Bấm \"Tạo lại đoạn này\" ở đoạn bị lỗi."
                        }
                    )
                }

                if (isDoneAll) {
                    showNotice("✅ Đã tạo đủ $total/$total đoạn âm thanh cùng giọng ${lockSpec.voiceName}!")
                } else {
                    val firstErr = workingList.firstOrNull { it.status == VoiceChunkStatus.FAILED }?.errorMessage
                    _uiState.update {
                        it.copy(
                            errorAlertTitle = "Có đoạn giọng đọc bị lỗi",
                            errorAlertMessage = "Hoàn tất ${total - errorCount}/$total đoạn. Còn $errorCount đoạn lỗi${firstErr?.let { msg -> ": $msg" } ?: "."}"
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                val cleaned = workingList.map { c ->
                    if (c.status == VoiceChunkStatus.GENERATING) c.copy(status = VoiceChunkStatus.PENDING) else c
                }
                _uiState.update {
                    it.copy(
                        isDubbingGenerating = false,
                        dubbingGenerationProgress = 0f,
                        dubbingProgressInt = 0,
                        dubbingStatusMessage = "Đã dừng tạo đoạn âm thanh",
                        voiceChunks = cleaned
                    )
                }
            }
        }
    }

    fun regenerateSingleStage4Chunk(chunkIndex: Int) {
        val project = _uiState.value.activeProject ?: return
        val lockSpec = _uiState.value.lockedVoiceSpec
        if (!lockSpec.isLocked || lockSpec.voiceId.isBlank()) {
            showNotice("Giọng chưa khóa.")
            return
        }

        val currentChunks = _uiState.value.voiceChunks.toMutableList()
        val idx = currentChunks.indexOfFirst { it.chunkIndex == chunkIndex }
        if (idx == -1) return

        ElevenLabsTtsEngine.stopAudioPlayback()
        val target = currentChunks[idx]
        currentChunks[idx] = target.copy(status = VoiceChunkStatus.GENERATING, errorMessage = null)
        _uiState.update { it.copy(voiceChunks = currentChunks.toList(), playingAudioTag = null) }

        viewModelScope.launch {
            val chunkDir = File(getApplication<Application>().cacheDir, "elevenlabs_chunks/${project.id}").apply {
                if (!exists()) mkdirs()
            }
            val outFile = File(chunkDir, "chunk_${target.chunkIndex}_${lockSpec.voiceId}.mp3")
            val res = ElevenLabsTtsEngine.synthesizeSpeechToFile(
                text = target.scriptText,
                voiceId = lockSpec.voiceId,
                preferences = lockSpec.preferences,
                outputFile = outFile,
                forceOverwrite = true
            )

            val updatedList = _uiState.value.voiceChunks.toMutableList()
            val pos = updatedList.indexOfFirst { it.chunkIndex == chunkIndex }
            if (pos != -1) {
                if (res.isSuccess) {
                    val f = res.getOrThrow()
                    val dur = ElevenLabsTtsEngine.probeAudioDurationMs(f)
                    updatedList[pos] = updatedList[pos].copy(
                        lockedVoiceId = lockSpec.voiceId,
                        audioFilePath = f.absolutePath,
                        actualAudioDurationMs = dur,
                        status = VoiceChunkStatus.READY,
                        errorMessage = null
                    )
                    showNotice("✅ Đã tạo lại Đoạn #$chunkIndex với cùng giọng ${lockSpec.voiceName}.")
                } else {
                    val err = res.exceptionOrNull()?.localizedMessage ?: "Lỗi ElevenLabs"
                    updatedList[pos] = updatedList[pos].copy(
                        audioFilePath = null,
                        status = VoiceChunkStatus.FAILED,
                        errorMessage = err
                    )
                    showNotice("❌ Tạo lại Đoạn #$chunkIndex thất bại: $err")
                }
                val updatedProject = (_uiState.value.activeProject ?: project).copy(
                    stage4ChunksJson = Stage4VoiceChunkHelper.serializeChunks(updatedList),
                    updatedAt = System.currentTimeMillis()
                )
                projectDao.updateProject(updatedProject)
                _uiState.update { it.copy(activeProject = updatedProject, voiceChunks = updatedList) }
            }
        }
    }

    fun startAiVoiceDubbing() {
        val project = _uiState.value.activeProject
        if (project == null) {
            Toast.makeText(getApplication(), "Vui lòng chọn hoặc nạp video trước!", Toast.LENGTH_SHORT).show()
            showNotice("Vui lòng chọn hoặc nạp video trước!")
            return
        }

        val allNonBlank = _uiState.value.segments.filter { it.vietnameseText.isNotBlank() }
        val approvedSegs = allNonBlank.filter { it.isApproved }
        if (!_uiState.value.isSubtitlesConfirmed || approvedSegs.isEmpty() || approvedSegs.size < allNonBlank.size) {
            Toast.makeText(getApplication(), "Bạn cần bấm Duyệt hết bảng dịch trước khi sang bước lồng tiếng!", Toast.LENGTH_SHORT).show()
            showNotice("⚠️ Cần kiểm tra và bấm Duyệt đủ toàn bộ bảng dịch trước khi tạo giọng đọc.")
            _uiState.update { it.copy(selectedTab = 2) }
            return
        }

        dubbingGenerationJob?.cancel()
        playbackJob?.cancel()
        dubbingService.stopSpeaking()
        lastSpokenSegmentId = null

        val totalCount = approvedSegs.size
        _dubbingProgress.value = 0
        _dubbingStatusText.value = "Đang khởi tạo giọng đọc 1/$totalCount câu - 0%"
        _uiState.update {
            it.copy(
                isDubbingGenerating = true,
                isDubbingPlaying = false,
                dubbingGenerationProgress = 0f,
                dubbingProgressInt = 0,
                dubbingStatusMessage = "Đang khởi tạo giọng đọc 1/$totalCount câu - 0%"
            )
        }

        dubbingGenerationJob = viewModelScope.launch {
            try {
                val dubbedAudioFiles = dubbingService.synthesizeSegmentsInBatches(
                    segments = approvedSegs,
                    config = project.dubbingConfig
                ) { pct, _ ->
                    val currentCount = (pct * totalCount).toInt().coerceIn(1, totalCount)
                    val percentInt = (pct * 100).toInt().coerceIn(0, 100)
                    val statusFormatted = "Đang tạo giọng đọc $currentCount/$totalCount câu - $percentInt%"
                    _dubbingProgress.value = percentInt
                    _dubbingStatusText.value = statusFormatted
                    _uiState.update {
                        it.copy(
                            dubbingGenerationProgress = pct,
                            dubbingProgressInt = percentInt,
                            dubbingStatusMessage = statusFormatted
                        )
                    }
                }

                _dubbingProgress.value = 100
                _dubbingStatusText.value = "Hoàn tất tạo giọng đọc $totalCount câu - 100%"
                _uiState.update {
                    it.copy(
                        isDubbingGenerating = false,
                        isDubbingPlaying = false,
                        dubbingGenerationProgress = 1.0f,
                        dubbingProgressInt = 100,
                        dubbingStatusMessage = "Hoàn tất tạo giọng đọc $totalCount câu!",
                        lastGeneratedAudioFile = dubbedAudioFiles.firstOrNull()?.second
                    )
                }

                Toast.makeText(
                    getApplication(),
                    "Lồng tiếng AI hoàn tất! Đã tạo thành công ${dubbedAudioFiles.size}/$totalCount câu thoại.",
                    Toast.LENGTH_LONG
                ).show()
                showNotice("🎉 Lồng tiếng AI hoàn tất! Đã tạo thành công ${dubbedAudioFiles.size}/$totalCount tệp âm thanh.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                _dubbingProgress.value = 0
                _dubbingStatusText.value = "Đã dừng lồng tiếng"
                _uiState.update {
                    it.copy(
                        isDubbingGenerating = false,
                        isDubbingPlaying = false,
                        dubbingGenerationProgress = 0f,
                        dubbingProgressInt = 0,
                        dubbingStatusMessage = "Đã dừng lồng tiếng"
                    )
                }
            } catch (t: Throwable) {
                _dubbingProgress.value = 0
                _dubbingStatusText.value = "Thất bại khi tạo lồng tiếng"
                val detail = t.localizedMessage ?: t.message ?: t.javaClass.simpleName
                val errMsg = "Thất bại khi tạo lồng tiếng: $detail"
                _uiState.update {
                    it.copy(
                        isDubbingGenerating = false,
                        isDubbingPlaying = false,
                        dubbingGenerationProgress = 0f,
                        dubbingProgressInt = 0,
                        dubbingStatusMessage = "Thất bại khi tạo lồng tiếng",
                        errorAlertTitle = "Lỗi tạo lồng tiếng",
                        errorAlertMessage = detail
                    )
                }
                Toast.makeText(getApplication(), errMsg, Toast.LENGTH_LONG).show()
                showNotice(errMsg)
            }
        }
    }

    fun stopAiVoiceDubbing() {
        dubbingGenerationJob?.cancel()
        playbackJob?.cancel()
        ElevenLabsTtsEngine.stopAudioPlayback()
        dubbingService.stopSpeaking()
        _dubbingProgress.value = 0
        _dubbingStatusText.value = "Đã dừng lồng tiếng"
        _uiState.update {
            it.copy(
                isDubbingGenerating = false,
                isDubbingPlaying = false,
                playingAudioTag = null,
                dubbingGenerationProgress = 0f,
                dubbingProgressInt = 0,
                dubbingStatusMessage = "Đã dừng lồng tiếng"
            )
        }
        Toast.makeText(getApplication(), "Đã dừng đọc lồng tiếng.", Toast.LENGTH_SHORT).show()
        showNotice("Đã dừng đọc lồng tiếng.")
    }

    fun nudgeSegmentTiming(segmentId: Long, deltaStartMs: Long, deltaEndMs: Long) {
        viewModelScope.launch {
            val segments = _uiState.value.segments.toMutableList()
            val index = segments.indexOfFirst { it.id == segmentId }
            if (index != -1) {
                val seg = segments[index]
                val newStart = (seg.startTimeMs + deltaStartMs).coerceAtLeast(0L)
                val newEnd = (seg.endTimeMs + deltaEndMs).coerceAtLeast(newStart + 300L)
                val updated = seg.copy(startTimeMs = newStart, endTimeMs = newEnd)
                segments[index] = updated
                val sorted = segments.sortedBy { it.startTimeMs }
                _uiState.update { it.copy(segments = sorted) }
                subtitleDao.updateSubtitle(updated)
            }
        }
    }

    fun insertSegmentAtCurrentTime() {
        val currentProject = _uiState.value.activeProject ?: return
        val currentMs = _uiState.value.currentPlaybackTimeMs
        viewModelScope.launch {
            val currentSegments = _uiState.value.segments
            val newStart = currentMs
            val newEnd = (currentMs + 2500L).coerceAtMost(currentProject.durationMs.coerceAtLeast(currentMs + 2500L))
            val newSeg = SubtitleSegment(
                projectId = currentProject.id,
                indexNumber = currentSegments.size + 1,
                startTimeMs = newStart,
                endTimeMs = newEnd,
                originalChinese = "",
                vietnameseText = ""
            )
            val newId = subtitleDao.insertSubtitle(newSeg)
            val updated = (currentSegments + newSeg.copy(id = newId)).sortedBy { it.startTimeMs }
            _uiState.update { it.copy(segments = updated) }
            showNotice("Đã chèn phụ đề tại mốc ${SubtitleSegment.formatTimestamp(newStart)}")
        }
    }

    fun mergeSegmentWithNext(segmentId: Long) {
        viewModelScope.launch {
            val segments = _uiState.value.segments.toMutableList()
            val index = segments.indexOfFirst { it.id == segmentId }
            if (index != -1 && index < segments.size - 1) {
                val current = segments[index]
                val next = segments[index + 1]
                val merged = current.copy(
                    endTimeMs = next.endTimeMs,
                    originalChinese = "${current.originalChinese} ${next.originalChinese}".trim(),
                    vietnameseText = "${current.vietnameseText} ${next.vietnameseText}".trim(),
                    isEdited = true
                )
                subtitleDao.deleteSubtitle(next)
                subtitleDao.updateSubtitle(merged)
                segments.removeAt(index + 1)
                segments[index] = merged
                _uiState.update { it.copy(segments = segments) }
                showNotice("Đã gộp câu số ${index + 1} và ${index + 2}")
            }
        }
    }

    fun splitSegment(segmentId: Long) {
        viewModelScope.launch {
            val segments = _uiState.value.segments.toMutableList()
            val index = segments.indexOfFirst { it.id == segmentId }
            if (index != -1) {
                val seg = segments[index]
                val duration = seg.endTimeMs - seg.startTimeMs
                if (duration <= 800) {
                    showNotice("Đoạn thoại quá ngắn để tách đôi!")
                    return@launch
                }
                val midMs = seg.startTimeMs + (duration / 2)

                val wordsCn = seg.originalChinese
                val midCn = wordsCn.length / 2
                val cn1 = wordsCn.take(midCn.coerceAtLeast(1))
                val cn2 = wordsCn.drop(midCn.coerceAtLeast(1))

                val wordsVn = seg.vietnameseText.split(" ")
                val midVn = (wordsVn.size / 2).coerceAtLeast(1)
                val vn1 = wordsVn.take(midVn).joinToString(" ")
                val vn2 = wordsVn.drop(midVn).joinToString(" ")

                val seg1 = seg.copy(
                    endTimeMs = midMs,
                    originalChinese = cn1,
                    vietnameseText = vn1,
                    isEdited = true
                )
                val seg2 = SubtitleSegment(
                    projectId = seg.projectId,
                    indexNumber = seg.indexNumber + 1,
                    startTimeMs = midMs,
                    endTimeMs = seg.endTimeMs,
                    originalChinese = cn2,
                    vietnameseText = vn2,
                    isEdited = true
                )
                subtitleDao.updateSubtitle(seg1)
                val newId = subtitleDao.insertSubtitle(seg2)
                segments[index] = seg1
                segments.add(index + 1, seg2.copy(id = newId))
                _uiState.update { it.copy(segments = segments) }
                showNotice("Đã tách câu số ${index + 1} thành 2 đoạn")
            }
        }
    }

    fun seekTo(timeMs: Long) {
        val project = _uiState.value.activeProject ?: return
        val clamped = timeMs.coerceIn(0L, project.durationMs)
        _uiState.update { it.copy(currentPlaybackTimeMs = clamped) }
        checkPlaybackDubbing(clamped)
    }

    fun togglePlayPause() {
        val willPlay = !_uiState.value.isPlaying
        _uiState.update { it.copy(isPlaying = willPlay) }

        if (willPlay) {
            startPlaybackLoop()
        } else {
            playbackJob?.cancel()
            dubbingService.stopSpeaking()
        }
    }

    private fun startPlaybackLoop() {
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            val project = _uiState.value.activeProject ?: return@launch
            val stepMs = 50L
            while (_uiState.value.isPlaying) {
                delay(stepMs)
                var newTime = _uiState.value.currentPlaybackTimeMs + stepMs
                if (newTime >= project.durationMs) {
                    newTime = 0 // loop
                    lastSpokenSegmentId = null
                }
                _uiState.update { it.copy(currentPlaybackTimeMs = newTime) }
                checkPlaybackDubbing(newTime)
            }
        }
    }

    private fun checkPlaybackDubbing(currentTimeMs: Long) {
        // Chỉ lồng tiếng khi người dùng đã chủ động bấm 'Bắt đầu đọc' trong tab Lồng tiếng
        if (!_uiState.value.isDubbingPlaying) return

        val currentSeg = _uiState.value.segments.find {
            currentTimeMs in it.startTimeMs..it.endTimeMs && it.isApproved && it.vietnameseText.isNotBlank()
        }
        if (currentSeg != null && currentSeg.id != lastSpokenSegmentId) {
            lastSpokenSegmentId = currentSeg.id
            if (_uiState.value.isPlaying) {
                val dubConfig = _uiState.value.activeProject?.dubbingConfig ?: DubbingConfig()
                val segDuration = (currentSeg.endTimeMs - currentSeg.startTimeMs).coerceAtLeast(500L)
                dubbingService.speakText(
                    text = currentSeg.vietnameseText,
                    config = dubConfig,
                    durationMs = segDuration,
                    onError = { err -> showNotice("❌ $err") }
                )
            }
        }
    }

    /**
     * GIAI ĐOẠN 2:
     * 1. Tách khung hình (~1 hình/giây) kèm vùng khoanh phụ đề gốc + tách âm thanh theo đoạn ngắn.
     * 2. Đọc chữ trên hình (phụ đề / tiêu đề / ngày giờ / chú thích) bằng AI thị giác, không rõ ghi [?].
     * 3. Nhận dạng giọng nói tiếng Trung trên các đoạn âm thanh.
     * 4. Gộp chữ trùng nhau liên tiếp, lưu Room DB và mở Tab Bảng chữ gốc.
     */
    fun runStage2Extraction() {
        val project = _uiState.value.activeProject
        if (project == null) {
            _uiState.update {
                it.copy(
                    errorAlertTitle = "Chưa có video",
                    errorAlertMessage = "Vui lòng tải lên video MP4 trước khi quét chữ."
                )
            }
            return
        }

        val videoPath = if (project.videoUri.startsWith("file://")) {
            project.videoUri.removePrefix("file://")
        } else {
            project.videoUri
        }
        val videoFile = File(videoPath)
        if (!videoFile.exists() || videoFile.length() < 1024L) {
            _uiState.update {
                it.copy(
                    errorAlertTitle = "Không tìm thấy video",
                    errorAlertMessage = "Tệp video nguồn không còn trên máy: ${videoFile.absolutePath}"
                )
            }
            return
        }

        processingJob?.cancel()
        processingJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingStage = 1,
                    processingTitle = "Quét chữ & Giọng nói gốc",
                    processingSubtitle = "Tách 1 hình/giây + Âm thanh theo đoạn nhỏ",
                    processingStep1Label = "[1/2] Tách khung hình 1fps & Đọc chữ trên hình",
                    processingStep2Label = "[2/2] Nhận dạng giọng nói tiếng Trung & Gộp bảng",
                    processingStageTitle = "Đang tách khung hình (~1 hình/giây)...",
                    processingProgress = 0.04f,
                    processingLogs = listOf("Bắt đầu quét video: ${project.title}")
                )
            }

            var audioChunksDir: File? = null
            try {
                val visualItems = mutableListOf<SubtitleExtractionMerger.RawExtractedTextItem>()
                val audioItems = mutableListOf<SubtitleExtractionMerger.RawExtractedTextItem>()
                var failedVisualBatches = 0
                var totalVisualBatches = 0
                var lastVisualError: Throwable? = null

                // BƯỚC 1: Tách khung hình 1fps theo lô 10 giây và gửi AI thị giác
                val roi = project.subtitleRoi.normalized()
                addLog("Đang tách khung hình 1 hình/giây (vùng phụ đề ${roi.widthPercent}%x${roi.heightPercent}%)...")
                val extractedFrameCount = VideoFrameExtractor.extractAndProcessFramesInBatches(
                    videoPath = videoFile.absolutePath,
                    durationMsHint = project.durationMs,
                    roi = roi,
                    batchSize = 10,
                    onFrameExtracted = { extracted, total ->
                        val framePct = 0.04f + (extracted.toFloat() / total.coerceAtLeast(1)) * 0.16f
                        _uiState.update {
                            it.copy(
                                processingProgress = framePct.coerceAtMost(0.50f),
                                processingStageTitle = "Đang tách khung hình $extracted/$total..."
                            )
                        }
                    },
                    onBatchReady = { batchIdx, totalBatches, batchFrames ->
                        totalVisualBatches = totalBatches
                        val startSec = batchFrames.first().timestampMs / 1000L
                        val endSec = batchFrames.last().timestampMs / 1000L
                        _uiStateupdateSafe(
                            stage = 1,
                            progress = 0.20f + ((batchIdx.toFloat() / totalBatches.coerceAtLeast(1)) * 0.35f),
                            title = "Đọc chữ trên hình (lô ${batchIdx + 1}/$totalBatches • ${startSec}s-${endSec}s)..."
                        )
                        addLog("AI thị giác đang đọc lô ${batchIdx + 1}/$totalBatches (${batchFrames.size} khung hình)...")

                        val res = FirebaseGeminiService.extractVisualTextFromFrameBatch(
                            frames = batchFrames,
                            roi = roi,
                            videoTitle = project.title
                        )
                        res.onSuccess { items ->
                            visualItems.addAll(items)
                            addLog("-> Lô ${batchIdx + 1}: tìm thấy ${items.size} đoạn chữ trên hình.")
                        }.onFailure { err ->
                            failedVisualBatches++
                            lastVisualError = err
                            addLog("⚠️ Lô hình ${batchIdx + 1} lỗi: ${err.localizedMessage ?: err.message}")
                        }
                    }
                )
                addLog("Đã đọc xong $extractedFrameCount khung hình ($totalVisualBatches lô).")

                // BƯỚC 2: Tách âm thanh thành từng đoạn <= 25s và nhận dạng giọng nói tiếng Trung
                _uiStateupdateSafe(
                    stage = 2,
                    progress = 0.58f,
                    title = "Đang tách âm thanh thành đoạn nhỏ..."
                )
                val audioResult = AudioExtractorHelper.extractAudioChunksFromVideo(getApplication(), videoFile)
                val chunkedAudio = audioResult.getOrElse { err ->
                    throw err
                }
                audioChunksDir = chunkedAudio.chunks.firstOrNull()?.file?.parentFile

                var failedAudioChunks = 0
                var lastAudioError: Throwable? = null
                if (!chunkedAudio.hasAudioTrack || chunkedAudio.chunks.isEmpty()) {
                    addLog("Video không có giọng nói/âm thanh, giữ kết quả chữ trên hình.")
                } else {
                    val totalChunks = chunkedAudio.chunks.size
                    addLog("Đã chia âm thanh thành $totalChunks đoạn. Đang nhận dạng tiếng Trung...")
                    for ((idx, chunk) in chunkedAudio.chunks.withIndex()) {
                        _uiStateupdateSafe(
                            stage = 2,
                            progress = 0.60f + ((idx.toFloat() / totalChunks.coerceAtLeast(1)) * 0.30f),
                            title = "Nhận dạng giọng nói (đoạn ${idx + 1}/$totalChunks)..."
                        )
                        val asrRes = FirebaseGeminiService.transcribeChineseAudioChunk(
                            chunk = chunk,
                            videoTitle = project.title
                        )
                        asrRes.onSuccess { items ->
                            audioItems.addAll(items)
                            addLog("-> Đoạn âm ${idx + 1}/$totalChunks: ${items.size} câu thoại.")
                        }.onFailure { err ->
                            failedAudioChunks++
                            lastAudioError = err
                            addLog("⚠️ Đoạn âm ${idx + 1} lỗi: ${err.localizedMessage ?: err.message}")
                        }
                    }
                }

                // Kiểm tra lỗi toàn phần (không che giấu lỗi nếu mọi nguồn AI đều thất bại)
                val allVisualFailed = totalVisualBatches > 0 && failedVisualBatches >= totalVisualBatches
                val allAudioFailed = chunkedAudio.chunks.isNotEmpty() && failedAudioChunks >= chunkedAudio.chunks.size
                if (visualItems.isEmpty() && audioItems.isEmpty() && (allVisualFailed || allAudioFailed)) {
                    val cause = lastVisualError ?: lastAudioError ?: IllegalStateException("Không thể đọc dữ liệu từ AI.")
                    throw cause
                }

                _uiStateupdateSafe(
                    stage = 2,
                    progress = 0.94f,
                    title = "Đang gộp chữ trùng lặp và lập bảng..."
                )
                val mergedSegments = SubtitleExtractionMerger.mergeVisualAndAudio(
                    projectId = project.id,
                    visualItems = visualItems,
                    audioItems = audioItems,
                    videoDurationMs = project.durationMs
                )

                subtitleDao.deleteSubtitlesForProject(project.id)
                if (mergedSegments.isNotEmpty()) {
                    subtitleDao.insertSubtitles(mergedSegments)
                }
                val savedSegments = subtitleDao.getSubtitlesList(project.id)

                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        processingStage = 2,
                        processingProgress = 1.0f,
                        processingStageTitle = "Hoàn tất quét bảng chữ gốc!",
                        segments = savedSegments,
                        translationSuccessful = false,
                        isSubtitlesConfirmed = false,
                        selectedTab = 1
                    )
                }

                val unclearCount = savedSegments.count { it.hasUnclearText }
                val warningSuffix = buildString {
                    if (failedVisualBatches > 0 || failedAudioChunks > 0) {
                        append(" (Có ${failedVisualBatches} lô hình, ${failedAudioChunks} đoạn âm bị lỗi khi quét)")
                    }
                    if (unclearCount > 0) {
                        append(" • Có $unclearCount dòng chứa [?] cần kiểm tra lại")
                    }
                }
                showNotice("Đã quét xong ${savedSegments.size} dòng chữ gốc$warningSuffix.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        processingProgress = 0f,
                        processingStageTitle = "Đã hủy quét video."
                    )
                }
            } catch (t: Throwable) {
                val detail = t.localizedMessage ?: t.message ?: "Lỗi kết nối AI"
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        errorAlertTitle = "Quét chữ thất bại",
                        errorAlertMessage = "Không thể hoàn tất quét chữ & giọng nói: $detail"
                    )
                }
            } finally {
                try {
                    audioChunksDir?.deleteRecursively()
                } catch (_: Exception) {}
            }
        }
    }

    private fun _uiStateupdateSafe(stage: Int, progress: Float, title: String) {
        _uiState.update {
            it.copy(
                processingStage = stage,
                processingProgress = progress.coerceIn(0f, 1f),
                processingStageTitle = title
            )
        }
    }

    /**
     * Dịch thuật phụ đề AI độc lập cho Tab Phụ đề:
     * [1/2] Bóc tách âm thanh video (Whisper AI)
     * [2/2] Dịch thuật ngữ cảnh chuẩn xác sang Tiếng Việt (Gemini Flash Batch JSON)
     * Sau khi dịch, hiển thị danh sách phụ đề ở Tab Phụ đề để người dùng đọc/sửa/duyệt.
     * Quá trình lồng tiếng TTS hoàn toàn độc lập và chỉ chạy khi bấm 'Bắt đầu đọc' tại Tab Lồng tiếng.
     */
    fun runFullPipeline() {
        val project = _uiState.value.activeProject
        if (project == null) {
            _uiState.update {
                it.copy(
                    errorAlertTitle = "Chưa có video",
                    errorAlertMessage = "Vui lòng thêm hoặc chọn video trước khi chạy dịch thuật!"
                )
            }
            return
        }

        // Module 1: Firebase AI Logic Engine Selection (không cần API Key cá nhân)
        val userApiKeyInput = _uiState.value.userApiKey
        val engineName = "XThoáng AI (Firebase AI Logic - Gemini 3.8 Flash)"

        processingJob?.cancel()
        processingJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessing = true,
                    processingStage = 1,
                    processingTitle = "Tiến trình Dịch Phụ Đề AI",
                    processingSubtitle = "Bóc tách & Dịch thuật -> Tự động lưu .SRT/.TXT",
                    processingStep1Label = "[1/2] Bóc tách âm thanh lời thoại",
                    processingStep2Label = "[2/2] Dịch ngữ cảnh sang Tiếng Việt & Lưu .SRT",
                    processingStageTitle = "[1/2] Bóc tách âm thanh video...",
                    processingProgress = 0.1f,
                    processingLogs = listOf("Khởi động hệ thống xử lý AI...")
                )
            }

            try {
                // Determine source raw speech segments: Prioritize segments currently loaded in UI or DB
                val currentSegments = _uiState.value.segments.ifEmpty {
                    subtitleDao.getSubtitlesList(project.id)
                }
                var rawSource = currentSegments
                var aiTranscriptionError: String? = null

                if (rawSource.isEmpty()) {
                    // Kiểm tra tệp video thực tế trên máy để bóc tách âm thanh và gọi Firebase AI Logic Speech-to-Text
                    val videoPath = if (project.videoUri.startsWith("file://")) project.videoUri.removePrefix("file://") else project.videoUri
                    val videoFile = File(videoPath)
                    if (videoFile.exists()) {
                        addLog("[1/2] Bóc tách luồng âm thanh thực tế từ tệp video...")
                        _uiState.update {
                            it.copy(
                                processingStage = 1,
                                processingStageTitle = "[1/2] Bóc tách âm thanh video...",
                                processingProgress = 0.2f
                            )
                        }
                        val extractedResult = AudioExtractorHelper.extractAudioFromVideoWithResult(getApplication(), videoFile)
                        val extracted = extractedResult.getOrNull()
                        if (extracted != null && extracted.audioFile.exists()) {
                            addLog("-> Đã tách xong âm thanh (${extracted.durationMs / 1000}s). Đang gửi luồng Audio lên Firebase AI Logic (Gemini 3.8 Flash) để bóc tách lời thoại & tạo phụ đề...")
                            _uiState.update {
                                it.copy(
                                    processingProgress = 0.35f,
                                    processingStageTitle = "[1/2] Gemini 3.8 Flash đang phân tích âm thanh & dịch..."
                                )
                            }
                            val subtitlerResult = GeminiAudioSubtitler.defaultInstance.extractAudioAndGenerateSubtitles(
                                context = getApplication(),
                                audioOrVideoFile = extracted.audioFile,
                                userApiKey = userApiKeyInput,
                                videoTitle = project.title,
                                projectId = project.id
                            )
                            subtitlerResult.exceptionOrNull()?.let { err ->
                                aiTranscriptionError = err.localizedMessage ?: err.message
                                addLog("⚠️ Firebase AI Logic bóc tách âm thanh gặp lỗi: $aiTranscriptionError")
                            }
                            val transcribedSegments = subtitlerResult.getOrNull()
                                ?: TranslationService.transcribeAndTranslateAudioWithGemini(
                                    audioFile = extracted.audioFile,
                                    userApiKey = userApiKeyInput,
                                    videoTitle = project.title,
                                    projectId = project.id
                                )
                            if (!transcribedSegments.isNullOrEmpty()) {
                                addLog("✅ Firebase AI Logic đã bóc tách thành công ${transcribedSegments.size} câu phụ đề kèm mốc thời gian từ âm thanh video!")
                                rawSource = transcribedSegments
                            }
                        } else {
                            aiTranscriptionError = extractedResult.exceptionOrNull()?.localizedMessage
                                ?: "Không thể tách luồng âm thanh từ video này."
                            addLog("⚠️ $aiTranscriptionError")
                        }
                    } else {
                        aiTranscriptionError = "Tệp video nguồn không tồn tại trên thiết bị: ${videoFile.absolutePath}"
                        addLog("⚠️ $aiTranscriptionError")
                    }
                }

                if (rawSource.isEmpty()) {
                    val detailError = if (!aiTranscriptionError.isNullOrBlank()) {
                        "Không thể bóc tách phụ đề tự động ($aiTranscriptionError). Vui lòng kiểm tra kết nối mạng/App Check hoặc nạp tệp phụ đề .SRT."
                    } else {
                        "Video chưa có dữ liệu phụ đề để dịch. Vui lòng nạp tệp phụ đề .SRT hoặc nhập video có kèm âm thanh lời thoại."
                    }
                    _uiState.update {
                        it.copy(
                            isProcessing = false,
                            errorAlertTitle = "Chưa có phụ đề",
                            errorAlertMessage = detailError
                        )
                    }
                    showNotice("⚠️ Chưa có phụ đề! $detailError")
                    return@launch
                }

                addLog("-> Đã nạp ${rawSource.size} câu thoại chuẩn thời lượng.")
                _uiState.update {
                    it.copy(
                        processingStage = 2,
                        processingProgress = 0.4f,
                        processingStageTitle = "[2/2] Đang dịch thuật ngữ cảnh ($engineName)..."
                    )
                }

                // STAGE 2: Dịch thuật AI hàng loạt (Gemini Flash Batch JSON hoặc Google Neural Failsafe)
                val videoCategory = "Ẩm thực & Đời sống Douyin"

                addLog("[2/2] Dịch thuật ngữ cảnh toàn bộ ${rawSource.size} câu thoại với $engineName...")
                val updatedSegments = TranslationService.translateBatchSegments(
                    segments = rawSource,
                    userApiKey = userApiKeyInput,
                    videoTitle = project.title,
                    videoCategory = videoCategory
                ) { pct, msg ->
                    val combinedPct = 0.4f + (pct * 0.55f)
                    _uiState.update {
                        it.copy(
                            processingProgress = combinedPct,
                            processingStageTitle = msg
                        )
                    }
                }

                // Làm sạch phụ đề trùng lặp và template loops qua TranslationRepository
                val cleanedSegments = TranslationRepository.cleanSubtitleSegments(updatedSegments)

                cleanedSegments.forEachIndexed { i, seg ->
                    addLog("  [${i + 1}/${cleanedSegments.size}]: ${seg.vietnameseText}")
                }

                // Save to Room DB
                subtitleDao.deleteSubtitlesForProject(project.id)
                subtitleDao.insertSubtitles(cleanedSegments)

                // Tự động xuất lưu tệp .SRT và .TXT vào máy ngay sau khi dịch xong phụ đề
                val autoSrtFile = try {
                    VideoExportService.exportSrtFile(getApplication(), project, cleanedSegments)
                } catch (e: Exception) {
                    null
                }
                val autoTxtFile = try {
                    VideoExportService.exportTranscriptFile(getApplication(), project, cleanedSegments)
                } catch (e: Exception) {
                    null
                }
                if (autoSrtFile != null) {
                    addLog("-> Đã tự động xuất tệp phụ đề: ${autoSrtFile.name}")
                }

                // Hoàn tất Luồng 1 (Phụ đề độc lập). Dừng lại và chuyển sang Tab Phụ đề để người dùng duyệt
                _uiState.update {
                    it.copy(
                        processingStage = 2,
                        processingProgress = 1.0f,
                        processingStageTitle = "Hoàn tất bóc tách & dịch phụ đề!",
                        segments = cleanedSegments,
                        lastExportedSrt = autoSrtFile,
                        lastExportedTxt = autoTxtFile,
                        translationSuccessful = true,
                        isSubtitlesConfirmed = false,
                        isDubbingPlaying = false,
                        isProcessing = false,
                        selectedTab = 2 // Chuyển sang Tab Duyệt dịch
                    )
                }
                showNotice("✅ Đã dịch xong phụ đề & tự động xuất file .SRT/.TXT vào thư mục Download/Rexth! Hãy kiểm tra nội dung trước khi sang bước lồng tiếng.")
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        processingProgress = 0f,
                        processingStageTitle = "Đã hủy tiến trình."
                    )
                }
            } catch (e: ApiKeyException) {
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        errorAlertTitle = "Lỗi kết nối dịch thuật",
                        errorAlertMessage = e.message ?: "Lỗi kết nối AI, vui lòng thử lại."
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isProcessing = false,
                        translationSuccessful = false,
                        errorAlertTitle = "Quá trình dịch thất bại",
                        errorAlertMessage = "Quá trình dịch thất bại: ${t.localizedMessage ?: t.message ?: "Vui lòng kiểm tra lại kết nối mạng hoặc thử lại."}"
                    )
                }
            }
        }
    }

    // Đã xóa bỏ hoàn toàn hàm createContextualChineseSegments và toàn bộ dữ liệu mẫu cứng (Lỗi 4)

    /**
     * Luồng 1 (Alias): Chạy dịch phụ đề độc lập (Whisper AI + Gemini AI -> Tự động lưu .SRT/.TXT)
     */
    fun runSubtitleTranslationOnly() {
        runFullPipeline()
    }

    /**
     * Luồng 2 (Độc lập): Tạo tệp âm thanh lồng tiếng AI từ danh sách phụ đề (.SRT)
     * Duyệt qua các phân đoạn câu thoại, gọi Edge-TTS/TTS tổng hợp các file WAV và gộp thành master audio
     */
    fun runDubbingGenerationOnly() {
        val project = _uiState.value.activeProject
        if (project == null) {
            showNotice("Vui lòng thêm hoặc chọn video trước khi tạo giọng lồng tiếng!")
            return
        }

        val nonBlankSegments = _uiState.value.segments.filter { it.vietnameseText.isNotBlank() }
        val approvedSegments = nonBlankSegments.filter { it.isApproved }
        if (!_uiState.value.isSubtitlesConfirmed || approvedSegments.isEmpty() || approvedSegments.size < nonBlankSegments.size) {
            showNotice("⚠️ Bạn cần kiểm tra và bấm Duyệt hết bảng dịch ở Bước 3 trước khi tạo giọng đọc!")
            _uiState.update { it.copy(selectedTab = 2) }
            return
        }
        val segments = approvedSegments

        dubbingGenerationJob?.cancel()
        dubbingGenerationJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDubbingGenerating = true,
                    dubbingGenerationProgress = 0.05f,
                    dubbingStatusMessage = "Khởi động bộ máy Edge-TTS: Chuẩn bị tạo âm thanh lồng tiếng cho ${segments.size} câu thoại..."
                )
            }

            try {
                val dubConfig = project.dubbingConfig

                val dubbedAudioFiles = dubbingService.synthesizeSegmentsInBatches(
                    segments = segments,
                    config = dubConfig
                ) { pct, _ ->
                    val currentCount = (pct * segments.size).toInt().coerceIn(1, segments.size)
                    val percentInt = (pct * 100).toInt().coerceIn(0, 100)
                    val statusFormatted = "Đang tạo giọng đọc $currentCount/${segments.size} câu - $percentInt%"
                    _dubbingProgress.value = percentInt
                    _dubbingStatusText.value = statusFormatted
                    _uiState.update {
                        it.copy(
                            dubbingGenerationProgress = pct,
                            dubbingProgressInt = percentInt,
                            dubbingStatusMessage = statusFormatted
                        )
                    }
                }

                if (dubbedAudioFiles.isEmpty()) {
                    throw IllegalStateException("Không tạo được tệp âm thanh lồng tiếng nào.")
                }

                _uiState.update {
                    it.copy(
                        dubbingGenerationProgress = 0.95f,
                        dubbingProgressInt = 95,
                        dubbingStatusMessage = "Đang đồng bộ ghép nối các đoạn thoại thành tệp audio .WAV hoàn chỉnh..."
                    )
                }

                val masterAudioFile = VideoExportService.exportDubbedAudioFile(
                    context = getApplication(),
                    project = project,
                    audioFiles = dubbedAudioFiles
                )

                _dubbingProgress.value = 100
                _dubbingStatusText.value = "Hoàn tất tạo tệp lồng tiếng!"
                _uiState.update {
                    it.copy(
                        isDubbingGenerating = false,
                        dubbingGenerationProgress = 1.0f,
                        dubbingProgressInt = 100,
                        dubbingStatusMessage = "Hoàn tất tạo tệp lồng tiếng!",
                        lastGeneratedAudioFile = masterAudioFile
                    )
                }

                Toast.makeText(getApplication(), "Lồng tiếng AI hoàn tất! Đã lưu: ${masterAudioFile.name}", Toast.LENGTH_LONG).show()
                showNotice("🎙️ Đã tạo xong file âm thanh lồng tiếng độc lập: ${masterAudioFile.name} và lưu vào thư mục Download/Rexth!")
            } catch (e: kotlinx.coroutines.CancellationException) {
                _dubbingProgress.value = 0
                _dubbingStatusText.value = "Đã dừng lồng tiếng"
                _uiState.update {
                    it.copy(
                        isDubbingGenerating = false,
                        dubbingGenerationProgress = 0f,
                        dubbingProgressInt = 0,
                        dubbingStatusMessage = "Đã dừng lồng tiếng"
                    )
                }
            } catch (t: Throwable) {
                _dubbingProgress.value = 0
                _dubbingStatusText.value = "Thất bại khi tạo lồng tiếng"
                val detail = t.localizedMessage ?: t.message ?: t.javaClass.simpleName
                _uiState.update {
                    it.copy(
                        isDubbingGenerating = false,
                        dubbingGenerationProgress = 0f,
                        dubbingProgressInt = 0,
                        errorAlertTitle = "Lỗi tạo lồng tiếng",
                        errorAlertMessage = "Không thể tạo file lồng tiếng: $detail"
                    )
                }
                Toast.makeText(getApplication(), "Thất bại khi tạo lồng tiếng: $detail", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Module 4: Unified Export & Auto-Cleanup
     * Supports both full dubbed/subtitled video export and direct export without translation/subtitles if requested.
     * Incorporates battery safety protection and 5-minute timeout protection.
     */
    fun startExportAndCleanup(directExport: Boolean = false, bypassBatteryCheck: Boolean = false) {
        val currentState = _uiState.value
        val project = currentState.activeProject
        if (project == null) {
            _uiState.update {
                it.copy(
                    errorAlertTitle = "Chưa có video",
                    errorAlertMessage = "Vui lòng thêm hoặc chọn video trước khi xuất!"
                )
            }
            return
        }

        if (!directExport) {
            val readiness = Stage5ExportHelper.evaluateReadiness(
                project = project,
                segments = currentState.segments,
                isSubtitlesConfirmed = currentState.isSubtitlesConfirmed,
                lockedVoiceSpec = currentState.lockedVoiceSpec,
                voiceChunks = currentState.voiceChunks,
                verifyAudioFilesOnDisk = true
            )
            if (!readiness.isReady) {
                val targetTab = if (!readiness.isStage3Approved) 2 else 3
                val detailMsg = readiness.blockingReasonsVi.joinToString("\n• ", prefix = "• ")
                _uiState.update {
                    it.copy(
                        selectedTab = targetTab,
                        errorAlertTitle = "Chưa đủ điều kiện xuất MP4",
                        errorAlertMessage = "Vui lòng hoàn tất các bước trước khi xuất video 1080x1920:\n$detailMsg"
                    )
                }
                showNotice("⚠️ Chưa thể xuất MP4: ${readiness.blockingReasonsVi.firstOrNull().orEmpty()}")
                return
            }
        }

        // Cơ chế bảo vệ pin: Kiểm tra dung lượng pin trước tác vụ render nặng
        if (!bypassBatteryCheck) {
            val currentBattery = BatteryHelper.getBatteryInfo(getApplication())
            if (currentBattery.isLowBattery) {
                _uiState.update {
                    it.copy(
                        batteryInfo = currentBattery,
                        showLowBatteryExportWarningDialog = true,
                        pendingExportDirect = directExport
                    )
                }
                return
            }
        }

        val segments = if (directExport) emptyList() else currentState.segments
        val voiceChunks = if (directExport) emptyList() else currentState.voiceChunks
        val lockedVoiceSpec = currentState.lockedVoiceSpec
        val hasSubtitlesOrDubbing = segments.isNotEmpty() && segments.any { it.vietnameseText.isNotBlank() }

        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRenderingFFmpeg = true,
                    ffmpegRenderProgress = 0.05f,
                    ffmpegStatusMessage = if (hasSubtitlesOrDubbing && !directExport) {
                        "Khởi tạo tiến trình xuất MP4 dọc 1080x1920 (Làm mờ vùng khoanh + Giọng ElevenLabs)..."
                    } else {
                        "Khởi tạo tiến trình xuất MP4 dọc 1080x1920..."
                    }
                )
            }

            try {
                val exportedVideo = VideoExportService.renderVideoWithFFmpeg(
                    context = getApplication(),
                    project = project,
                    segments = segments,
                    options = currentState.ffmpegOptions,
                    voiceDubbingService = null,
                    voiceChunks = voiceChunks,
                    lockedVoiceSpec = lockedVoiceSpec
                ) { _, pct, msg ->
                    _uiState.update {
                        it.copy(
                            ffmpegRenderProgress = pct,
                            ffmpegStatusMessage = msg
                        )
                    }
                }

                val successMsg = if (hasSubtitlesOrDubbing && !directExport) {
                    "Xuất video MP4 dọc 1080x1920 thành công! Đã làm mờ chữ gốc, đặt phụ đề Việt và hòa âm giọng ${lockedVoiceSpec.voiceName} khớp mốc thời gian."
                } else {
                    "Xuất video MP4 dọc 1080x1920 hoàn tất thành công! Đã lưu vào máy."
                }

                _uiState.update {
                    it.copy(
                        isRenderingFFmpeg = false,
                        ffmpegRenderProgress = 1.0f,
                        exportSuccessMessage = successMsg,
                        lastExportedVideo = exportedVideo,
                        lastDownloadedFileName = exportedVideo.name
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _uiState.update {
                    it.copy(
                        isRenderingFFmpeg = false,
                        ffmpegRenderProgress = 0f,
                        ffmpegStatusMessage = ""
                    )
                }
                showNotice("Đã hủy tiến trình xuất video theo yêu cầu.")
                throw e
            } catch (t: Throwable) {
                val detail = Stage5ExportHelper.formatStage5VietnameseError(t)
                _uiState.update {
                    it.copy(
                        isRenderingFFmpeg = false,
                        errorAlertTitle = "Lỗi xuất video MP4",
                        errorAlertMessage = "Không thể xuất video MP4 1080x1920:\n$detail"
                    )
                }
                showNotice("❌ Lỗi xuất MP4: $detail")
            }
        }
    }

    /**
     * Hủy bỏ tiến trình render video FFmpeg đang chạy
     */
    fun cancelFFmpegRendering() {
        renderJob?.cancel()
        renderJob = null
        _uiState.update {
            it.copy(
                isRenderingFFmpeg = false,
                ffmpegRenderProgress = 0f,
                ffmpegStatusMessage = ""
            )
        }
        showNotice("Đã hủy xuất video và mở lại thao tác giao diện.")
    }

    fun startDirectVideoExport() {
        startExportAndCleanup(directExport = true)
    }

    private suspend fun performAutoCleanup(projectId: String) {
        try {
            // 1. Delete temp dubbing files
            dubbingService.clearTempAudioFiles()
            val cacheDubDir = File(getApplication<Application>().cacheDir, "dubbing_audio")
            if (cacheDubDir.exists()) {
                cacheDubDir.listFiles()?.forEach { it.delete() }
            }

            // 2. Clear current subtitles in Room DB
            subtitleDao.deleteSubtitlesForProject(projectId)

            // 3. Reset UI state to completely clean slate ready for next session
            _uiState.update {
                it.copy(
                    segments = emptyList(),
                    translationSuccessful = false,
                    currentPlaybackTimeMs = 0,
                    isPlaying = false,
                    activeProject = null,
                    lastExportedVideo = null,
                    lastExportedSrt = null,
                    lastExportedTxt = null
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e("StudioViewModel", "Cleanup error: ${t.message}")
        }
    }

    fun startFFmpegRendering(options: FFmpegOptions = _uiState.value.ffmpegOptions) {
        startExportAndCleanup()
    }

    fun exportSrtOnly() {
        val project = _uiState.value.activeProject ?: return
        val segments = _uiState.value.segments
        viewModelScope.launch {
            try {
                val file = VideoExportService.exportSrtFile(getApplication(), project, segments)
                _uiState.update { it.copy(lastExportedSrt = file) }
                showNotice("Đã lưu file phụ đề: ${file.name}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = t.localizedMessage ?: t.message ?: "Không thể xuất file SRT"
                _uiState.update {
                    it.copy(errorAlertTitle = "Lỗi xuất phụ đề", errorAlertMessage = errMsg)
                }
                showNotice("❌ Lỗi xuất phụ đề: $errMsg")
            }
        }
    }

    fun exportTranscriptOnly() {
        val project = _uiState.value.activeProject ?: return
        val segments = _uiState.value.segments
        viewModelScope.launch {
            try {
                val file = VideoExportService.exportTranscriptFile(getApplication(), project, segments)
                _uiState.update { it.copy(lastExportedTxt = file) }
                showNotice("Đã lưu bản kịch bản thoại: ${file.name}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = t.localizedMessage ?: t.message ?: "Không thể xuất kịch bản TXT"
                _uiState.update {
                    it.copy(errorAlertTitle = "Lỗi xuất kịch bản", errorAlertMessage = errMsg)
                }
                showNotice("❌ Lỗi xuất kịch bản: $errMsg")
            }
        }
    }

    fun updateFFmpegOptions(options: FFmpegOptions) {
        _uiState.update { it.copy(ffmpegOptions = options) }
    }

    fun shareExportedFile(file: File, mimeType: String) {
        VideoExportService.shareFile(getApplication(), file, mimeType).onFailure { err ->
            showNotice("❌ Không thể chia sẻ tệp ${file.name}: ${err.localizedMessage ?: err.message}")
        }
    }

    fun downloadFileToDevice(file: File, mimeType: String) {
        viewModelScope.launch {
            val success = VideoExportService.downloadToDeviceDownloads(getApplication(), file, mimeType)
            if (success) {
                _uiState.update { it.copy(lastDownloadedFileName = file.name) }
                showNotice("📥 Đã tải file vào thư mục Download/Rexth: ${file.name}")
            } else {
                showNotice("❌ Không thể lưu tệp vào Download/Rexth: ${file.name} (kiểm tra quyền lưu trữ hoặc tệp nguồn).")
            }
        }
    }

    fun openExportedFile(file: File, mimeType: String) {
        VideoExportService.openFileWithSystemViewer(getApplication(), file, mimeType).onFailure { err ->
            showNotice("❌ Không thể mở tệp ${file.name}: ${err.localizedMessage ?: err.message}")
        }
    }

    private fun addLog(log: String) {
        _uiState.update { it.copy(processingLogs = it.processingLogs + log) }
    }

    fun showNotice(msg: String) {
        _uiState.update { it.copy(userNotice = msg) }
    }

    fun clearNotice() {
        _uiState.update { it.copy(userNotice = null) }
    }

    fun dismissProcessingDialog() {
        _uiState.update { it.copy(isProcessing = false) }
    }

    fun cancelProcessing() {
        processingJob?.cancel()
        processingJob = null
        _uiState.update {
            it.copy(
                isProcessing = false,
                processingProgress = 0f,
                processingStageTitle = "Đã hủy tiến trình."
            )
        }
        showNotice("Đã hủy tiến trình đang xử lý.")
    }

    /**
     * Xác nhận tiếp tục xuất video bất chấp cảnh báo pin yếu
     */
    fun confirmExportDespiteLowBattery() {
        val direct = _uiState.value.pendingExportDirect
        _uiState.update { it.copy(showLowBatteryExportWarningDialog = false) }
        startExportAndCleanup(directExport = direct, bypassBatteryCheck = true)
    }

    /**
     * Đóng hộp thoại cảnh báo pin yếu
     */
    fun dismissLowBatteryDialog() {
        _uiState.update { it.copy(showLowBatteryExportWarningDialog = false) }
    }

    /**
     * Tắt banner cảnh báo pin yếu trên màn hình chính
     */
    fun dismissBatteryBanner() {
        _uiState.update { it.copy(isBatteryBannerDismissed = true) }
    }

    /**
     * Làm mới thông tin pin tức thời
     */
    fun refreshBatteryStatus() {
        val current = BatteryHelper.getBatteryInfo(getApplication())
        _uiState.update { it.copy(batteryInfo = current) }
    }

    fun restoreFromCloudProject(
        cloudProject: CloudProject,
        cloudSegments: List<CloudSubtitleSegment>
    ) {
        viewModelScope.launch {
            val localProject = cloudProject.toLocalProject()
            val localSegments = cloudSegments.map { it.toLocalSegment(localProject.id) }
            projectDao.insertProject(localProject)
            subtitleDao.deleteSubtitlesForProject(localProject.id)
            if (localSegments.isNotEmpty()) {
                subtitleDao.insertSubtitles(localSegments)
            }
            val savedSegments = subtitleDao.getSubtitlesList(localProject.id)
            _uiState.update {
                it.copy(
                    activeProject = localProject,
                    hasVideoLoaded = true,
                    segments = savedSegments,
                    stage3Glossary = Stage3TranslationHelper.parseGlossary(localProject.glossaryJson),
                    currentPlaybackTimeMs = 0L,
                    isPlaying = false,
                    isDubbingPlaying = false,
                    isSubtitlesConfirmed = savedSegments.isNotEmpty() && savedSegments.all { seg -> seg.isApproved && seg.vietnameseText.isNotBlank() },
                    selectedTab = 0
                )
            }
            showNotice("☁️ Đã nạp dự án \"${localProject.title}\" (${savedSegments.size} phụ đề) từ Cloud.")
        }
    }

    override fun onCleared() {
        super.onCleared()
        playbackJob?.cancel()
        ElevenLabsTtsEngine.stopAudioPlayback()
        dubbingService.clearTempAudioFiles()
        dubbingService.release()
    }
}

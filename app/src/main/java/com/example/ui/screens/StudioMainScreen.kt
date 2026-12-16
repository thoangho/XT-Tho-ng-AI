package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AspectRatio
import com.example.ui.components.BatteryIndicatorBadge
import com.example.ui.components.CloudSyncDialog
import com.example.ui.components.LowBatteryWarningBanner
import com.example.ui.components.LowBatteryExportWarningDialog
import com.example.ui.components.ExportStudioCard
import com.example.ui.components.FFmpegRenderOverlayDialog
import com.example.ui.components.VoiceDubbingOverlayDialog
import com.example.ui.components.MaskControlsCard
import com.example.ui.components.ProcessingProgressDialog
import com.example.ui.components.SampleVideoPickerSheet
import com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsTtsEngine
import com.example.ui.components.Stage2ExtractionTableCard
import com.example.ui.components.Stage3ReviewCard
import com.example.ui.components.Stage4ElevenLabsVoiceCard
import com.example.ui.components.SubtitleRoiFrameSelectorCard
import com.example.ui.components.VideoPlayerWithOverlay
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBgDark
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioGreen
import com.example.ui.theme.StudioPurple
import com.example.ui.theme.StudioPurpleLight
import com.example.ui.theme.StudioSurfaceCard
import com.example.ui.viewmodel.CloudActionState
import com.example.ui.viewmodel.CloudSyncViewModel
import com.example.ui.viewmodel.CloudUiState
import com.example.ui.viewmodel.StudioViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioMainScreen(
    viewModel: StudioViewModel,
    cloudSyncViewModel: CloudSyncViewModel? = null,
    userDisplayName: String? = null,
    userEmail: String? = null,
    onSignOut: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showSamplePicker by remember { mutableStateOf(false) }
    var showCloudSyncDialog by remember { mutableStateOf(false) }

    // System Video File Picker (GetContent contract: works universally on ALL Android versions & devices)
    val getContentVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importCustomVideo(uri, context)
        }
    }

    // Secondary Photo Picker fallback
    val pickVisualMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importCustomVideo(uri, context)
        }
    }

    // Subtitle File Picker for .srt and .vtt files
    val getSubtitleFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.importSubtitleFileFromUri(uri, context)
        }
    }

    LaunchedEffect(state.userNotice) {
        state.userNotice?.let { notice ->
            snackbarHostState.showSnackbar(notice)
            viewModel.clearNotice()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = StudioBgDark,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.wrapContentWidth()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = StudioCyan.copy(alpha = 0.2f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, StudioCyan.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = "RX",
                                color = StudioCyan,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Column(modifier = Modifier.wrapContentWidth()) {
                            Text(
                                text = "Rexth",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = "Dịch video Trung → Việt",
                                color = StudioCyan,
                                fontSize = 9.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                },
                actions = {
                    if (cloudSyncViewModel != null) {
                        IconButton(
                            onClick = {
                                cloudSyncViewModel.clearMessages()
                                showCloudSyncDialog = true
                            },
                            modifier = Modifier.testTag("cloud_sync_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudSync,
                                contentDescription = "Đồng bộ đám mây",
                                tint = StudioCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Hiển thị 2 nút 'Dịch Phụ Đề' và 'Xuất video' CHỈ KHI đã nạp/chọn video thành công
                    // Nếu CHƯA có video (trạng thái mặc định khi vừa mở app hoặc sau khi xóa video): Ẩn hoàn toàn (visibility = GONE)
                    val hasVideo = state.hasVideoLoaded && state.activeProject != null

                    if (hasVideo) {
                        // Primary Stage 2 Action Button: Scan 1fps frames + Chinese Speech
                        Button(
                            onClick = {
                                if (state.activeProject == null) {
                                    viewModel.showNotice("Vui lòng chọn hoặc nạp video trước khi quét chữ!")
                                } else {
                                    viewModel.runStage2Extraction()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StudioPurple,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(32.dp)
                                .padding(end = 3.dp)
                                .testTag("top_run_pipeline_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("Quét chữ AI", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }

                        // SINGLE UNIFIED EXPORT BUTTON AT TOP-RIGHT CORNER (Module 4 Requirement)
                        Button(
                            onClick = {
                                if (state.activeProject == null) {
                                    viewModel.showNotice("Vui lòng chọn hoặc nạp video trước khi xuất video!")
                                } else {
                                    viewModel.startExportAndCleanup()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StudioGreen,
                                contentColor = StudioBgDark
                            ),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier
                                .height(32.dp)
                                .padding(end = 4.dp)
                                .testTag("top_single_export_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.FileDownload,
                                contentDescription = "Xuất video",
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("Xuất video", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = StudioBgDark
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Hiển thị Banner cảnh báo pin yếu để ngăn chặn lỗi khi render video dài
            if (!state.isBatteryBannerDismissed && state.batteryInfo.isLowBattery) {
                LowBatteryWarningBanner(
                    batteryInfo = state.batteryInfo,
                    onDismiss = { viewModel.dismissBatteryBanner() }
                )
            }

            val project = state.activeProject

            if (project != null) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Project indicator banner with quick change/add action
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showSamplePicker = true },
                            shape = RoundedCornerShape(12.dp),
                            color = StudioSurfaceCard,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                StudioGreen.copy(alpha = 0.5f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Movie,
                                        contentDescription = null,
                                        tint = StudioGreen,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column {
                                        Text(
                                            text = project.title,
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = "Video của bạn • Đã nạp thành công",
                                            color = StudioGreen,
                                            fontSize = 11.sp
                                        )
                                    }
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Button(
                                        onClick = {
                                            try {
                                                getContentVideoLauncher.launch("video/*")
                                            } catch (e: Exception) {
                                                pickVisualMediaLauncher.launch(
                                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                                )
                                            }
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = StudioCyan,
                                            contentColor = StudioBgDark
                                        ),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text("Thêm video", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }

                                    OutlinedButton(
                                        onClick = { showSamplePicker = true },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                        border = androidx.compose.foundation.BorderStroke(0.8.dp, StudioBorder),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Text("Đổi video", fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }

                    // 1. Centerpiece Video Player with live mask bar & crisp subtitle overlay
                    item {
                        VideoPlayerWithOverlay(
                            project = project,
                            segments = state.segments,
                            currentTimeMs = state.currentPlaybackTimeMs,
                            isPlaying = state.isPlaying,
                            isSpeakingDubbing = state.isSpeakingPreview,
                            onPlayPauseToggle = { viewModel.togglePlayPause() },
                            onSeek = { viewModel.seekTo(it) },
                            onMaskYChange = { newY ->
                                viewModel.updateMaskConfig(project.maskConfig.copy(yPercent = newY))
                            }
                        )
                    }

                    // 2. Navigation Tabs (Khoanh vùng, Bảng gốc, Duyệt dịch, Lồng tiếng AI, Xuất bản)
                    item {
                        val tabs = listOf(
                            Triple("Khoanh vùng", Icons.Default.Layers, 0),
                            Triple("Bảng gốc (${state.segments.size})", Icons.Default.TableChart, 1),
                            Triple("Duyệt dịch", Icons.Default.Translate, 2),
                            Triple("Lồng tiếng AI", Icons.Default.RecordVoiceOver, 3),
                            Triple("Xuất bản", Icons.Default.Movie, 4)
                        )

                        ScrollableTabRow(
                            selectedTabIndex = state.selectedTab,
                            containerColor = StudioBgDark,
                            contentColor = StudioCyan,
                            edgePadding = 0.dp,
                            indicator = { tabPositions ->
                                if (state.selectedTab < tabPositions.size) {
                                    TabRowDefaults.SecondaryIndicator(
                                        Modifier.tabIndicatorOffset(tabPositions[state.selectedTab]),
                                        color = StudioCyan
                                    )
                                }
                            },
                            divider = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(StudioBorder)
                                )
                            }
                        ) {
                            tabs.forEach { (title, icon, index) ->
                                val isSelected = state.selectedTab == index
                                Tab(
                                    selected = isSelected,
                                    onClick = { viewModel.selectTab(index) },
                                    modifier = Modifier.testTag("tab_$index"),
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = if (isSelected) StudioCyan else Color.White.copy(alpha = 0.5f)
                                            )
                                            Text(
                                                text = title,
                                                color = if (isSelected) StudioCyan else Color.White.copy(alpha = 0.6f),
                                                fontSize = 12.sp,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }

                    // 3. Active Tab Content
                    item {
                        when (state.selectedTab) {
                            0 -> {
                                // Tab 0: Stage 2 ROI Frame Selector + Mask Controls
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SubtitleRoiFrameSelectorCard(
                                        project = project,
                                        roi = project.subtitleRoi,
                                        isProcessing = state.isProcessing,
                                        onRoiChange = { viewModel.updateSubtitleRoi(it) },
                                        onStartExtraction = { viewModel.runStage2Extraction() }
                                    )
                                    MaskControlsCard(
                                        project = project,
                                        onMaskConfigChange = { viewModel.updateMaskConfig(it) },
                                        onSubtitleConfigChange = { viewModel.updateSubtitleConfig(it) }
                                    )
                                }
                            }
                            1 -> {
                                // Tab 1: Bảng kết quả Giai đoạn 2 (Mốc thời gian | Loại chữ | Chữ gốc)
                                Stage2ExtractionTableCard(
                                    segments = state.segments,
                                    currentTimeMs = state.currentPlaybackTimeMs,
                                    onSeekTo = { timeMs -> viewModel.seekTo(timeMs) },
                                    onUpdateOriginalText = { id, zh -> viewModel.updateSegmentChineseText(id, zh) },
                                    onCycleTextType = { id, newType -> viewModel.updateSegmentTextType(id, newType) },
                                    onDeleteSegment = { seg -> viewModel.deleteSegment(seg) },
                                    onRescanClick = { viewModel.runStage2Extraction() },
                                    onOpenRoiSelectorTab = { viewModel.selectTab(0) },
                                    onStartStage3Translation = { viewModel.runStage3TranslationAndPrepareReview() }
                                )
                            }
                            2 -> {
                                // Tab 2: Giai đoạn 3 - Màn hình Duyệt dịch (Thuật ngữ, Làm mềm, Rút gọn, Số liệu, Duyệt)
                                Stage3ReviewCard(
                                    segments = state.segments,
                                    glossary = state.stage3Glossary,
                                    currentTimeMs = state.currentPlaybackTimeMs,
                                    onRunStage3Translation = { viewModel.runStage3TranslationAndPrepareReview() },
                                    onGoToStage2Table = { viewModel.selectTab(1) },
                                    onSeekTo = { timeMs -> viewModel.seekTo(timeMs) },
                                    onUpdateVietnameseText = { id, vi -> viewModel.updateSegmentText(id, vi) },
                                    onAutoWrapTwoLines = { id -> viewModel.autoWrapSegmentToTwoLines(id) },
                                    onToggleRowApproval = { id -> viewModel.toggleSegmentApproval(id) },
                                    onApproveAllRows = { viewModel.confirmAndApproveAllSubtitles() },
                                    onProceedToVoiceStep = { viewModel.confirmAndApproveAllSubtitles() },
                                    onAddGlossaryEntry = { orig, vi, cat ->
                                        viewModel.addOrUpdateGlossaryEntry(orig, vi, cat)
                                    },
                                    onRemoveGlossaryEntry = { orig -> viewModel.removeGlossaryEntry(orig) }
                                )
                            }
                            3 -> {
                                // Tab 3: Giai đoạn 4 - Tạo giọng đọc tiếng Việt bằng ElevenLabs (Mẫu -> Khóa giọng -> Chia đoạn 10-20s)
                                val nonBlankCount = remember(state.segments) {
                                    state.segments.count { it.vietnameseText.isNotBlank() }
                                }
                                val approvedCount = remember(state.segments) {
                                    state.segments.count { it.isApproved && it.vietnameseText.isNotBlank() }
                                }
                                val fullyApproved = state.isSubtitlesConfirmed && nonBlankCount > 0 && approvedCount == nonBlankCount
                                val hasElevenLabsKey = remember { ElevenLabsTtsEngine.resolveApiKey() != null }
                                Stage4ElevenLabsVoiceCard(
                                    isSubtitlesConfirmed = fullyApproved,
                                    isApiKeyConfigured = hasElevenLabsKey,
                                    preferences = state.voicePreferences,
                                    samples = state.voiceSamples,
                                    selectedSampleVoiceId = state.selectedSampleVoiceId,
                                    isGeneratingSamples = state.isGeneratingVoiceSamples,
                                    sampleStatusMessage = state.voiceSampleStatusMessage,
                                    lockedVoiceSpec = state.lockedVoiceSpec,
                                    chunks = state.voiceChunks,
                                    isGeneratingChunks = state.isDubbingGenerating,
                                    chunkGenerationProgress = state.dubbingGenerationProgress,
                                    chunkGenerationStatus = state.dubbingStatusMessage,
                                    playingAudioTag = state.playingAudioTag,
                                    onGoToStage3Review = { viewModel.selectTab(2) },
                                    onPreferencesChange = { viewModel.updateElevenLabsVoicePreferences(it) },
                                    onGenerateSamples = { viewModel.generateThreeElevenLabsSamples() },
                                    onSelectSample = { viewModel.selectElevenLabsVoiceSample(it) },
                                    onPlayOrStopAudio = { tag, path -> viewModel.playOrStopStage4Audio(tag, path) },
                                    onLockSelectedVoice = { viewModel.lockSelectedVoiceAndPlanChunks() },
                                    onUnlockVoice = { viewModel.unlockElevenLabsVoice() },
                                    onGenerateAllChunks = { viewModel.generateAllStage4VoiceChunks() },
                                    onRegenerateChunk = { chunkIdx -> viewModel.regenerateSingleStage4Chunk(chunkIdx) }
                                )
                            }
                            4 -> {
                                // Tab 4: Giai đoạn 5 - Ghép MP4 dọc 1080x1920 & Xuất tải về
                                ExportStudioCard(
                                    project = project,
                                    segments = state.segments,
                                    lastExportedVideo = state.lastExportedVideo,
                                    lastExportedSrt = state.lastExportedSrt,
                                    lastExportedTxt = state.lastExportedTxt,
                                    isRenderingFFmpeg = state.isRenderingFFmpeg,
                                    ffmpegRenderProgress = state.ffmpegRenderProgress,
                                    ffmpegStatusMessage = state.ffmpegStatusMessage,
                                    lastDownloadedFileName = state.lastDownloadedFileName,
                                    ffmpegOptions = state.ffmpegOptions,
                                    onUpdateFFmpegOptions = { viewModel.updateFFmpegOptions(it) },
                                    onTriggerFFmpegRender = { viewModel.startFFmpegRendering(it) },
                                    onDownloadFile = { file, mime -> viewModel.downloadFileToDevice(file, mime) },
                                    onOpenFile = { file, mime -> viewModel.openExportedFile(file, mime) },
                                    onRunFullPipeline = { viewModel.runFullPipeline() },
                                    onExportSrt = { viewModel.exportSrtOnly() },
                                    onExportTranscript = { viewModel.exportTranscriptOnly() },
                                    batteryInfo = state.batteryInfo,
                                    isSubtitlesConfirmed = state.isSubtitlesConfirmed,
                                    lockedVoiceSpec = state.lockedVoiceSpec,
                                    voiceChunks = state.voiceChunks,
                                    onGoToStep = { tabIdx -> viewModel.selectTab(tabIdx) }
                                )
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            } else {
                // Trạng thái ban đầu (Initial State): Màn hình chờ yêu cầu thêm video (Ảnh 1)
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .padding(16.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
                        border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = StudioCyan.copy(alpha = 0.18f),
                                modifier = Modifier.size(68.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Movie,
                                        contentDescription = null,
                                        tint = StudioCyan,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                            }

                            Text(
                                text = "Rexth",
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                text = "Dịch video tiếng Trung sang tiếng Việt nhanh gọn. Chọn tệp video MP4 từ điện thoại của bạn để bắt đầu.",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 13.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                lineHeight = 19.sp
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Button(
                                onClick = {
                                    try {
                                        getContentVideoLauncher.launch("video/mp4")
                                    } catch (e: Exception) {
                                        pickVisualMediaLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                        )
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StudioCyan,
                                    contentColor = StudioBgDark
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("welcome_upload_mp4_button")
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Tải lên video MP4", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }

                            OutlinedButton(
                                onClick = { showSamplePicker = true },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = Color.White
                                ),
                                border = androidx.compose.foundation.BorderStroke(1.dp, StudioBorder),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("welcome_add_video_button")
                            ) {
                                Icon(Icons.Default.VideoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Video đã lưu hoặc nhập link", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }

                            // Nút "💬 Liên hệ ADMIN": Mở trực tiếp trang Facebook (ưu tiên ứng dụng Facebook, fallback trình duyệt)
                            OutlinedButton(
                                onClick = {
                                    val fbUrl = "https://www.facebook.com/share/19o6cDY1cf/"
                                    try {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(fbUrl)).apply {
                                            setPackage("com.facebook.katana")
                                        }
                                        context.startActivity(intent)
                                    } catch (e: Exception) {
                                        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(fbUrl))
                                        context.startActivity(webIntent)
                                    }
                                },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                                    contentColor = androidx.compose.ui.graphics.Color(0xFF00E5FF)
                                ),
                                border = androidx.compose.foundation.BorderStroke(1.5.dp, androidx.compose.ui.graphics.Color(0xFF00E5FF)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("welcome_contact_admin_button")
                            ) {
                                Text(
                                    text = "💬 Liên hệ ADMIN",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = androidx.compose.ui.graphics.Color(0xFF00E5FF)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Module 1 & Global: Error Alert Dialog (Displays popup when translation or any process fails)
    if (state.errorAlertMessage != null) {
        AlertDialog(
            onDismissRequest = { viewModel.clearErrorAlert() },
            title = {
                Text(
                    text = state.errorAlertTitle ?: "Thông báo lỗi",
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    fontSize = 16.sp
                )
            },
            text = {
                Text(
                    text = state.errorAlertMessage ?: "",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.clearErrorAlert() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudioCyan,
                        contentColor = StudioBgDark
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Đóng", fontWeight = FontWeight.Bold)
                }
            },
            containerColor = StudioSurfaceCard,
            shape = RoundedCornerShape(16.dp)
        )
    }

    // Module 4: Export Success & Auto-Cleanup Confirmation Dialog
    if (state.exportSuccessMessage != null) {
        AlertDialog(
            onDismissRequest = { viewModel.clearExportSuccess() },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StudioGreen, modifier = Modifier.size(22.dp))
                    Text("Xuất video thành công!", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = state.exportSuccessMessage ?: "",
                        color = Color.White.copy(alpha = 0.95f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 19.sp
                    )
                    Text(
                        text = "Video hoàn chỉnh đã được lưu vào Bộ sưu tập và thư mục Download/Rexth của máy. Toàn bộ phụ đề hiện tại và bộ nhớ đệm đã được tự động dọn sạch cho lần làm việc mới.",
                        color = StudioCyan,
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.clearExportSuccess() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudioGreen,
                        contentColor = StudioBgDark
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("OK, tiếp tục", fontWeight = FontWeight.Bold)
                }
            },
            containerColor = StudioSurfaceCard,
            shape = RoundedCornerShape(16.dp)
        )
    }

    // Processing Progress Modal (Real-time 4 stages + logs)
    if (state.isProcessing) {
        ProcessingProgressDialog(
            currentStage = state.processingStage,
            stageTitle = state.processingStageTitle,
            progress = state.processingProgress,
            logs = state.processingLogs,
            onDismiss = { viewModel.dismissProcessingDialog() },
            onCancel = { viewModel.cancelProcessing() },
            title = state.processingTitle,
            subtitle = state.processingSubtitle,
            step1Label = state.processingStep1Label,
            step2Label = state.processingStep2Label,
            batteryInfo = state.batteryInfo
        )
    }

    // Sample & custom video chooser modal
    if (showSamplePicker) {
        SampleVideoPickerSheet(
            activeProjectId = state.activeProject?.id,
            allProjects = state.allProjects,
            onSelectProject = { viewModel.loadProject(it) },
            onPickCustomVideo = {
                try {
                    getContentVideoLauncher.launch("video/*")
                } catch (e: Exception) {
                    pickVisualMediaLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                    )
                }
            },
            onImportUrl = { url, title -> viewModel.importVideoFromUrl(url, title, context) },
            onDeleteProject = { viewModel.deleteProject(it) },
            onDismiss = { showSamplePicker = false }
        )
    }

    // Tự động đóng Modal chọn video nếu danh sách dự án rỗng và không có video đang nạp (Lỗi 5)
    LaunchedEffect(state.allProjects.size, state.activeProject) {
        if (state.allProjects.isEmpty() && state.activeProject == null) {
            showSamplePicker = false
        }
    }

    // Modal Hộp thoại Cảnh báo Pin yếu trước khi bắt đầu Render Video (Bảo vệ render video dài)
    if (state.showLowBatteryExportWarningDialog) {
        LowBatteryExportWarningDialog(
            batteryInfo = state.batteryInfo,
            onConfirmExport = { viewModel.confirmExportDespiteLowBattery() },
            onDismiss = { viewModel.dismissLowBatteryDialog() }
        )
    }

    // Modal Overlay Khóa tương tác toàn màn hình & Giữ sáng màn hình khi Lồng tiếng AI (Lỗi 1)
    if (state.isDubbingGenerating) {
        VoiceDubbingOverlayDialog(
            progress = state.dubbingGenerationProgress,
            statusMessage = state.dubbingStatusMessage,
            onStopDubbing = { viewModel.stopAiVoiceDubbing() },
            batteryInfo = state.batteryInfo,
            dubbingProgressInt = state.dubbingProgressInt
        )
    }

    // Modal Overlay Khóa tương tác toàn màn hình & Giữ sáng màn hình khi Render Video
    if (state.isRenderingFFmpeg) {
        FFmpegRenderOverlayDialog(
            progress = state.ffmpegRenderProgress,
            statusMessage = state.ffmpegStatusMessage,
            onCancel = { viewModel.cancelFFmpegRendering() },
            batteryInfo = state.batteryInfo
        )
    }

    if (showCloudSyncDialog && cloudSyncViewModel != null) {
        val cloudProjectsState by cloudSyncViewModel.projectsState.collectAsStateWithLifecycle()
        val cloudActionState by cloudSyncViewModel.actionState.collectAsStateWithLifecycle()
        CloudSyncDialog(
            userDisplayName = userDisplayName,
            userEmail = userEmail,
            activeProject = state.activeProject,
            segmentCount = state.segments.size,
            projectsState = cloudProjectsState,
            actionState = cloudActionState,
            onSyncCurrentProject = {
                val proj = state.activeProject
                if (proj != null) {
                    cloudSyncViewModel.syncProject(proj, state.segments)
                }
            },
            onRestoreCloudProject = { cloudProj ->
                cloudSyncViewModel.loadCloudSegments(cloudProj) { loadedProj, loadedSegs ->
                    viewModel.restoreFromCloudProject(loadedProj, loadedSegs)
                    showCloudSyncDialog = false
                }
            },
            onDeleteCloudProject = { cloudProj ->
                cloudSyncViewModel.deleteCloudProject(cloudProj)
            },
            onSignOut = {
                showCloudSyncDialog = false
                onSignOut?.invoke()
            },
            onDismiss = { showCloudSyncDialog = false }
        )
    }
}

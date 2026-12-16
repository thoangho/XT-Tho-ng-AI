package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsVoicePreferences
import com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsVoiceSample
import com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec
import com.aistudio.dubstudio.vmqxrt.tts.VoiceAgeOption
import com.aistudio.dubstudio.vmqxrt.tts.VoiceChunkStatus
import com.aistudio.dubstudio.vmqxrt.tts.VoiceEmotionOption
import com.aistudio.dubstudio.vmqxrt.tts.VoiceGenderOption
import com.aistudio.dubstudio.vmqxrt.tts.VoiceScriptChunk
import com.aistudio.dubstudio.vmqxrt.tts.VoiceSpeedOption
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBgDark
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioGreen
import com.example.ui.theme.StudioPurple
import com.example.ui.theme.StudioPurpleLight
import com.example.ui.theme.StudioRed
import com.example.ui.theme.StudioSurfaceCard

/**
 * Màn hình Giai đoạn 4 (Rexth): Tạo giọng đọc tiếng Việt bằng ElevenLabs.
 * 1. Hỏi: Nam/Nữ, Tuổi, Tốc độ, Cảm xúc.
 * 2. Tạo 3 mẫu 15–20 giây để nghe thử.
 * 3. Chọn xong -> KHÓA giọng & thiết lập, dùng xuyên suốt mọi đoạn.
 * 4. Chia lời đọc thành từng đoạn 10–20 giây đánh số, tạo từng đoạn, nghe lại & tạo lại riêng đoạn chưa ưng.
 */
@Composable
fun Stage4ElevenLabsVoiceCard(
    isSubtitlesConfirmed: Boolean,
    isApiKeyConfigured: Boolean,
    preferences: ElevenLabsVoicePreferences,
    samples: List<ElevenLabsVoiceSample>,
    selectedSampleVoiceId: String,
    isGeneratingSamples: Boolean,
    sampleStatusMessage: String,
    lockedVoiceSpec: LockedVoiceSpec,
    chunks: List<VoiceScriptChunk>,
    isGeneratingChunks: Boolean,
    chunkGenerationProgress: Float,
    chunkGenerationStatus: String,
    playingAudioTag: String?,
    onGoToStage3Review: () -> Unit,
    onPreferencesChange: (ElevenLabsVoicePreferences) -> Unit,
    onGenerateSamples: () -> Unit,
    onSelectSample: (String) -> Unit,
    onPlayOrStopAudio: (tag: String, filePath: String) -> Unit,
    onLockSelectedVoice: () -> Unit,
    onUnlockVoice: () -> Unit,
    onGenerateAllChunks: () -> Unit,
    onRegenerateChunk: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val isLocked = lockedVoiceSpec.isLocked && lockedVoiceSpec.voiceId.isNotBlank()
    val readyCount = chunks.count { it.status == VoiceChunkStatus.READY && !it.audioFilePath.isNullOrBlank() }
    val failedCount = chunks.count { it.status == VoiceChunkStatus.FAILED }
    val isAllChunksReady = isLocked && chunks.isNotEmpty() && readyCount == chunks.size && failedCount == 0

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("stage4_voice_container"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Gate notice if Stage 3 is not yet approved
        if (!isSubtitlesConfirmed) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = StudioAmber.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, StudioAmber.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("stage4_stage3_gate_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = StudioAmber, modifier = Modifier.size(18.dp))
                        Text(
                            text = "Bạn cần duyệt đủ bảng dịch ở Bước 3 trước khi tạo giọng đọc ElevenLabs.",
                            color = StudioAmber,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onGoToStage3Review,
                        colors = ButtonDefaults.buttonColors(containerColor = StudioAmber, contentColor = StudioBgDark),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .testTag("stage4_back_to_stage3_button")
                    ) {
                        Text("Duyệt dịch", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Secret warning if ELEVENLABS_API_KEY is missing
        if (!isApiKeyConfigured) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = StudioRed.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, StudioRed.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = StudioRed, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Chưa có khóa ELEVENLABS_API_KEY trong mục Secrets của AI Studio. Hãy thêm khóa vào Secrets để tạo giọng thật.",
                        color = Color(0xFFFFCDD2),
                        fontSize = 11.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        // Card 1: Hỏi thông số + Tạo 3 mẫu + Khóa giọng
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
            border = BorderStroke(1.dp, if (isLocked) StudioGreen.copy(alpha = 0.65f) else StudioBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isLocked) Icons.Default.Lock else Icons.Default.RecordVoiceOver,
                            contentDescription = null,
                            tint = if (isLocked) StudioGreen else StudioCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Giọng đọc ElevenLabs Tiếng Việt",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (isLocked) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = StudioGreen.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = "ĐÃ KHÓA",
                                color = StudioGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                if (isLocked) {
                    // Locked Banner + Unlock button
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = StudioGreen.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, StudioGreen.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stage4_locked_banner")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "🔒 Đã khóa giọng: ${lockedVoiceSpec.voiceName}",
                                color = StudioGreen,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${lockedVoiceSpec.preferences.gender.label} • ${lockedVoiceSpec.preferences.age.label} • Tốc độ ${lockedVoiceSpec.preferences.speed.label} • ${lockedVoiceSpec.preferences.emotion.label}",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 11.sp
                            )
                            OutlinedButton(
                                onClick = onUnlockVoice,
                                enabled = !isGeneratingChunks,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(0.8.dp, StudioBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("stage4_unlock_voice_button")
                            ) {
                                Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Mở khóa để chọn giọng khác", fontSize = 11.sp)
                            }
                        }
                    }
                } else {
                    // Bước 1: Hỏi Nam/Nữ, Tuổi, Tốc độ, Cảm xúc
                    Text(
                        text = "1. Chọn kiểu giọng bạn muốn:",
                        color = StudioCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )

                    PreferenceOptionGroup(
                        title = "Giới tính",
                        options = VoiceGenderOption.entries,
                        selected = preferences.gender,
                        labelOf = { it.label },
                        tagPrefix = "stage4_gender_",
                        enabled = !isGeneratingSamples,
                        onSelect = { onPreferencesChange(preferences.copy(gender = it)) }
                    )

                    PreferenceOptionGroup(
                        title = "Độ tuổi",
                        options = VoiceAgeOption.entries,
                        selected = preferences.age,
                        labelOf = { it.label },
                        tagPrefix = "stage4_age_",
                        enabled = !isGeneratingSamples,
                        onSelect = { onPreferencesChange(preferences.copy(age = it)) }
                    )

                    PreferenceOptionGroup(
                        title = "Tốc độ đọc",
                        options = VoiceSpeedOption.entries,
                        selected = preferences.speed,
                        labelOf = { it.label },
                        tagPrefix = "stage4_speed_",
                        enabled = !isGeneratingSamples,
                        onSelect = { onPreferencesChange(preferences.copy(speed = it)) }
                    )

                    PreferenceOptionGroup(
                        title = "Cảm xúc",
                        options = VoiceEmotionOption.entries,
                        selected = preferences.emotion,
                        labelOf = { it.label },
                        tagPrefix = "stage4_emotion_",
                        enabled = !isGeneratingSamples,
                        onSelect = { onPreferencesChange(preferences.copy(emotion = it)) }
                    )

                    HorizontalDivider(color = StudioBorder.copy(alpha = 0.5f), thickness = 0.7.dp)

                    // Bước 2: Tạo 3 mẫu 15-20s
                    Text(
                        text = "2. Tạo 3 mẫu nghe thử (15–20 giây):",
                        color = StudioCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Button(
                        onClick = onGenerateSamples,
                        enabled = isSubtitlesConfirmed && !isGeneratingSamples,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioPurple,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("stage4_generate_samples_button")
                    ) {
                        if (isGeneratingSamples) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Đang tạo 3 mẫu ElevenLabs...", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Tạo 3 mẫu giọng (15–20 giây)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (sampleStatusMessage.isNotBlank()) {
                        Text(
                            text = sampleStatusMessage,
                            color = if (sampleStatusMessage.startsWith("❌")) StudioRed else StudioCyan,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                    }

                    if (samples.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            samples.forEach { sample ->
                                val isSelected = sample.voiceId == selectedSampleVoiceId
                                val tag = "sample_${sample.sampleNumber}"
                                val isPlaying = playingAudioTag == tag
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSelected) Color(0xFF1A2842) else Color(0xFF0C1220),
                                    border = BorderStroke(
                                        width = if (isSelected) 1.4.dp else 0.8.dp,
                                        color = if (isSelected) StudioCyan else StudioBorder
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectSample(sample.voiceId) }
                                        .testTag("stage4_sample_${sample.sampleNumber}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Mẫu ${sample.sampleNumber}: ${sample.voiceName}",
                                                color = if (isSelected) StudioCyan else Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = buildString {
                                                    append(sample.voiceDescriptor)
                                                    if (sample.durationMs > 0L) {
                                                        append(" • ${String.format("%.1f", sample.durationMs / 1000f)}s")
                                                    }
                                                },
                                                color = Color.White.copy(alpha = 0.7f),
                                                fontSize = 11.sp
                                            )
                                        }
                                        Button(
                                            onClick = { onPlayOrStopAudio(tag, sample.audioFilePath) },
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (isPlaying) StudioRed else StudioCyan.copy(alpha = 0.22f),
                                                contentColor = if (isPlaying) Color.White else StudioCyan
                                            ),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .heightIn(min = 40.dp)
                                                .testTag("stage4_play_sample_${sample.sampleNumber}")
                                        ) {
                                            Icon(
                                                imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(if (isPlaying) "Dừng" else "Nghe thử", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }

                        // Bước 3: Khóa giọng
                        Button(
                            onClick = onLockSelectedVoice,
                            enabled = selectedSampleVoiceId.isNotBlank(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StudioGreen,
                                contentColor = StudioBgDark
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("stage4_lock_voice_button")
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Chọn & KHÓA giọng này cho toàn video", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Card 2: Bước 4 - Chia đoạn 10-20s, tạo từng đoạn, nghe lại & tạo lại từng đoạn
        if (isLocked) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("stage4_chunks_section"),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
                border = BorderStroke(1.dp, StudioBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Tạo giọng từng đoạn 10–20 giây (${chunks.size} đoạn)",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Đã tạo: $readyCount/${chunks.size} • Lỗi: $failedCount",
                                color = if (failedCount > 0) StudioRed else StudioCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Button(
                        onClick = onGenerateAllChunks,
                        enabled = !isGeneratingChunks && chunks.isNotEmpty(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioCyan,
                            contentColor = StudioBgDark
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("stage4_generate_chunks_button")
                    ) {
                        Icon(Icons.Default.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isGeneratingChunks) {
                                "Đang tạo từng đoạn..."
                            } else if (readyCount == 0) {
                                "Tạo âm thanh ${chunks.size} đoạn"
                            } else {
                                "Tạo các đoạn còn thiếu ($readyCount/${chunks.size})"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (isGeneratingChunks || chunkGenerationStatus.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (isGeneratingChunks) {
                                LinearProgressIndicator(
                                    progress = { chunkGenerationProgress.coerceIn(0f, 1f) },
                                    color = StudioCyan,
                                    trackColor = Color(0xFF1E293B),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
                            }
                            if (chunkGenerationStatus.isNotBlank()) {
                                Text(
                                    text = chunkGenerationStatus,
                                    color = if (isAllChunksReady) StudioGreen else Color.White.copy(alpha = 0.85f),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    if (isAllChunksReady) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = StudioGreen.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, StudioGreen.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("stage4_completion_banner")
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StudioGreen, modifier = Modifier.size(20.dp))
                                Text(
                                    text = "Đủ ${chunks.size}/${chunks.size} đoạn âm thanh cùng giọng ${lockedVoiceSpec.voiceName}, không đoạn nào lỗi!",
                                    color = StudioGreen,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // Numbered chunk rows
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        chunks.forEach { chunk ->
                            val tag = "chunk_${chunk.chunkIndex}"
                            val isPlaying = playingAudioTag == tag
                            val statusColor = when (chunk.status) {
                                VoiceChunkStatus.READY -> StudioGreen
                                VoiceChunkStatus.FAILED -> StudioRed
                                VoiceChunkStatus.GENERATING -> StudioCyan
                                VoiceChunkStatus.PENDING -> StudioAmber
                            }
                            val statusLabel = when (chunk.status) {
                                VoiceChunkStatus.READY -> {
                                    if (chunk.actualAudioDurationMs > 0L) {
                                        "Xong (${String.format("%.1f", chunk.actualAudioDurationMs / 1000f)}s)"
                                    } else {
                                        "Xong"
                                    }
                                }
                                VoiceChunkStatus.FAILED -> "Lỗi"
                                VoiceChunkStatus.GENERATING -> "Đang tạo..."
                                VoiceChunkStatus.PENDING -> "Chờ tạo"
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF0C1220))
                                    .border(1.dp, statusColor.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                                    .padding(10.dp)
                                    .testTag("stage4_chunk_${chunk.chunkIndex}"),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Đoạn #${chunk.chunkIndex} • ${chunk.timeRangeFormatted} (~${(chunk.targetDurationMs / 1000L).coerceAtLeast(1L)}s)",
                                        color = StudioCyan,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = statusColor.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = statusLabel,
                                            color = statusColor,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }

                                Text(
                                    text = chunk.scriptText,
                                    color = Color.White.copy(alpha = 0.9f),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )

                                if (chunk.status == VoiceChunkStatus.FAILED && !chunk.errorMessage.isNullOrBlank()) {
                                    Text(
                                        text = "⚠️ ${chunk.errorMessage}",
                                        color = Color(0xFFFFCDD2),
                                        fontSize = 11.sp
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            chunk.audioFilePath?.let { path ->
                                                onPlayOrStopAudio(tag, path)
                                            }
                                        },
                                        enabled = chunk.status == VoiceChunkStatus.READY && !chunk.audioFilePath.isNullOrBlank(),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (isPlaying) StudioRed else StudioCyan.copy(alpha = 0.22f),
                                            contentColor = if (isPlaying) Color.White else StudioCyan,
                                            disabledContainerColor = StudioBorder.copy(alpha = 0.35f),
                                            disabledContentColor = Color.White.copy(alpha = 0.45f)
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 42.dp)
                                            .testTag("stage4_play_chunk_${chunk.chunkIndex}")
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (isPlaying) "Dừng" else "Nghe lại", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }

                                    OutlinedButton(
                                        onClick = { onRegenerateChunk(chunk.chunkIndex) },
                                        enabled = !isGeneratingChunks && chunk.status != VoiceChunkStatus.GENERATING,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(0.9.dp, StudioPurpleLight.copy(alpha = 0.8f)),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioPurpleLight),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 42.dp)
                                            .testTag("stage4_regen_chunk_${chunk.chunkIndex}")
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Tạo lại đoạn này", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> PreferenceOptionGroup(
    title: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    tagPrefix: String,
    enabled: Boolean,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            color = Color.White.copy(alpha = 0.8f),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEach { opt ->
                val isSelected = opt == selected
                FilterChip(
                    selected = isSelected,
                    onClick = { if (enabled) onSelect(opt) },
                    enabled = enabled,
                    label = { Text(labelOf(opt), fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = StudioCyan,
                        selectedLabelColor = StudioBgDark
                    ),
                    modifier = Modifier.testTag("$tagPrefix${(opt as Enum<*>).name}")
                )
            }
        }
    }
}

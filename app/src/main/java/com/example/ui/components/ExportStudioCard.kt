package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec
import com.aistudio.dubstudio.vmqxrt.tts.VoiceScriptChunk
import com.aistudio.dubstudio.vmqxrt.video.Stage5ExportHelper
import com.example.data.model.VideoProject
import com.example.data.video.FFmpegOptions
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBgDark
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioGreen
import com.example.ui.theme.StudioPurple
import com.example.ui.theme.StudioPurpleLight
import com.example.ui.theme.StudioSurfaceCard
import com.example.ui.theme.StudioSurfaceCardHover
import java.io.File

@Composable
fun ExportStudioCard(
    project: VideoProject,
    segments: List<SubtitleSegment>,
    lastExportedVideo: File?,
    lastExportedSrt: File?,
    lastExportedTxt: File?,
    isRenderingFFmpeg: Boolean,
    ffmpegRenderProgress: Float,
    ffmpegStatusMessage: String,
    lastDownloadedFileName: String?,
    ffmpegOptions: FFmpegOptions,
    onUpdateFFmpegOptions: (FFmpegOptions) -> Unit,
    onTriggerFFmpegRender: (FFmpegOptions) -> Unit,
    onDownloadFile: (File, String) -> Unit,
    onOpenFile: (File, String) -> Unit,
    onRunFullPipeline: () -> Unit,
    onExportSrt: () -> Unit,
    onExportTranscript: () -> Unit,
    batteryInfo: com.example.util.BatteryInfo = com.example.util.BatteryInfo(),
    isSubtitlesConfirmed: Boolean = true,
    lockedVoiceSpec: LockedVoiceSpec = LockedVoiceSpec(),
    voiceChunks: List<VoiceScriptChunk> = emptyList(),
    verifyAudioFilesOnDisk: Boolean = true,
    onGoToStep: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val readinessReport = remember(
        project,
        segments,
        isSubtitlesConfirmed,
        lockedVoiceSpec,
        voiceChunks,
        verifyAudioFilesOnDisk
    ) {
        Stage5ExportHelper.evaluateReadiness(
            project = project,
            segments = segments,
            isSubtitlesConfirmed = isSubtitlesConfirmed,
            lockedVoiceSpec = lockedVoiceSpec,
            voiceChunks = voiceChunks,
            verifyAudioFilesOnDisk = verifyAudioFilesOnDisk
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("stage5_export_container"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Checklist tổng hợp đầu vào cho Giai đoạn 5
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("stage5_checklist_card"),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
            border = androidx.compose.foundation.BorderStroke(
                width = 1.dp,
                color = if (readinessReport.isReady) StudioGreen.copy(alpha = 0.55f) else StudioAmber.copy(alpha = 0.55f)
            )
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Kiểm tra trước khi ghép MP4 dọc 1080x1920",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                val roi = project.subtitleRoi.normalized()
                Stage5ChecklistItem(
                    passed = true,
                    label = "Vùng làm mờ chữ gốc: rộng ${roi.widthPercent}%, cao ${roi.heightPercent}% (đã khoanh ở Bước 2)"
                )
                Stage5ChecklistItem(
                    passed = readinessReport.isStage3Approved,
                    label = if (readinessReport.isStage3Approved) {
                        "Phụ đề tiếng Việt: đã duyệt đủ (${segments.count { it.vietnameseText.isNotBlank() }} dòng)"
                    } else {
                        "Phụ đề tiếng Việt: chưa duyệt đủ ở Bước 3"
                    }
                )
                Stage5ChecklistItem(
                    passed = readinessReport.isVoiceLocked && readinessReport.totalChunkCount > 0 && readinessReport.readyChunkCount == readinessReport.totalChunkCount,
                    label = if (readinessReport.isVoiceLocked) {
                        "Giọng ElevenLabs (${readinessReport.lockedVoiceName}): ${readinessReport.readyChunkCount}/${readinessReport.totalChunkCount} đoạn sẵn sàng"
                    } else {
                        "Giọng ElevenLabs: chưa khóa giọng & tạo đoạn ở Bước 4"
                    }
                )
            }
        }

        // 1. DEDICATED FINAL EXPORT BUTTON COMPONENT
        FinalExportButton(
            project = project,
            isRendering = isRenderingFFmpeg,
            renderProgress = ffmpegRenderProgress,
            statusMessage = ffmpegStatusMessage,
            lastExportedVideo = lastExportedVideo,
            lastExportedSrt = lastExportedSrt,
            lastDownloadedFileName = lastDownloadedFileName,
            ffmpegOptions = ffmpegOptions,
            onUpdateFFmpegOptions = onUpdateFFmpegOptions,
            onTriggerFFmpegRender = onTriggerFFmpegRender,
            onDownloadFile = onDownloadFile,
            onOpenFile = onOpenFile,
            batteryInfo = batteryInfo,
            readinessReport = readinessReport,
            onGoToBlockingStep = {
                onGoToStep(if (!readinessReport.isStage3Approved) 2 else 3)
            }
        )

        // Tùy chọn tải phụ đề / kịch bản độc lập (gọn gàng, bảo mật)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Export .SRT Button
            OutlinedButton(
                onClick = onExportSrt,
                modifier = Modifier.weight(1f).testTag("export_srt_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioCyan),
                border = androidx.compose.foundation.BorderStroke(1.dp, StudioCyan.copy(alpha = 0.6f))
            ) {
                Icon(
                    imageVector = Icons.Default.Subtitles,
                    contentDescription = "SRT",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Tải .SRT", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }

            // Export Transcript .TXT Button
            OutlinedButton(
                onClick = onExportTranscript,
                modifier = Modifier.weight(1f).testTag("export_txt_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioPurpleLight),
                border = androidx.compose.foundation.BorderStroke(1.dp, StudioPurpleLight.copy(alpha = 0.6f))
            ) {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = "TXT",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Tải Kịch bản", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun ExportFileItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    fileName: String,
    fileType: String,
    onShare: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = StudioSurfaceCardHover
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = StudioCyan,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = fileName,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Text(
                        text = fileType,
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 10.sp
                    )
                }
            }

            Button(
                onClick = onShare,
                shape = RoundedCornerShape(6.dp),
                colors = ButtonDefaults.buttonColors(containerColor = StudioCyan.copy(alpha = 0.2f), contentColor = StudioCyan),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(imageVector = Icons.Default.Share, contentDescription = "Chia sẻ", modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Gửi / Mở", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

fun shareFile(context: Context, file: File, mimeType: String) {
    try {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            putExtra(Intent.EXTRA_TEXT, "File xuất từ Rexth: ${file.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Chia sẻ ${file.name}"))
    } catch (_: Exception) {
    }
}

@Composable
private fun Stage5ChecklistItem(
    passed: Boolean,
    label: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (passed) Icons.Default.CheckCircle else Icons.Default.Warning,
            contentDescription = null,
            tint = if (passed) StudioGreen else StudioAmber,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            color = if (passed) Color.White.copy(alpha = 0.9f) else StudioAmber,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )
    }
}


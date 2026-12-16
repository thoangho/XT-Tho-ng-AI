package com.aistudio.dubstudio.vmqxrt.video

import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec
import com.aistudio.dubstudio.vmqxrt.tts.Stage4VoiceChunkHelper
import com.aistudio.dubstudio.vmqxrt.tts.VoiceChunkStatus
import com.aistudio.dubstudio.vmqxrt.tts.VoiceScriptChunk
import com.example.data.model.SubtitleRoi
import com.example.data.model.VideoProject
import java.io.File

data class Stage5ExportLayout(
    val canvasWidth: Int = Stage5ExportHelper.EXPORT_WIDTH,
    val canvasHeight: Int = Stage5ExportHelper.EXPORT_HEIGHT,
    val videoLeft: Float,
    val videoTop: Float,
    val videoWidth: Float,
    val videoHeight: Float,
    val roiLeft: Float,
    val roiTop: Float,
    val roiWidth: Float,
    val roiHeight: Float
) {
    val roiRight: Float get() = roiLeft + roiWidth
    val roiBottom: Float get() = roiTop + roiHeight
    val roiCenterX: Float get() = roiLeft + (roiWidth / 2f)
    val roiCenterY: Float get() = roiTop + (roiHeight / 2f)
}

data class Stage5AudioClipTrack(
    val indexNumber: Int,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val label: String,
    val audioFile: File
)

data class Stage5AudioMixWindow(
    val indexNumber: Int,
    val startSample: Int,
    val endSample: Int,
    val activeSpeechSamples: Int,
    val fadeOutSamples: Int
)

data class Stage5ReadinessReport(
    val isReady: Boolean,
    val isStage3Approved: Boolean,
    val isVoiceLocked: Boolean,
    val readyChunkCount: Int,
    val totalChunkCount: Int,
    val lockedVoiceName: String,
    val blockingReasonsVi: List<String>
)

/**
 * Pure Kotlin helper for Giai đoạn 5 (Export 1080x1920 vertical MP4):
 * - Computes aspect-preserving 1080x1920 geometry and exact mapped ROI coordinates.
 * - Plans collision-free, stereo-aligned audio placement & ducking windows from Stage 4 chunks.
 * - Validates Stage 3 + Stage 4 completion before starting export.
 * - Translates technical codec/muxer/IO errors into clear Vietnamese messages.
 */
object Stage5ExportHelper {
    const val EXPORT_WIDTH = 1080
    const val EXPORT_HEIGHT = 1920
    const val DEFAULT_DUCKED_BG_VOLUME = 0.15f
    const val DEFAULT_IDLE_BG_VOLUME = 0.90f

    fun computeVertical1080x1920Layout(
        srcWidth: Int,
        srcHeight: Int,
        roi: SubtitleRoi
    ): Stage5ExportLayout {
        val safeSrcW = srcWidth.coerceAtLeast(1).toFloat()
        val safeSrcH = srcHeight.coerceAtLeast(1).toFloat()
        val targetW = EXPORT_WIDTH.toFloat()
        val targetH = EXPORT_HEIGHT.toFloat()

        val srcRatio = safeSrcW / safeSrcH
        val targetRatio = targetW / targetH

        val scaledW: Float
        val scaledH: Float
        val videoLeft: Float
        val videoTop: Float

        if (srcRatio > targetRatio) {
            // Video ngang hoặc vuông -> giữ nguyên chiều rộng 1080, căn giữa dọc (không bóp méo hình)
            scaledW = targetW
            scaledH = (targetW / srcRatio).coerceAtLeast(1f)
            videoLeft = 0f
            videoTop = (targetH - scaledH) / 2f
        } else {
            // Video dọc 9:16 hoặc hẹp hơn -> giữ nguyên chiều cao 1920, căn giữa ngang
            scaledH = targetH
            scaledW = (targetH * srcRatio).coerceAtLeast(1f)
            videoLeft = (targetW - scaledW) / 2f
            videoTop = 0f
        }

        val normalizedRoi = roi.normalized()
        val roiLeft = (videoLeft + normalizedRoi.left * scaledW).coerceIn(0f, targetW - 24f)
        val roiTop = (videoTop + normalizedRoi.top * scaledH).coerceIn(0f, targetH - 24f)
        val roiRight = (videoLeft + normalizedRoi.right * scaledW).coerceIn(roiLeft + 24f, targetW)
        val roiBottom = (videoTop + normalizedRoi.bottom * scaledH).coerceIn(roiTop + 24f, targetH)

        return Stage5ExportLayout(
            canvasWidth = EXPORT_WIDTH,
            canvasHeight = EXPORT_HEIGHT,
            videoLeft = videoLeft,
            videoTop = videoTop,
            videoWidth = scaledW,
            videoHeight = scaledH,
            roiLeft = roiLeft,
            roiTop = roiTop,
            roiWidth = roiRight - roiLeft,
            roiHeight = roiBottom - roiTop
        )
    }

    fun buildAudioMixWindows(
        tracks: List<Stage5AudioClipTrack>,
        trackSampleCounts: List<Int>,
        sampleRate: Int,
        channels: Int,
        totalSamples: Int
    ): List<Stage5AudioMixWindow> {
        if (tracks.isEmpty() || totalSamples <= 0) return emptyList()
        val safeChannels = channels.coerceAtLeast(1)
        val fadeSamples = ((0.08 * sampleRate) * safeChannels).toInt().let { it - (it % safeChannels) }

        val sorted = tracks.zip(trackSampleCounts).sortedBy { it.first.startTimeMs }
        val windows = mutableListOf<Stage5AudioMixWindow>()

        for (idx in sorted.indices) {
            val (track, clipSampleLen) = sorted[idx]
            if (clipSampleLen <= 0) continue

            val rawStart = ((track.startTimeMs.coerceAtLeast(0L) / 1000.0) * sampleRate * safeChannels).toInt()
            val alignedStart = (rawStart - (rawStart % safeChannels)).coerceIn(0, (totalSamples - safeChannels).coerceAtLeast(0))

            val nextRawStart = if (idx + 1 < sorted.size) {
                val nextMs = sorted[idx + 1].first.startTimeMs.coerceAtLeast(0L)
                val n = ((nextMs / 1000.0) * sampleRate * safeChannels).toInt()
                (n - (n % safeChannels)).coerceIn(0, totalSamples)
            } else {
                totalSamples
            }

            // Không để đoạn trước đè giọng lên đoạn kế tiếp
            val hardCeiling = if (nextRawStart > alignedStart) minOf(totalSamples, nextRawStart) else totalSamples
            val rawEnd = (alignedStart + clipSampleLen).coerceAtMost(hardCeiling)
            val alignedEnd = (rawEnd - (rawEnd % safeChannels)).coerceAtLeast(alignedStart)
            val activeLen = (alignedEnd - alignedStart).coerceAtLeast(0)
            if (activeLen <= 0) continue

            val actualFade = minOf(fadeSamples, activeLen / 3).let { it - (it % safeChannels) }
            windows.add(
                Stage5AudioMixWindow(
                    indexNumber = track.indexNumber,
                    startSample = alignedStart,
                    endSample = alignedEnd,
                    activeSpeechSamples = activeLen,
                    fadeOutSamples = actualFade
                )
            )
        }
        return windows
    }

    fun evaluateReadiness(
        project: VideoProject?,
        segments: List<SubtitleSegment>,
        isSubtitlesConfirmed: Boolean,
        lockedVoiceSpec: LockedVoiceSpec,
        voiceChunks: List<VoiceScriptChunk>,
        verifyAudioFilesOnDisk: Boolean = true
    ): Stage5ReadinessReport {
        val reasons = mutableListOf<String>()
        if (project == null) {
            reasons.add("Chưa nạp video MP4 vào dự án.")
        }

        val nonBlankSegments = segments.filter { it.vietnameseText.isNotBlank() }
        val approvedSegments = nonBlankSegments.filter { it.isApproved }
        val stage3Ok = isSubtitlesConfirmed && nonBlankSegments.isNotEmpty() && approvedSegments.size == nonBlankSegments.size
        if (!stage3Ok) {
            reasons.add("Bước 3 chưa duyệt đủ bảng dịch tiếng Việt (${approvedSegments.size}/${nonBlankSegments.size} dòng).")
        }

        val voiceLockedOk = lockedVoiceSpec.isLocked && lockedVoiceSpec.voiceId.isNotBlank()
        if (!voiceLockedOk) {
            reasons.add("Bước 4 chưa khóa giọng ElevenLabs cố định cho toàn video.")
        }

        val readyChunks = voiceChunks.count { chunk ->
            chunk.status == VoiceChunkStatus.READY &&
                chunk.lockedVoiceId == lockedVoiceSpec.voiceId &&
                !chunk.audioFilePath.isNullOrBlank() &&
                (!verifyAudioFilesOnDisk || File(chunk.audioFilePath).let { f -> f.exists() && f.length() > 1024L })
        }

        if (voiceLockedOk) {
            if (voiceChunks.isEmpty()) {
                reasons.add("Bước 4 chưa chia và tạo các đoạn giọng đọc 10–20 giây.")
            } else if (!Stage4VoiceChunkHelper.isStage4Complete(voiceChunks, lockedVoiceSpec, verifyAudioFilesOnDisk)) {
                val missing = voiceChunks.size - readyChunks
                reasons.add("Bước 4 còn $missing/${voiceChunks.size} đoạn chưa có âm thanh hợp lệ cùng giọng đã khóa.")
            }
        }

        return Stage5ReadinessReport(
            isReady = reasons.isEmpty(),
            isStage3Approved = stage3Ok,
            isVoiceLocked = voiceLockedOk,
            readyChunkCount = readyChunks,
            totalChunkCount = voiceChunks.size,
            lockedVoiceName = lockedVoiceSpec.voiceName,
            blockingReasonsVi = reasons
        )
    }

    fun formatStage5VietnameseError(throwable: Throwable): String {
        val raw = (throwable.localizedMessage ?: throwable.message ?: throwable.javaClass.simpleName).trim()
        val lower = raw.lowercase()
        return when {
            "no space left" in lower || "enospc" in lower ->
                "Bộ nhớ thiết bị không đủ dung lượng trống để xuất file MP4. Hãy giải phóng thêm dung lượng rồi thử lại."
            "does not exist" in lower || "enoent" in lower || "không tìm thấy tệp video nguồn" in lower ->
                "Không tìm thấy tệp video gốc hoặc tệp âm thanh đoạn đã bị xóa khỏi bộ nhớ tạm. Hãy kiểm tra lại Bước 1 hoặc Bước 4."
            "mediacodec" in lower || "codec" in lower || "configure" in lower ->
                "Bộ mã hóa video 1080x1920 trên thiết bị gặp sự cố ($raw). Hãy thử đóng các app chạy ngầm hoặc hạ tốc độ bitrate xuống 3.0 Mbps."
            "mediamuxer" in lower || "muxer" in lower ->
                "Không thể đóng gói luồng hình và âm thanh thành file MP4 ($raw). Hãy kiểm tra lại âm thanh các đoạn ở Bước 4."
            "audio" in lower && ("decode" in lower || "giải mã" in lower) ->
                "Không thể giải mã tệp giọng đọc để hòa âm ($raw). Hãy quay lại Bước 4 bấm \"Tạo lại đoạn này\" ở đoạn bị lỗi."
            else ->
                if (raw.isBlank()) "Xuất video MP4 thất bại do lỗi không xác định." else raw
        }
    }
}

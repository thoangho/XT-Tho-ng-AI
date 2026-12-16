package com.example.data.video

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.aistudio.dubstudio.vmqxrt.model.DubbingConfig
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec
import com.aistudio.dubstudio.vmqxrt.tts.VoiceChunkStatus
import com.aistudio.dubstudio.vmqxrt.tts.VoiceScriptChunk
import com.aistudio.dubstudio.vmqxrt.video.Stage5AudioClipTrack
import com.aistudio.dubstudio.vmqxrt.video.Stage5ExportHelper
import com.aistudio.dubstudio.vmqxrt.video.Stage5ExportLayout
import com.example.data.model.MaskConfig
import com.example.data.model.SubtitleConfig
import com.example.data.model.VideoProject
import com.example.data.tts.VoiceDubbingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class FFmpegOptions(
    val preset: String = "ultrafast",
    val threads: Int = 4,
    val videoCodec: String = "libx264",
    val audioCodec: String = "aac",
    val bitrateKbps: Int = 3000,
    val resolution: String = "1080p (Tối ưu)"
)

data class ExportPackageResult(
    val videoFile: File,
    val srtFile: File,
    val txtFile: File,
    val isSavedToDownloads: Boolean,
    val isSavedToGallery: Boolean,
    val publicPath: String
)

object VideoExportService {
    private const val TAG = "VideoExportService"

    /**
     * Generates a standard RFC-compliant SRT subtitle string
     */
    fun generateSrtContent(segments: List<SubtitleSegment>): String {
        val sb = StringBuilder()
        segments.sortedBy { it.startTimeMs }.forEachIndexed { index, seg ->
            sb.append("${index + 1}\n")
            sb.append("${SubtitleSegment.formatSrtTimestamp(seg.startTimeMs)} --> ${SubtitleSegment.formatSrtTimestamp(seg.endTimeMs)}\n")
            sb.append("${seg.vietnameseText.trim()}\n\n")
        }
        return sb.toString().trim()
    }

    /**
     * Export SRT to a public readable file in Documents/Rexth and Downloads/Rexth
     */
    suspend fun exportSrtFile(
        context: Context,
        project: VideoProject,
        segments: List<SubtitleSegment>
    ): File = withContext(Dispatchers.IO) {
        val srtContent = generateSrtContent(segments)
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val cleanTitle = project.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(30)
        val fileName = "Rexth_${cleanTitle}_$timestamp.srt"

        val exportDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Rexth")
        if (!exportDir.exists()) exportDir.mkdirs()

        val srtFile = File(exportDir, fileName)
        FileOutputStream(srtFile).use { fos ->
            fos.write(srtContent.toByteArray(Charsets.UTF_8))
        }

        // Also push to public Downloads
        downloadToDeviceDownloads(context, srtFile, "text/plain")
        srtFile
    }

    /**
     * Export bilingual transcript script (.txt)
     */
    suspend fun exportTranscriptFile(
        context: Context,
        project: VideoProject,
        segments: List<SubtitleSegment>
    ): File = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        sb.append("=========================================\n")
        sb.append("REXTH - BẢN THOẠI & PHỤ ĐỀ SONG NGỮ\n")
        sb.append("Dự án: ${project.title}\n")
        sb.append("Thời lượng: ${project.durationMs / 1000}s\n")
        sb.append("Giọng đọc lồng tiếng: ${project.dubbingConfig.voiceName}\n")
        sb.append("Ngày xuất: ${SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date())}\n")
        sb.append("=========================================\n\n")

        segments.sortedBy { it.startTimeMs }.forEachIndexed { index, seg ->
            sb.append("[${seg.startTimeFormatted} - ${seg.endTimeFormatted}] (Đoạn ${index + 1})\n")
            sb.append("Tiếng Trung: ${seg.originalChinese}\n")
            sb.append("Tiếng Việt : ${seg.vietnameseText}\n\n")
        }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val cleanTitle = project.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(30)
        val fileName = "Rexth_${cleanTitle}_$timestamp.txt"

        val exportDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Rexth")
        if (!exportDir.exists()) exportDir.mkdirs()

        val txtFile = File(exportDir, fileName)
        FileOutputStream(txtFile).use { fos ->
            fos.write(sb.toString().toByteArray(Charsets.UTF_8))
        }

        // Also push to public Downloads
        downloadToDeviceDownloads(context, txtFile, "text/plain")
        txtFile
    }

    /**
     * Saves an exported file directly into user's public Downloads directory
     * so user can open it in Files app, Gallery, or computer via USB
     */
    suspend fun downloadToDeviceDownloads(
        context: Context,
        file: File,
        mimeType: String
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!file.exists() || file.length() == 0L) {
                Log.w(TAG, "File to download does not exist or is empty: ${file.absolutePath}")
                return@withContext false
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val contentValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Rexth")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { os ->
                        FileInputStream(file).use { fis ->
                            fis.copyTo(os)
                        }
                    }
                    contentValues.clear()
                    contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, contentValues, null, null)
                    Log.d(TAG, "File downloaded to Downloads/Rexth: ${file.name}")
                    return@withContext true
                }
            }

            // Fallback for older Android or direct file copy
            val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dubDir = File(publicDownloads, "Rexth")
            if (!dubDir.exists()) dubDir.mkdirs()
            val targetFile = File(dubDir, file.name)
            file.copyTo(targetFile, overwrite = true)

            // Trigger MediaScanner so Gallery & Files discover it immediately
            MediaScannerConnection.scanFile(
                context,
                arrayOf(targetFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            Log.d(TAG, "File copied to fallback downloads: ${targetFile.absolutePath}")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error downloading to device Downloads: ${e.message}", e)
            false
        }
    }

    /**
     * Saves exported video directly to Android MediaStore Videos (Gallery / Photos)
     */
    suspend fun saveVideoToGallery(
        context: Context,
        videoFile: File
    ): Uri? = withContext(Dispatchers.IO) {
        try {
            if (!videoFile.exists() || videoFile.length() == 0L) return@withContext null

            val resolver = context.contentResolver
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, videoFile.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Rexth")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { os ->
                        FileInputStream(videoFile).use { fis ->
                            fis.copyTo(os)
                        }
                    }
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    Log.d(TAG, "Video added to Gallery: $uri")
                    return@withContext uri
                }
            }

            // Fallback for older Android
            val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            val targetFolder = File(moviesDir, "Rexth")
            if (!targetFolder.exists()) targetFolder.mkdirs()
            val targetFile = File(targetFolder, videoFile.name)
            videoFile.copyTo(targetFile, overwrite = true)

            MediaScannerConnection.scanFile(
                context,
                arrayOf(targetFile.absolutePath),
                arrayOf("video/mp4"),
                null
            )
            Uri.fromFile(targetFile)
        } catch (e: Exception) {
            Log.e(TAG, "Error saving video to gallery: ${e.message}", e)
            null
        }
    }

    /**
     * Opens an exported video/subtitle file using standard Android system app
     */
    fun openExportedFile(context: Context, file: File, mimeType: String = "video/mp4"): Result<Unit> {
        return try {
            if (!file.exists() || file.length() == 0L) {
                return Result.failure(IllegalStateException("Tệp không tồn tại hoặc rỗng: ${file.name}"))
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Cannot open file: ${e.message}")
            Result.failure(e)
        }
    }

    fun openFileWithSystemViewer(context: Context, file: File, mimeType: String = "video/mp4"): Result<Unit> {
        return openExportedFile(context, file, mimeType)
    }

    /**
     * Native Android Share Intent for exported files
     */
    fun shareExportedFile(context: Context, file: File, mimeType: String = "video/mp4"): Result<Unit> {
        return try {
            if (!file.exists() || file.length() == 0L) {
                return Result.failure(IllegalStateException("Tệp chia sẻ không tồn tại hoặc rỗng: ${file.name}"))
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Video lồng tiếng: ${file.name}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Chia sẻ ${file.name}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Cannot share file: ${e.message}")
            Result.failure(e)
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String = "video/mp4"): Result<Unit> {
        return shareExportedFile(context, file, mimeType)
    }

    /**
     * Resolves the genuine source video file from project URI or bundled sample assets (no fake generated video).
     */
    fun resolveSourceVideoFile(context: Context, project: VideoProject): File {
        val file: File? = when {
            project.videoUri.startsWith("file://") -> File(project.videoUri.removePrefix("file://"))
            project.videoUri.startsWith("/") -> File(project.videoUri)
            else -> null
        }

        if (file != null && file.exists() && file.length() > 1000) {
            return file
        }

        if (project.isSample || project.id.startsWith("sample_")) {
            val sampleAssetCandidate = when {
                project.id.contains("tech") -> "sample_tech_review.mp4"
                project.id.contains("office") -> "sample_office_comedy.mp4"
                project.id.contains("vlog") -> "sample_daily_vlog.mp4"
                else -> "sample_douyin_street_food.mp4"
            }

            val fallbackSource = File(context.filesDir, "sample_videos/$sampleAssetCandidate")
            if (fallbackSource.exists() && fallbackSource.length() > 1000) {
                return fallbackSource
            }
            try {
                val list = context.assets.list("sample_videos") ?: emptyArray()
                if (list.contains(sampleAssetCandidate)) {
                    fallbackSource.parentFile?.mkdirs()
                    context.assets.open("sample_videos/$sampleAssetCandidate").use { input ->
                        FileOutputStream(fallbackSource).use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (fallbackSource.exists() && fallbackSource.length() > 1000) {
                        return fallbackSource
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Không thể đọc asset mẫu $sampleAssetCandidate: ${e.message}", e)
            }
        }

        throw IllegalStateException("Không tìm thấy tệp video nguồn hợp lệ hoặc tệp đã bị xóa (${project.videoUri}).")
    }

    /**
     * Backward-compatible overload without voiceDubbingService parameter
     */
    suspend fun renderVideoWithFFmpeg(
        context: Context,
        project: VideoProject,
        segments: List<SubtitleSegment>,
        options: FFmpegOptions = FFmpegOptions(),
        onProgress: (step: Int, percentage: Float, message: String) -> Unit
    ): File = renderVideoWithFFmpeg(
        context = context,
        project = project,
        segments = segments,
        options = options,
        voiceDubbingService = null,
        voiceChunks = emptyList(),
        lockedVoiceSpec = LockedVoiceSpec(),
        onProgress = onProgress
    )

    suspend fun renderVideoWithFFmpeg(
        context: Context,
        project: VideoProject,
        segments: List<SubtitleSegment>,
        options: FFmpegOptions = FFmpegOptions(),
        voiceDubbingService: VoiceDubbingService? = null,
        voiceChunks: List<VoiceScriptChunk> = emptyList(),
        lockedVoiceSpec: LockedVoiceSpec = LockedVoiceSpec(),
        onProgress: (step: Int, percentage: Float, message: String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        onProgress(1, 0.05f, "Chuẩn bị video nguồn và kiểm tra các đoạn giọng đọc...")
        val sourceVideoFile = resolveSourceVideoFile(context, project)
        if (!sourceVideoFile.exists() || sourceVideoFile.length() < 100) {
            throw IllegalStateException("Không tìm thấy tệp video nguồn hợp lệ để xuất: ${sourceVideoFile.absolutePath}")
        }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val cleanTitle = project.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(30)
        val outputFileName = "Rexth_${cleanTitle}_$timestamp.mp4"

        val moviesDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Rexth")
        if (!moviesDir.exists()) moviesDir.mkdirs()
        val outputFile = File(moviesDir, outputFileName)

        // Probe actual source duration so master audio matches full video from start to finish
        val probedDurationMs = probeVideoDurationMs(sourceVideoFile) ?: project.durationMs
        val effectiveDurationMs = maxOf(project.durationMs, probedDurationMs).coerceAtLeast(3000L)

        // STEP 1: Gom danh sách âm thanh giọng đọc (Ưu tiên tuyệt đối các đoạn ElevenLabs đã khóa ở Bước 4)
        val clipTracks = mutableListOf<Stage5AudioClipTrack>()
        if (voiceChunks.isNotEmpty()) {
            if (!lockedVoiceSpec.isLocked || lockedVoiceSpec.voiceId.isBlank()) {
                throw IllegalStateException("Giọng ElevenLabs ở Bước 4 chưa được KHÓA. Hãy khóa 1 giọng cố định trước khi xuất MP4.")
            }
            val invalidChunks = mutableListOf<String>()
            voiceChunks.sortedBy { it.chunkIndex }.forEach { chunk ->
                val f = chunk.audioFilePath?.let { File(it) }
                if (chunk.status != VoiceChunkStatus.READY ||
                    chunk.lockedVoiceId != lockedVoiceSpec.voiceId ||
                    f == null || !f.exists() || f.length() <= 1024L
                ) {
                    invalidChunks.add("Đoạn #${chunk.chunkIndex}")
                } else {
                    clipTracks.add(
                        Stage5AudioClipTrack(
                            indexNumber = chunk.chunkIndex,
                            startTimeMs = chunk.startTimeMs,
                            endTimeMs = chunk.endTimeMs,
                            label = "Đoạn #${chunk.chunkIndex}",
                            audioFile = f
                        )
                    )
                }
            }
            if (invalidChunks.isNotEmpty()) {
                throw IllegalStateException(
                    "Chưa đủ âm thanh hợp lệ từ Bước 4 (${invalidChunks.joinToString(", ")}). Hãy quay lại Bước 4 để tạo lại đoạn thiếu/lỗi."
                )
            }
            onProgress(1, 0.18f, "Đã nạp ${clipTracks.size} đoạn giọng đọc ElevenLabs (${lockedVoiceSpec.voiceName})...")
        } else if (voiceDubbingService != null) {
            val activeSegments = segments.filter { it.vietnameseText.isNotBlank() }
            val failedSentences = mutableListOf<String>()
            activeSegments.forEachIndexed { idx, seg ->
                kotlin.coroutines.coroutineContext.ensureActive()
                val progress = 0.06f + 0.14f * ((idx + 1).toFloat() / activeSegments.size.toFloat())
                onProgress(1, progress, "Đang tạo giọng đọc TTS [${idx + 1}/${activeSegments.size}]...")
                val audioResult = voiceDubbingService.synthesizeSegmentWithResult(
                    text = seg.vietnameseText,
                    config = project.dubbingConfig,
                    segmentId = seg.id,
                    durationMs = seg.durationMs
                )
                val audioFile = audioResult.getOrNull()
                if (audioFile != null && audioFile.exists() && audioFile.length() > 44L) {
                    clipTracks.add(
                        Stage5AudioClipTrack(
                            indexNumber = if (seg.indexNumber > 0) seg.indexNumber else (idx + 1),
                            startTimeMs = seg.startTimeMs,
                            endTimeMs = seg.endTimeMs,
                            label = "Câu #${idx + 1}",
                            audioFile = audioFile
                        )
                    )
                } else {
                    val reason = audioResult.exceptionOrNull()?.localizedMessage
                        ?: audioResult.exceptionOrNull()?.message
                        ?: "Tệp âm thanh rỗng hoặc không tồn tại"
                    val sentenceNumber = if (seg.indexNumber > 0) seg.indexNumber else (idx + 1)
                    val snippet = seg.vietnameseText.trim().take(35)
                    failedSentences.add("Câu #$sentenceNumber (\"$snippet\"): $reason")
                }
            }
            if (failedSentences.isNotEmpty()) {
                throw IllegalStateException(
                    "Tạo giọng đọc lồng tiếng thất bại ở ${failedSentences.size}/${activeSegments.size} câu:\n• " +
                        failedSentences.joinToString("\n• ")
                )
            }
        }

        // STEP 2: Hòa âm thông minh (Giảm nhỏ âm gốc khi có giọng đọc, giữ đúng mốc thời gian) & mã hóa AAC
        val masterAacFile: File? = if (clipTracks.isNotEmpty()) {
            onProgress(1, 0.22f, "Đang đặt giọng đọc đúng mốc thời gian & giảm nhỏ âm gốc...")
            prepareMasterAudioTrackFromTracks(
                context = context,
                sourceVideoFile = sourceVideoFile,
                durationMs = effectiveDurationMs,
                tracks = clipTracks,
                dubbingConfig = project.dubbingConfig
            ) ?: throw IllegalStateException("Không thể tạo rãnh âm thanh hòa âm AAC để ghép vào video.")
        } else {
            null
        }

        onProgress(2, 0.30f, "Đang khởi tạo bộ xuất MP4 dọc 1080x1920...")

        var burnInSuccess = false
        var failureReason: String? = null

        try {
            burnInSuccess = burnInSubtitlesWithMediaCodec(
                sourceVideoFile = sourceVideoFile,
                masterAudioAacFile = masterAacFile,
                outputFile = outputFile,
                project = project,
                segments = segments,
                options = options,
                isCancelled = { !this.isActive },
                onProgress = onProgress
            )
        } catch (e: CancellationException) {
            if (outputFile.exists()) outputFile.delete()
            throw e
        } catch (t: Throwable) {
            failureReason = Stage5ExportHelper.formatStage5VietnameseError(t)
            Log.e(TAG, "Hardware MediaCodec 1080x1920 render error: $failureReason", t)
        } finally {
            try {
                if (masterAacFile != null && masterAacFile.exists()) {
                    masterAacFile.delete()
                }
            } catch (_: Throwable) {}
        }

        // Không che giấu lỗi bằng copy container gốc nếu render thất bại
        if (!burnInSuccess || !outputFile.exists() || outputFile.length() < 1000) {
            if (outputFile.exists()) outputFile.delete()
            val detail = failureReason ?: "Bộ mã hóa video trên thiết bị không tạo được tệp MP4 1080x1920 hợp lệ."
            throw IllegalStateException("Xuất video thất bại: $detail")
        }

        // Companion export: SRT and Transcript TXT
        onProgress(3, 0.90f, "Đang xuất phụ đề SRT và kịch bản song ngữ TXT đính kèm...")
        try {
            exportSrtFile(context, project, segments)
            exportTranscriptFile(context, project, segments)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Subtitle companion export warning: ${t.message}")
        }

        // Save to public Downloads and Gallery
        onProgress(4, 0.96f, "Đang lưu video hoàn chỉnh vào Thư viện và thư mục Download thiết bị...")
        downloadToDeviceDownloads(context, outputFile, "video/mp4")
        saveVideoToGallery(context, outputFile)

        onProgress(4, 1.0f, "Xuất video thành công 100%! Đã lưu vào máy.")
        Log.d(TAG, "Video export complete: ${outputFile.absolutePath} (${outputFile.length()} bytes)")
        outputFile
    }

    private fun probeVideoDurationMs(sourceVideoFile: File): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(sourceVideoFile.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } finally {
            try { retriever.release() } catch (_: Throwable) {}
        }
    }

    private fun createAvcEncoderSupportingSize(width: Int, height: Int): MediaCodec {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        for (info in list.codecInfos) {
            if (!info.isEncoder) continue
            if (!info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) continue
            val caps = try {
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                continue
            }
            val videoCaps = caps.videoCapabilities ?: continue
            if (videoCaps.isSizeSupported(width, height)) {
                return try {
                    MediaCodec.createByCodecName(info.name)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    continue
                }
            }
        }
        return MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    }

    /**
     * Core Video Burn-in Engine (Giai đoạn 5):
     * - Xuất MP4 dọc chuẩn 1080x1920 giữ đúng tỷ lệ hình gốc (không bóp méo).
     * - Làm mờ chính xác vùng phụ đề gốc người dùng đã khoanh (`project.subtitleRoi`).
     * - Đặt phụ đề tiếng Việt gọn gàng ngay trên vùng đã làm mờ, không chồng lên chữ gốc.
     * - Ghép rãnh âm thanh đã hòa âm (giọng ElevenLabs đúng mốc thời gian + giảm nhỏ âm gốc).
     */
    private fun burnInSubtitlesWithMediaCodec(
        sourceVideoFile: File,
        masterAudioAacFile: File?,
        outputFile: File,
        project: VideoProject,
        segments: List<SubtitleSegment>,
        options: FFmpegOptions,
        isCancelled: () -> Boolean = { false },
        onProgress: (step: Int, percentage: Float, message: String) -> Unit
    ): Boolean {
        val retriever = MediaMetadataRetriever()
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var extractor: MediaExtractor? = null

        return try {
            retriever.setDataSource(sourceVideoFile.absolutePath)

            val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val durationMs = (durationStr?.toLongOrNull() ?: project.durationMs).coerceAtLeast(3000L)

            val origWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1080
            val origHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1920
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0

            val isRotated = (rotation == 90 || rotation == 270)
            val srcW = if (isRotated) origHeight else origWidth
            val srcH = if (isRotated) origWidth else origHeight

            // Xuất chuẩn MP4 dọc 1080x1920 theo yêu cầu Giai đoạn 5
            val targetW = Stage5ExportHelper.EXPORT_WIDTH
            val targetH = Stage5ExportHelper.EXPORT_HEIGHT
            val layout = Stage5ExportHelper.computeVertical1080x1920Layout(
                srcWidth = srcW,
                srcHeight = srcH,
                roi = project.subtitleRoi
            )

            val fps = 15
            val totalFrames = ((durationMs / 1000f) * fps).toInt().coerceIn(1, 3600)

            // Setup MediaExtractor for Audio track (Prioritize mixed master AAC audio file)
            extractor = MediaExtractor()
            var audioTrackInExtractor = -1
            var audioFormat: MediaFormat? = null

            val hasRequiredMasterAudio = masterAudioAacFile != null && masterAudioAacFile.exists() && masterAudioAacFile.length() > 100
            val audioSourceFile = if (hasRequiredMasterAudio) masterAudioAacFile!! else sourceVideoFile

            try {
                extractor.setDataSource(audioSourceFile.absolutePath)
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("audio/") && audioTrackInExtractor == -1) {
                        audioTrackInExtractor = i
                        audioFormat = format
                        break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (hasRequiredMasterAudio) {
                    throw IllegalStateException("Không thể đọc rãnh âm thanh lồng tiếng đã trộn: ${t.localizedMessage ?: t.message}", t)
                }
                Log.w(TAG, "Audio source extraction setup failed: ${t.message}")
            }

            if (hasRequiredMasterAudio && (audioTrackInExtractor == -1 || audioFormat == null)) {
                throw IllegalStateException("Rãnh âm thanh lồng tiếng không có audio track hợp lệ.")
            }

            // Setup Video Encoder (H.264 / AVC 1080x1920)
            encoder = createAvcEncoderSupportingSize(targetW, targetH)
            val colorFormat = selectColorFormat(encoder.codecInfo, MediaFormat.MIMETYPE_VIDEO_AVC)

            val videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, targetW, targetH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
                setInteger(MediaFormat.KEY_BIT_RATE, (options.bitrateKbps.coerceIn(2500, 8000)) * 1000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            // Setup MediaMuxer
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerVideoTrack = -1
            var muxerAudioTrack = -1
            var isMuxerStarted = false

            val audioBuffer = ByteBuffer.allocate(512 * 1024)
            val audioBufferInfo = MediaCodec.BufferInfo()

            // Interleave audio samples in lockstep with video presentation timestamps, ensuring monotonic PTS
            var lastAudioPtsUs = -1L
            val interleaveAudio: (Long) -> Unit = { targetPtsUs ->
                if (isMuxerStarted && audioTrackInExtractor != -1 && muxerAudioTrack != -1) {
                    while (true) {
                        val sampleTime = extractor.sampleTime
                        if (sampleTime < 0 || sampleTime > targetPtsUs) {
                            break
                        }
                        val sampleSize = extractor.readSampleData(audioBuffer, 0)
                        if (sampleSize < 0) break

                        val currentPts = if (sampleTime > lastAudioPtsUs) sampleTime else (lastAudioPtsUs + 1000L)
                        lastAudioPtsUs = currentPts

                        audioBufferInfo.offset = 0
                        audioBufferInfo.size = sampleSize
                        audioBufferInfo.presentationTimeUs = currentPts
                        audioBufferInfo.flags = extractor.sampleFlags
                        if ((extractor.sampleFlags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            muxer.writeSampleData(muxerAudioTrack, audioBuffer, audioBufferInfo)
                        }
                        extractor.advance()
                    }
                }
            }

            val yuvBuffer = ByteArray(targetW * targetH * 3 / 2)
            val argbBuffer = IntArray(targetW * targetH)
            val bufferInfo = MediaCodec.BufferInfo()
            val compositeBitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(compositeBitmap)

            val maxEosTryAgainAttempts = 150
            val maxDrainIterations = 2000
            val drainMuxer: (Boolean) -> Unit = { isEndOfStream ->
                var tryAgainCount = 0
                var loopIterations = 0
                while (loopIterations < maxDrainIterations) {
                    loopIterations++
                    val outIndex = encoder.dequeueOutputBuffer(bufferInfo, 10000L)
                    if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!isEndOfStream) {
                            break
                        }
                        tryAgainCount++
                        if (tryAgainCount >= maxEosTryAgainAttempts) {
                            Log.w(TAG, "drainMuxer(true) đạt giới hạn $maxEosTryAgainAttempts lần thử, thoát vòng lặp tránh treo vô hạn.")
                            break
                        }
                    } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        tryAgainCount = 0
                        if (!isMuxerStarted) {
                            val newFormat = encoder.outputFormat
                            muxerVideoTrack = muxer.addTrack(newFormat)
                            if (audioFormat != null && muxerAudioTrack == -1) {
                                try {
                                    muxerAudioTrack = muxer.addTrack(audioFormat)
                                    if (audioTrackInExtractor != -1) {
                                        extractor.selectTrack(audioTrackInExtractor)
                                    }
                                    Log.d(TAG, "Added audio track to muxer successfully (mime: ${audioFormat.getString(MediaFormat.KEY_MIME)})")
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t: Throwable) {
                                    if (hasRequiredMasterAudio) {
                                        throw IllegalStateException("Không thể ghép rãnh âm thanh lồng tiếng vào MP4: ${t.localizedMessage ?: t.message}", t)
                                    }
                                    Log.w(TAG, "Cannot add audio track to muxer: ${t.message}")
                                    muxerAudioTrack = -1
                                }
                            }
                            muxer.start()
                            isMuxerStarted = true
                        }
                    } else if (outIndex >= 0) {
                        tryAgainCount = 0
                        val encodedBuffer = encoder.getOutputBuffer(outIndex)
                        if (encodedBuffer != null && bufferInfo.size > 0 && isMuxerStarted) {
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                encodedBuffer.position(bufferInfo.offset)
                                encodedBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(muxerVideoTrack, encodedBuffer, bufferInfo)
                            }
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break
                        }
                    }
                }
                if (loopIterations >= maxDrainIterations) {
                    Log.w(TAG, "drainMuxer($isEndOfStream) đạt giới hạn $maxDrainIterations vòng lặp.")
                }
            }

            val scaledWInt = layout.videoWidth.toInt().coerceIn(2, targetW)
            val scaledHInt = layout.videoHeight.toInt().coerceIn(2, targetH)
            val dstVideoRect = RectF(
                layout.videoLeft,
                layout.videoTop,
                layout.videoLeft + layout.videoWidth,
                layout.videoTop + layout.videoHeight
            )
            val backdropPaint = Paint().apply { alpha = 85 }

            // Encode all frames from start to finish (1080x1920)
            for (frameIdx in 0 until totalFrames) {
                if (isCancelled()) {
                    throw CancellationException("Người dùng đã hủy xuất video MP4.")
                }

                val timeMs = (frameIdx * 1000L / fps)
                val timeUs = timeMs * 1000L

                // 1. Get raw frame scaled to aspect-fit video bounds
                val frameBitmap = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, scaledWInt, scaledHInt)
                    } else {
                        retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }

                // 2. Render 1080x1920 vertical background + centered aspect-preserving video frame
                canvas.drawColor(Color.rgb(10, 14, 22))
                if (frameBitmap != null) {
                    if (layout.videoTop > 8f || layout.videoLeft > 8f) {
                        val bgTiny = Bitmap.createScaledBitmap(frameBitmap, 48, 85, true)
                        canvas.drawBitmap(bgTiny, null, RectF(0f, 0f, targetW.toFloat(), targetH.toFloat()), backdropPaint)
                        bgTiny.recycle()
                    }
                    canvas.drawBitmap(frameBitmap, null, dstVideoRect, null)
                    frameBitmap.recycle()
                }

                // 3. Làm mờ vùng phụ đề gốc người dùng đã khoanh ở Bước 2 (SubtitleRoi)
                drawBlurredRoiMask(
                    canvas = canvas,
                    compositeBitmap = compositeBitmap,
                    layout = layout,
                    maskConfig = project.maskConfig
                )

                // 4. Đặt phụ đề tiếng Việt lên đúng vùng vừa làm mờ (không chồng lên chữ gốc)
                val activeSeg = segments.find { it.startTimeMs <= timeMs && timeMs <= it.endTimeMs }
                if (activeSeg != null && activeSeg.vietnameseText.isNotBlank()) {
                    drawVietnameseSubtitleInRoi(
                        canvas = canvas,
                        text = activeSeg.vietnameseText,
                        layout = layout,
                        subtitleConfig = project.subtitleConfig
                    )
                }

                // 5. Convert Composite Bitmap to YUV Buffer
                encodeYuvFromBitmap(compositeBitmap, targetW, targetH, argbBuffer, yuvBuffer, colorFormat)

                // 6. Queue to encoder
                val inputIdx = encoder.dequeueInputBuffer(15000L)
                if (inputIdx >= 0) {
                    val inputBuf = encoder.getInputBuffer(inputIdx)
                    inputBuf?.clear()
                    inputBuf?.put(yuvBuffer)
                    encoder.queueInputBuffer(inputIdx, 0, yuvBuffer.size, timeUs, 0)
                }

                // 7. Drain encoder output to muxer
                drainMuxer(false)

                // 8. Interleave audio samples up to current video timestamp
                interleaveAudio(timeUs + 250_000L)

                // Report progress
                val pct = 0.30f + 0.58f * (frameIdx.toFloat() / totalFrames)
                onProgress(2, pct, "Đang xuất MP4 1080x1920 (${frameIdx + 1}/$totalFrames khung hình)...")
            }

            // Signal End of Stream
            val inputIdx = encoder.dequeueInputBuffer(15000L)
            if (inputIdx >= 0) {
                encoder.queueInputBuffer(inputIdx, 0, 0, durationMs * 1000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            drainMuxer(true)

            // Flush any remaining audio samples up to end
            interleaveAudio(Long.MAX_VALUE)
            if (audioTrackInExtractor != -1) {
                try { extractor.unselectTrack(audioTrackInExtractor) } catch (_: Throwable) {}
            }

            if (!isMuxerStarted) {
                compositeBitmap.recycle()
                throw IllegalStateException("MediaMuxer chưa được khởi động khi xuất video.")
            }
            muxer.stop()
            compositeBitmap.recycle()
            Log.d(TAG, "Hardware burn-in rendering finished: ${outputFile.length()} bytes")
            outputFile.exists() && outputFile.length() > 1000
        } catch (t: Throwable) {
            Log.e(TAG, "burnInSubtitlesWithMediaCodec failed: ${t.message}", t)
            throw t
        } finally {
            try { retriever.release() } catch (_: Throwable) {}
            try { encoder?.stop(); encoder?.release() } catch (_: Throwable) {}
            try { muxer?.release() } catch (_: Throwable) {}
            try { extractor?.release() } catch (_: Throwable) {}
        }
    }

    /**
     * Burn-in helper used by FFmpegKit when executing -vf subtitles=...
     */
    fun burnInSubtitlesForFFmpegKit(
        inputVideo: File,
        segments: List<SubtitleSegment>,
        outputFile: File
    ): Pair<Boolean, String?> {
        return try {
            val defaultProject = VideoProject(
                id = "ffmpegkit_burn",
                title = inputVideo.nameWithoutExtension,
                videoUri = inputVideo.absolutePath,
                durationMs = 0L
            )
            val ok = burnInSubtitlesWithMediaCodec(
                sourceVideoFile = inputVideo,
                masterAudioAacFile = null,
                outputFile = outputFile,
                project = defaultProject,
                segments = segments,
                options = FFmpegOptions(),
                onProgress = { _, _, _ -> }
            )
            ok to if (ok) null else "Không thể nhúng phụ đề vào video."
        } catch (e: CancellationException) {
            if (outputFile.exists()) outputFile.delete()
            throw e
        } catch (t: Throwable) {
            if (outputFile.exists()) outputFile.delete()
            false to (t.localizedMessage ?: t.message ?: "Lỗi nhúng phụ đề MediaCodec")
        }
    }

    /**
     * Module: Complete Audio Mixer & AAC Encoder
     * 1. Decodes background audio from source video into PCM (or generates silence if no audio)
     * 2. Reads all synthesized TTS speech segments into PCM
     * 3. Applies intelligent Audio Ducking: background audio is lowered to originalAudioVolume during speech,
     *    and returns to 100% during pauses; TTS speech is mixed at dubVoiceVolume.
     * 4. Encodes the mixed PCM stream into standard AAC (audio/mp4a-latm) in a clean .m4a container.
     */
    fun prepareMasterAudioTrack(
        context: Context,
        sourceVideoFile: File,
        durationMs: Long,
        ttsSegments: List<Pair<SubtitleSegment, File>>,
        dubbingConfig: DubbingConfig
    ): File? {
        val tracks = ttsSegments.mapIndexed { idx, (seg, file) ->
            Stage5AudioClipTrack(
                indexNumber = if (seg.indexNumber > 0) seg.indexNumber else (idx + 1),
                startTimeMs = seg.startTimeMs,
                endTimeMs = seg.endTimeMs,
                label = "Câu #${idx + 1}",
                audioFile = file
            )
        }
        return prepareMasterAudioTrackFromTracks(
            context = context,
            sourceVideoFile = sourceVideoFile,
            durationMs = durationMs,
            tracks = tracks,
            dubbingConfig = dubbingConfig
        )
    }

    /**
     * Hòa âm Giai đoạn 5:
     * - Đặt các đoạn giọng đọc ElevenLabs đúng mốc thời gian (căn chỉnh stereo chẵn, không chèn đè nhau).
     * - Giảm nhỏ âm thanh gốc mượt mà (~15%) trong lúc có giọng đọc và giữ ~90% ở khoảng lặng.
     * - Mã hóa ra tệp AAC (.m4a) 44.1kHz Stereo để ghép vào MP4 1080x1920.
     */
    fun prepareMasterAudioTrackFromTracks(
        context: Context,
        sourceVideoFile: File,
        durationMs: Long,
        tracks: List<Stage5AudioClipTrack>,
        dubbingConfig: DubbingConfig
    ): File? {
        val sampleRate = 44100
        val channels = 2
        val totalDurationSec = (durationMs.toFloat() / 1000f).coerceAtLeast(1.0f)
        val totalSamples = (totalDurationSec * sampleRate * channels).toInt().let { it - (it % channels) }.coerceAtLeast(channels)
        val masterPcm = ShortArray(totalSamples)

        // 1. Giải mã âm thanh nền gốc từ video nguồn sang PCM 44.1kHz Stereo
        val bgPcm = decodeAudioToPcm(sourceVideoFile, sampleRate, channels)
        if (bgPcm != null && bgPcm.isNotEmpty()) {
            val copyLen = minOf(bgPcm.size, totalSamples)
            System.arraycopy(bgPcm, 0, masterPcm, 0, copyLen)
            Log.d(TAG, "Original background audio decoded: ${bgPcm.size} samples")
        } else {
            Log.d(TAG, "Source video has no audio track, initialized silent background")
        }

        // 2. Giải mã từng đoạn giọng đọc (MP3/WAV/M4A) sang PCM chuẩn
        val loadedTrackPcms = mutableListOf<ShortArray>()
        for (track in tracks) {
            val segPcm = readAnyAudioToPcm(track.audioFile, sampleRate, channels)
            if (segPcm == null || segPcm.isEmpty()) {
                throw IllegalStateException("Không thể giải mã tệp giọng đọc ${track.label} ('${track.audioFile.name}'). Hãy quay lại Bước 4 tạo lại đoạn này.")
            }
            loadedTrackPcms.add(segPcm)
        }

        // 3. Lập lịch hòa âm không trùng lặp + tạo đường cong giảm nhỏ âm gốc mượt (ramp 80ms)
        val mixWindows = Stage5ExportHelper.buildAudioMixWindows(
            tracks = tracks,
            trackSampleCounts = loadedTrackPcms.map { it.size },
            sampleRate = sampleRate,
            channels = channels,
            totalSamples = totalSamples
        )
        val idleGain = Stage5ExportHelper.DEFAULT_IDLE_BG_VOLUME
        val duckGain = dubbingConfig.originalAudioVolume.coerceIn(0f, 0.28f)
        val gainCurve = FloatArray(totalSamples) { idleGain }
        val rampSamples = ((0.08 * sampleRate) * channels).toInt().let { it - (it % channels) }

        for (w in mixWindows) {
            for (i in w.startSample until w.endSample) {
                gainCurve[i] = minOf(gainCurve[i], duckGain)
            }
            val leadStart = (w.startSample - rampSamples).coerceAtLeast(0)
            for (i in leadStart until w.startSample) {
                val frac = (i - leadStart).toFloat() / rampSamples.coerceAtLeast(1)
                val target = idleGain + (duckGain - idleGain) * frac
                gainCurve[i] = minOf(gainCurve[i], target)
            }
            val tailEnd = (w.endSample + rampSamples).coerceAtMost(totalSamples)
            for (i in w.endSample until tailEnd) {
                val frac = (i - w.endSample).toFloat() / rampSamples.coerceAtLeast(1)
                val target = duckGain + (idleGain - duckGain) * frac
                gainCurve[i] = minOf(gainCurve[i], target)
            }
        }

        // Áp dụng giảm âm gốc
        for (i in 0 until totalSamples) {
            masterPcm[i] = (masterPcm[i] * gainCurve[i]).toInt().coerceIn(-32768, 32767).toShort()
        }

        // Trộn từng đoạn giọng đọc đúng mốc thời gian (fade-out đuôi nếu chạm mốc đoạn sau)
        val voiceVolume = dubbingConfig.dubVoiceVolume.coerceIn(0.6f, 2.0f)
        val tracksSortedByStart = tracks.zip(loadedTrackPcms).sortedBy { it.first.startTimeMs }
        for (idx in mixWindows.indices) {
            val w = mixWindows[idx]
            val segPcm = tracksSortedByStart[idx].second
            val count = minOf(w.activeSpeechSamples, segPcm.size)
            val fadeStartOffset = (count - w.fadeOutSamples).coerceAtLeast(0)

            for (j in 0 until count) {
                val targetIdx = w.startSample + j
                if (targetIdx >= totalSamples) break
                val env = if (w.fadeOutSamples > 0 && j >= fadeStartOffset) {
                    val rem = (count - j).toFloat() / w.fadeOutSamples.toFloat()
                    rem.coerceIn(0f, 1f)
                } else {
                    1f
                }
                val mixed = (masterPcm[targetIdx] + (segPcm[j] * voiceVolume * env).toInt()).coerceIn(-32768, 32767)
                masterPcm[targetIdx] = mixed.toShort()
            }
        }

        // 4. Mã hóa toàn bộ PCM đã hòa âm sang AAC (.m4a)
        val cacheAudioDir = File(context.cacheDir, "master_audio").apply { mkdirs() }
        val outputAacFile = File(cacheAudioDir, "master_dub_${System.currentTimeMillis()}.m4a")

        val encodeSuccess = encodePcmToAacFile(masterPcm, outputAacFile, sampleRate, channels, 128000)
        if (!encodeSuccess || !outputAacFile.exists() || outputAacFile.length() == 0L) {
            if (outputAacFile.exists()) outputAacFile.delete()
            throw IllegalStateException("Mã hóa rãnh âm thanh AAC thất bại.")
        }
        Log.d(TAG, "Master AAC audio track ready: ${outputAacFile.absolutePath} (${outputAacFile.length()} bytes)")
        return outputAacFile
    }

    /**
     * Encodes raw 16-bit PCM samples into standard AAC (audio/mp4a-latm) inside M4A container
     */
    fun encodePcmToAacFile(
        pcmData: ShortArray,
        outputM4aFile: File,
        sampleRate: Int = 44100,
        channels: Int = 2,
        bitrate: Int = 128000
    ): Boolean {
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        return try {
            val aacFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            muxer = MediaMuxer(outputM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var audioTrack = -1
            var isMuxerStarted = false

            val byteBuffer = ByteBuffer.allocate(pcmData.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (s in pcmData) {
                byteBuffer.putShort(s)
            }
            byteBuffer.flip()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputFinished = false
            var sampleTimeUs = 0L
            val bytesPerSec = sampleRate * channels * 2
            var eosTryAgainCount = 0
            val maxAacEosRetries = 150

            while (true) {
                if (!inputFinished) {
                    val inIdx = encoder.dequeueInputBuffer(10000L)
                    if (inIdx >= 0) {
                        val inBuf = encoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val remaining = byteBuffer.remaining()
                            val chunkSize = minOf(remaining, inBuf.capacity())
                            if (chunkSize > 0) {
                                val tempBytes = ByteArray(chunkSize)
                                byteBuffer.get(tempBytes)
                                inBuf.put(tempBytes)
                                encoder.queueInputBuffer(inIdx, 0, chunkSize, sampleTimeUs, 0)
                                sampleTimeUs += (chunkSize.toLong() * 1_000_000L / bytesPerSec)
                            } else {
                                encoder.queueInputBuffer(inIdx, 0, 0, sampleTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputFinished = true
                            }
                        }
                    }
                }

                val outIdx = encoder.dequeueOutputBuffer(bufferInfo, 10000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    eosTryAgainCount = 0
                    if (!isMuxerStarted) {
                        audioTrack = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        isMuxerStarted = true
                    }
                } else if (outIdx >= 0) {
                    eosTryAgainCount = 0
                    val outBuf = encoder.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0 && isMuxerStarted) {
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            try {
                                muxer.writeSampleData(audioTrack, outBuf, bufferInfo)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                Log.w(TAG, "Audio encode sample write warning: ${t.message}")
                            }
                        }
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputFinished) {
                    eosTryAgainCount++
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || eosTryAgainCount >= maxAacEosRetries) {
                        break
                    }
                }
            }

            if (isMuxerStarted) {
                muxer.stop()
            }
            outputM4aFile.exists() && outputM4aFile.length() > 0
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "encodePcmToAacFile failed: ${t.message}", t)
            false
        } finally {
            try { encoder?.stop(); encoder?.release() } catch (_: Throwable) {}
            try { muxer?.release() } catch (_: Throwable) {}
        }
    }

    /**
     * Decodes source audio from video file to 16-bit PCM ShortArray
     */
    fun decodeAudioToPcm(
        sourceFile: File,
        targetSampleRate: Int = 44100,
        targetChannels: Int = 2
    ): ShortArray? {
        if (!sourceFile.exists() || sourceFile.length() < 1000) return null
        var extractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        try {
            extractor = MediaExtractor()
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = trackFormat
                    break
                }
            }
            if (audioTrackIndex == -1 || format == null) return null

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, null, null, 0)
            decoder.start()
            extractor.selectTrack(audioTrackIndex)

            val srcSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            val srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2

            val pcmList = ArrayList<Short>()
            val bufferInfo = MediaCodec.BufferInfo()
            var inputEos = false
            var outputEos = false

            while (!outputEos) {
                if (!inputEos) {
                    val inIdx = decoder.dequeueInputBuffer(10000L)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = decoder.dequeueOutputBuffer(bufferInfo, 10000L)
                if (outIdx >= 0) {
                    val outBuf = decoder.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        while (shortBuf.hasRemaining()) {
                            pcmList.add(shortBuf.get())
                        }
                    }
                    decoder.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputEos = true
                    }
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputEos) {
                    break
                }
            }

            if (pcmList.isEmpty()) return null
            val rawShorts = ShortArray(pcmList.size) { pcmList[it] }
            return resamplePcm(rawShorts, srcSampleRate, srcChannels, targetSampleRate, targetChannels)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "decodeAudioToPcm failed: ${t.message}")
            return null
        } finally {
            try { decoder?.stop(); decoder?.release() } catch (_: Throwable) {}
            try { extractor?.release() } catch (_: Throwable) {}
        }
    }

    fun isValidWavFile(file: File): Boolean {
        if (!file.exists() || file.length() <= 44L) return false
        return try {
            FileInputStream(file).use { fis ->
                val header = ByteArray(12)
                if (fis.read(header) < 12) return false
                header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
                        header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
                        header[8] == 'W'.code.toByte() && header[9] == 'A'.code.toByte() &&
                        header[10] == 'V'.code.toByte() && header[11] == 'E'.code.toByte()
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Reads any supported audio file (WAV PCM or compressed MP3/M4A/AAC) and returns normalized 16-bit PCM samples.
     */
    fun readAnyAudioToPcm(
        audioFile: File,
        targetSampleRate: Int = 44100,
        targetChannels: Int = 2
    ): ShortArray? {
        if (!audioFile.exists() || audioFile.length() <= 44L) return null
        return if (isValidWavFile(audioFile)) {
            readWavFileToPcm(audioFile, targetSampleRate, targetChannels)
        } else {
            decodeAudioToPcm(audioFile, targetSampleRate, targetChannels)
        }
    }

    /**
     * Reads a WAV file and returns normalized 16-bit PCM samples
     */
    fun readWavFileToPcm(
        wavFile: File,
        targetSampleRate: Int = 44100,
        targetChannels: Int = 2
    ): ShortArray? {
        if (!wavFile.exists() || wavFile.length() <= 44) return null
        return try {
            val bytes = wavFile.readBytes()
            if (bytes.size <= 44) return null
            if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
                bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte() ||
                bytes[8] != 'W'.code.toByte() || bytes[9] != 'A'.code.toByte() ||
                bytes[10] != 'V'.code.toByte() || bytes[11] != 'E'.code.toByte()
            ) {
                return null
            }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val channels = bb.getShort(22).toInt().coerceAtLeast(1)
            val sampleRate = bb.getInt(24).coerceAtLeast(8000)

            var dataOffset = 36
            var dataSize = bytes.size - 44
            for (i in 12 until bytes.size - 8) {
                if (bytes[i] == 'd'.code.toByte() && bytes[i + 1] == 'a'.code.toByte() && bytes[i + 2] == 't'.code.toByte() && bytes[i + 3] == 'a'.code.toByte()) {
                    dataOffset = i + 8
                    dataSize = bb.getInt(i + 4)
                    break
                }
            }

            if (dataOffset >= bytes.size) return null
            val validSize = minOf(dataSize, bytes.size - dataOffset)
            if (validSize <= 0) return null

            val sampleCount = validSize / 2
            val shorts = ShortArray(sampleCount)
            bb.position(dataOffset)
            for (i in 0 until sampleCount) {
                shorts[i] = bb.short
            }
            resamplePcm(shorts, sampleRate, channels, targetSampleRate, targetChannels)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "readWavFileToPcm failed: ${t.message}")
            null
        }
    }

    /**
     * Linear interpolation PCM resampler & channel converter
     */
    fun resamplePcm(
        input: ShortArray,
        srcRate: Int,
        srcChannels: Int,
        dstRate: Int,
        dstChannels: Int
    ): ShortArray {
        if (input.isEmpty()) return ShortArray(0)

        // 1. Channel conversion
        val channelConverted = if (srcChannels == dstChannels) {
            input
        } else if (srcChannels == 1 && dstChannels == 2) {
            // Mono -> Stereo
            val out = ShortArray(input.size * 2)
            for (i in input.indices) {
                out[i * 2] = input[i]
                out[i * 2 + 1] = input[i]
            }
            out
        } else if (srcChannels == 2 && dstChannels == 1) {
            // Stereo -> Mono
            val out = ShortArray(input.size / 2)
            for (i in out.indices) {
                val left = input[i * 2].toInt()
                val right = input[i * 2 + 1].toInt()
                out[i] = ((left + right) / 2).toShort()
            }
            out
        } else {
            input
        }

        // 2. Rate conversion
        if (srcRate == dstRate) return channelConverted

        val numInputFrames = channelConverted.size / dstChannels
        val ratio = dstRate.toDouble() / srcRate.toDouble()
        val numOutputFrames = (numInputFrames * ratio).toInt()
        val output = ShortArray(numOutputFrames * dstChannels)

        for (frame in 0 until numOutputFrames) {
            val srcPos = frame / ratio
            val srcIndex = srcPos.toInt().coerceIn(0, numInputFrames - 1)
            val nextIndex = (srcIndex + 1).coerceIn(0, numInputFrames - 1)
            val frac = (srcPos - srcIndex).toFloat()

            for (ch in 0 until dstChannels) {
                val s1 = channelConverted[srcIndex * dstChannels + ch].toFloat()
                val s2 = channelConverted[nextIndex * dstChannels + ch].toFloat()
                val interpolated = (s1 + frac * (s2 - s1)).toInt().coerceIn(-32768, 32767).toShort()
                output[frame * dstChannels + ch] = interpolated
            }
        }
        return output
    }

    /**
     * Module 2: Creates standalone dubbed audio file (.wav) from SRT segments
     * and saves to Downloads/Rexth
     */
    suspend fun exportDubbedAudioFile(
        context: Context,
        project: VideoProject,
        audioFiles: List<Pair<SubtitleSegment, File>>
    ): File = withContext(Dispatchers.IO) {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val cleanTitle = project.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(30)
        val fileName = "Rexth_${cleanTitle}_${project.dubbingConfig.voiceId}_$timestamp.wav"

        val audioDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Rexth")
        if (!audioDir.exists()) audioDir.mkdirs()
        val masterWav = File(audioDir, fileName)

        concatenateWavSegments(project.durationMs, audioFiles, masterWav)

        // Save to public Downloads
        downloadToDeviceDownloads(context, masterWav, "audio/wav")
        masterWav
    }

    /**
     * Concatenates individual segment audio files (WAV or MP3/M4A) into a single synchronized full-length WAV
     */
    fun concatenateWavSegments(
        totalDurationMs: Long,
        audioSegments: List<Pair<SubtitleSegment, File>>,
        outputFile: File
    ) {
        if (audioSegments.isEmpty()) {
            throw IllegalStateException("Không có tệp âm thanh đoạn thoại nào để ghép nối.")
        }

        val sampleRate = 24000
        val channels = 1
        val bytesPerSample = 2 // 16-bit PCM
        val samplesPerSecond = sampleRate * channels

        val totalDurationSec = (totalDurationMs.toFloat() / 1000f).coerceAtLeast(3f)
        val totalSamples = (totalDurationSec * samplesPerSecond).toInt()
        val masterPcm = ShortArray(totalSamples)

        for ((segment, file) in audioSegments) {
            val segPcm = readAnyAudioToPcm(file, sampleRate, channels)
            if (segPcm == null || segPcm.isEmpty()) {
                throw IllegalStateException("Không thể giải mã tệp âm thanh '${file.name}' để ghép WAV.")
            }

            val startSample = ((segment.startTimeMs.toFloat() / 1000f) * samplesPerSecond).toInt()
                .coerceIn(0, (totalSamples - 1).coerceAtLeast(0))
            for (j in segPcm.indices) {
                val targetIdx = startSample + j
                if (targetIdx >= totalSamples) break
                val mixed = (masterPcm[targetIdx].toInt() + segPcm[j].toInt()).coerceIn(-32768, 32767)
                masterPcm[targetIdx] = mixed.toShort()
            }
        }

        val totalAudioBytes = totalSamples * bytesPerSample
        val byteBuf = ByteBuffer.allocate(totalAudioBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in masterPcm) {
            byteBuf.putShort(sample)
        }

        FileOutputStream(outputFile).use { fos ->
            writeWavHeader(fos, totalAudioBytes, sampleRate, channels, 16)
            fos.write(byteBuf.array())
            fos.flush()
        }
        Log.d(TAG, "Master WAV exported: ${outputFile.absolutePath} (${outputFile.length()} bytes)")
    }

    fun writeWavHeader(
        out: FileOutputStream,
        totalAudioLen: Int,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8

        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0 // Subchunk1Size
        header[20] = 1; header[21] = 0 // PCM = 1
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = blockAlign.toByte(); header[33] = 0
        header[34] = bitsPerSample.toByte(); header[35] = 0
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()
        out.write(header, 0, 44)
    }

    /**
     * Làm mờ pixel trực tiếp trên vùng ROI người dùng đã khoanh ở Bước 2 (box/downscale blur đa tầng)
     * kèm lớp phủ tối dịu để che hoàn toàn chữ gốc và làm nổi bật phụ đề tiếng Việt.
     */
    fun drawBlurredRoiMask(
        canvas: Canvas,
        compositeBitmap: Bitmap,
        layout: Stage5ExportLayout,
        maskConfig: MaskConfig
    ) {
        val x = layout.roiLeft.toInt().coerceIn(0, compositeBitmap.width - 2)
        val y = layout.roiTop.toInt().coerceIn(0, compositeBitmap.height - 2)
        val w = layout.roiWidth.toInt().coerceIn(2, compositeBitmap.width - x)
        val h = layout.roiHeight.toInt().coerceIn(2, compositeBitmap.height - y)

        val roiRect = RectF(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat())
        val radius = (maskConfig.cornerRadiusDp * (layout.canvasHeight / 720f)).coerceIn(8f, 28f)

        var cropped: Bitmap? = null
        var tiny1: Bitmap? = null
        var blurStep: Bitmap? = null
        var tiny2: Bitmap? = null
        try {
            cropped = Bitmap.createBitmap(compositeBitmap, x, y, w, h)
            val downW = (w / 14).coerceIn(6, 64)
            val downH = (h / 14).coerceIn(4, 32)
            tiny1 = Bitmap.createScaledBitmap(cropped, downW, downH, true)
            blurStep = Bitmap.createScaledBitmap(tiny1, (w / 4).coerceAtLeast(12), (h / 4).coerceAtLeast(8), true)
            tiny2 = Bitmap.createScaledBitmap(blurStep, downW, downH, true)

            canvas.save()
            val clipPath = android.graphics.Path().apply {
                addRoundRect(roiRect, radius, radius, android.graphics.Path.Direction.CW)
            }
            canvas.clipPath(clipPath)
            canvas.drawBitmap(tiny2, null, roiRect, Paint(Paint.FILTER_BITMAP_FLAG))

            val scrimPaint = Paint().apply {
                isAntiAlias = true
                color = try { Color.parseColor(maskConfig.colorHex) } catch (_: Exception) { Color.rgb(8, 12, 20) }
                alpha = (maskConfig.opacity.coerceIn(0.45f, 0.90f) * 185).toInt()
                style = Paint.Style.FILL
            }
            canvas.drawRect(roiRect, scrimPaint)
            canvas.restore()
        } catch (_: Throwable) {
            val fallbackPaint = Paint().apply {
                isAntiAlias = true
                color = Color.argb(215, 10, 14, 22)
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(roiRect, radius, radius, fallbackPaint)
        } finally {
            cropped?.recycle()
            tiny1?.recycle()
            blurStep?.recycle()
            tiny2?.recycle()
        }
    }

    /**
     * Vẽ phụ đề tiếng Việt tối đa 2 dòng gọn gàng bên trong vùng ROI đã làm mờ,
     * tự thu cỡ chữ nếu câu dài để không bao giờ tràn ra đè chữ gốc bên ngoài.
     */
    fun drawVietnameseSubtitleInRoi(
        canvas: Canvas,
        text: String,
        layout: Stage5ExportLayout,
        subtitleConfig: SubtitleConfig
    ) {
        if (text.isBlank()) return

        val roiRect = RectF(layout.roiLeft, layout.roiTop, layout.roiRight, layout.roiBottom)
        val maxLineWidth = (layout.roiWidth * 0.92f).coerceAtLeast(80f)
        val maxTextHeight = (layout.roiHeight * 0.88f).coerceAtLeast(36f)
        val scale = layout.canvasHeight / 720f

        var textSizePx = (subtitleConfig.fontSizeSp * scale * 1.15f).coerceIn(26f, 52f)
        val fillPaint = Paint().apply {
            isAntiAlias = true
            isDither = true
            typeface = Typeface.create(Typeface.DEFAULT, if (subtitleConfig.isBold) Typeface.BOLD else Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            color = try { Color.parseColor(subtitleConfig.textColorHex) } catch (_: Exception) { Color.WHITE }
            style = Paint.Style.FILL
        }

        // Thu nhỏ dần cỡ chữ nếu vượt quá 2 dòng hoặc chiều cao vùng khoanh
        var lines: List<String> = emptyList()
        while (textSizePx >= 22f) {
            fillPaint.textSize = textSizePx
            val candidate = text.lines().flatMap { wrapText(it.trim(), fillPaint, maxLineWidth) }.filter { it.isNotBlank() }
            val lineHeight = textSizePx * 1.24f
            if (candidate.size <= 2 && candidate.size * lineHeight <= maxTextHeight) {
                lines = candidate
                break
            }
            textSizePx -= 2f
        }
        if (lines.isEmpty()) {
            fillPaint.textSize = textSizePx.coerceAtLeast(22f)
            lines = wrapText(text.replace("\n", " "), fillPaint, maxLineWidth).take(2)
        }

        val strokePaint = Paint(fillPaint).apply {
            color = try { Color.parseColor(subtitleConfig.strokeColorHex) } catch (_: Exception) { Color.BLACK }
            style = Paint.Style.STROKE
            strokeWidth = (subtitleConfig.strokeWidthDp * scale * 1.8f).coerceIn(4f, 10f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        val lineHeight = textSizePx * 1.24f
        val totalHeight = lines.size * lineHeight
        var baselineY = roiRect.centerY() - (totalHeight / 2f) + (textSizePx * 0.82f)
        val centerX = roiRect.centerX()

        canvas.save()
        canvas.clipRect(roiRect)
        for (line in lines) {
            canvas.drawText(line, centerX, baselineY, strokePaint)
            canvas.drawText(line, centerX, baselineY, fillPaint)
            baselineY += lineHeight
        }
        canvas.restore()
    }

    /**
     * Draws the mask rectangle on top of the original Chinese subtitles
     */
    fun drawMaskOnCanvas(
        canvas: Canvas,
        videoWidth: Int,
        videoHeight: Int,
        maskConfig: MaskConfig
    ) {
        val maskHeight = videoHeight * (maskConfig.heightPercent / 100f)
        val maskWidth = videoWidth * (maskConfig.widthPercent / 100f)
        val maskYCenter = videoHeight * (maskConfig.yPercent / 100f)

        val top = maskYCenter - (maskHeight / 2f)
        val bottom = maskYCenter + (maskHeight / 2f)
        val left = (videoWidth - maskWidth) / 2f
        val right = left + maskWidth

        val maskPaint = Paint().apply {
            isAntiAlias = true
            color = try { Color.parseColor(maskConfig.colorHex) } catch (_: Exception) { Color.BLACK }
            alpha = (maskConfig.opacity.coerceIn(0f, 1f) * 255).toInt()
            style = Paint.Style.FILL
        }

        val cornerRadius = maskConfig.cornerRadiusDp * (videoHeight / 720f)
        val rect = RectF(left, top, right, bottom)
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, maskPaint)
    }

    /**
     * Draws Vietnamese subtitles onto canvas with high-contrast outline and fill
     */
    fun drawSubtitleOnCanvas(
        canvas: Canvas,
        text: String,
        videoWidth: Int,
        videoHeight: Int,
        maskYCenter: Float,
        subtitleConfig: SubtitleConfig
    ) {
        if (text.isBlank()) return

        val density = videoHeight / 720f
        val textSizePx = (subtitleConfig.fontSizeSp * density * 1.30f).coerceIn(24f, 52f)

        val strokePaint = Paint().apply {
            isAntiAlias = true
            isDither = true
            typeface = Typeface.create(Typeface.DEFAULT, if (subtitleConfig.isBold) Typeface.BOLD else Typeface.NORMAL)
            textSize = textSizePx
            textAlign = Paint.Align.CENTER
            color = try { Color.parseColor(subtitleConfig.strokeColorHex) } catch (_: Exception) { Color.BLACK }
            style = Paint.Style.STROKE
            strokeWidth = (subtitleConfig.strokeWidthDp * density * 2.2f).coerceIn(4f, 10f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        val fillPaint = Paint().apply {
            isAntiAlias = true
            isDither = true
            typeface = Typeface.create(Typeface.DEFAULT, if (subtitleConfig.isBold) Typeface.BOLD else Typeface.NORMAL)
            textSize = textSizePx
            textAlign = Paint.Align.CENTER
            color = try { Color.parseColor(subtitleConfig.textColorHex) } catch (_: Exception) { Color.WHITE }
            style = Paint.Style.FILL
        }

        val maxLineWidth = videoWidth * 0.88f
        val lines = wrapText(text, fillPaint, maxLineWidth)
        val lineHeight = textSizePx * 1.25f
        val totalHeight = lines.size * lineHeight

        var startY = maskYCenter - (totalHeight / 2f) + (textSizePx * 0.82f)

        for (line in lines) {
            val centerX = videoWidth / 2f
            canvas.drawText(line, centerX, startY, strokePaint)
            canvas.drawText(line, centerX, startY, fillPaint)
            startY += lineHeight
        }
    }

    /**
     * Splits a long text line into multiple lines if exceeding max width
     */
    fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (paint.measureText(text) <= maxWidth) return listOf(text)
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        var currentLine = ""

        for (word in words) {
            val testLine = if (currentLine.isEmpty()) word else "$currentLine $word"
            if (paint.measureText(testLine) <= maxWidth) {
                currentLine = testLine
            } else {
                if (currentLine.isNotEmpty()) lines.add(currentLine)
                currentLine = word
            }
        }
        if (currentLine.isNotEmpty()) lines.add(currentLine)
        return if (lines.isEmpty()) listOf(text) else lines
    }

    /**
     * Selects supported color format from encoder
     */
    private fun selectColorFormat(codecInfo: MediaCodecInfo, mimeType: String): Int {
        val caps = codecInfo.getCapabilitiesForType(mimeType)
        for (format in caps.colorFormats) {
            if (format == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) {
                return format
            }
        }
        for (format in caps.colorFormats) {
            if (format == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) {
                return format
            }
        }
        return MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
    }

    /**
     * Converts an ARGB Bitmap into YUV420 buffer (NV12 or I420)
     */
    fun encodeYuvFromBitmap(
        bitmap: Bitmap,
        width: Int,
        height: Int,
        argb: IntArray,
        yuv: ByteArray,
        colorFormat: Int
    ) {
        val frameSize = width * height
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)

        val isPlanar = (colorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar)
        var yIndex = 0
        var uIndex = frameSize
        var vIndex = frameSize + (frameSize / 4)
        var uvIndex = frameSize
        var i = 0

        for (row in 0 until height) {
            val isEvenRow = (row and 1) == 0
            if (isEvenRow) {
                var col = 0
                while (col + 1 < width) {
                    val p0 = argb[i++]
                    val r0 = (p0 shr 16) and 0xff
                    val g0 = (p0 shr 8) and 0xff
                    val b0 = p0 and 0xff
                    val y0 = ((66 * r0 + 129 * g0 + 25 * b0 + 128) shr 8) + 16
                    yuv[yIndex++] = y0.coerceIn(0, 255).toByte()

                    val u = (((-38 * r0 - 74 * g0 + 112 * b0 + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                    val v = (((112 * r0 - 94 * g0 - 18 * b0 + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                    if (isPlanar) {
                        yuv[uIndex++] = u
                        yuv[vIndex++] = v
                    } else {
                        yuv[uvIndex++] = u
                        yuv[uvIndex++] = v
                    }

                    val p1 = argb[i++]
                    val r1 = (p1 shr 16) and 0xff
                    val g1 = (p1 shr 8) and 0xff
                    val b1 = p1 and 0xff
                    val y1 = ((66 * r1 + 129 * g1 + 25 * b1 + 128) shr 8) + 16
                    yuv[yIndex++] = y1.coerceIn(0, 255).toByte()
                    col += 2
                }
                if (col < width) {
                    val p = argb[i++]
                    val r = (p shr 16) and 0xff
                    val g = (p shr 8) and 0xff
                    val b = p and 0xff
                    yuv[yIndex++] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255).toByte()
                    val u = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                    val v = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
                    if (isPlanar) {
                        if (uIndex < yuv.size) yuv[uIndex++] = u
                        if (vIndex < yuv.size) yuv[vIndex++] = v
                    } else if (uvIndex + 1 < yuv.size) {
                        yuv[uvIndex++] = u
                        yuv[uvIndex++] = v
                    }
                }
            } else {
                for (col in 0 until width) {
                    val p = argb[i++]
                    val r = (p shr 16) and 0xff
                    val g = (p shr 8) and 0xff
                    val b = p and 0xff
                    yuv[yIndex++] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255).toByte()
                }
            }
        }
    }

    /**
     * Legacy wrapper for backward compatibility
     */
    suspend fun renderAndExportVideo(
        context: Context,
        project: VideoProject,
        segments: List<SubtitleSegment>,
        onProgress: (step: Int, percentage: Float, message: String) -> Unit
    ): File = renderVideoWithFFmpeg(context, project, segments, FFmpegOptions(), onProgress)
}

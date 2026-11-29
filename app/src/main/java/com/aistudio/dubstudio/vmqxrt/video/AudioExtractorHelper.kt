package com.aistudio.dubstudio.vmqxrt.video

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/**
 * AudioExtractorHelper - Trích xuất luồng âm thanh M4A/AAC từ tệp video với cơ chế giải phóng tài nguyên triệt để.
 * Chuẩn package: com.aistudio.dubstudio.vmqxrt.video
 */
object AudioExtractorHelper {
    private const val TAG = "AudioExtractorHelper"

    data class ExtractedAudioResult(
        val audioFile: File,
        val durationMs: Long,
        val sampleRate: Int,
        val channelCount: Int,
        val hasSpeechCandidate: Boolean
    )

    /**
     * Bóc tách luồng âm thanh từ tệp video MP4/MOV/MKV thành tệp Audio M4A/AAC chuẩn.
     * Sử dụng @SuppressLint("WrongConstant") cho cờ bufferInfo và dọn dẹp file tạm khi lỗi.
     */
    suspend fun extractAudioFromVideo(
        context: Context,
        videoFile: File
    ): ExtractedAudioResult? = extractAudioFromVideoWithResult(context, videoFile).getOrNull()

    /**
     * Bóc tách luồng âm thanh từ tệp video MP4/MOV/MKV thành tệp Audio M4A/AAC chuẩn.
     * Trả về Result chứa lỗi thật nếu tệp nguồn thiếu hoặc video không có track âm thanh.
     */
    @SuppressLint("WrongConstant")
    suspend fun extractAudioFromVideoWithResult(
        context: Context,
        videoFile: File
    ): Result<ExtractedAudioResult> = withContext(Dispatchers.IO) {
        if (!videoFile.exists() || videoFile.length() < 1000) {
            val msg = "Tệp video không tồn tại hoặc dung lượng quá nhỏ: ${videoFile.absolutePath}"
            Log.e(TAG, msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        var outputFile: File? = null
        var isSuccess = false

        try {
            extractor = MediaExtractor()
            extractor.setDataSource(videoFile.absolutePath)

            val trackCount = extractor.trackCount
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null

            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }

            if (audioTrackIndex == -1 || audioFormat == null) {
                val msg = "Video không chứa luồng âm thanh (video câm / không có audio track)."
                Log.w(TAG, msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val durationUs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                audioFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            val sampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            val channelCount = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                2
            }

            val cacheAudioDir = File(context.cacheDir, "extracted_audio").apply { if (!exists()) mkdirs() }
            outputFile = File(cacheAudioDir, "audio_${System.currentTimeMillis()}.m4a")

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxerAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            extractor.selectTrack(audioTrackIndex)
            val buffer = ByteBuffer.allocate(512 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()
            var totalBytesRead = 0L

            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = extractor.sampleTime
                bufferInfo.flags = extractor.sampleFlags
                muxer.writeSampleData(muxerAudioTrack, buffer, bufferInfo)
                totalBytesRead += sampleSize
                extractor.advance()
            }

            muxer.stop()

            if (outputFile.exists() && outputFile.length() > 1024 && totalBytesRead > 0) {
                Log.d(TAG, "Trích xuất audio thành công: ${outputFile.absolutePath} (${outputFile.length()} bytes)")
                isSuccess = true
                Result.success(
                    ExtractedAudioResult(
                        audioFile = outputFile,
                        durationMs = durationUs / 1000L,
                        sampleRate = sampleRate,
                        channelCount = channelCount,
                        hasSpeechCandidate = true
                    )
                )
            } else {
                Result.failure(IllegalStateException("Tệp âm thanh trích xuất bị rỗng hoặc không đọc được dữ liệu."))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi khi trích xuất âm thanh từ video: ${e.message}", e)
            Result.failure(IllegalStateException("Lỗi trích xuất âm thanh: ${e.localizedMessage ?: e.message}", e))
        } finally {
            try { extractor?.release() } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            // Chặn đứng rò rỉ file rác: Xóa file tạm ngay lập tức nếu trích xuất thất bại
            if (!isSuccess && outputFile != null && outputFile.exists()) {
                outputFile.delete()
            }
        }
    }
}

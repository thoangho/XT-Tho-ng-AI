package com.aistudio.dubstudio.vmqxrt.video

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import kotlinx.coroutines.CancellationException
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

    data class AudioChunkFile(
        val index: Int,
        val startTimeMs: Long,
        val endTimeMs: Long,
        val file: File
    )

    data class ChunkedAudioExtraction(
        val hasAudioTrack: Boolean,
        val chunks: List<AudioChunkFile>,
        val durationMs: Long
    )

    /**
     * Chia thời lượng video thành các đoạn âm thanh ngắn (mặc định 25 giây/đoạn)
     * để tránh quá tải bộ nhớ và đảm bảo vượt qua giới hạn dung lượng mỗi lượt AI.
     */
    fun computeAudioChunkRanges(durationMs: Long, chunkDurationMs: Long = 25_000L): List<LongRange> {
        val safeDuration = durationMs.coerceAtLeast(1000L)
        val safeChunk = chunkDurationMs.coerceAtLeast(5_000L)
        val ranges = mutableListOf<LongRange>()
        var start = 0L
        while (start < safeDuration) {
            val end = (start + safeChunk).coerceAtMost(safeDuration)
            ranges.add(start..end)
            start = end
        }
        return ranges
    }

    /**
     * Bóc tách luồng âm thanh thành từng đoạn M4A ngắn (<= 25 giây).
     * Nếu video không có audio track, trả về hasAudioTrack = false thay vì làm hỏng quy trình đọc chữ trên hình.
     */
    @SuppressLint("WrongConstant")
    suspend fun extractAudioChunksFromVideo(
        context: Context,
        videoFile: File,
        chunkDurationMs: Long = 25_000L
    ): Result<ChunkedAudioExtraction> = withContext(Dispatchers.IO) {
        if (!videoFile.exists() || videoFile.length() < 1000) {
            return@withContext Result.failure(
                IllegalStateException("Tệp video không tồn tại hoặc quá nhỏ: ${videoFile.absolutePath}")
            )
        }

        var extractor: MediaExtractor? = null
        val createdChunks = mutableListOf<AudioChunkFile>()
        var completed = false

        try {
            extractor = MediaExtractor()
            extractor.setDataSource(videoFile.absolutePath)

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            var maxDurationUs = 0L

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    maxDurationUs = maxOf(maxDurationUs, format.getLong(MediaFormat.KEY_DURATION))
                }
                if (mime.startsWith("audio/") && audioTrackIndex == -1) {
                    audioTrackIndex = i
                    audioFormat = format
                }
            }

            if (audioTrackIndex == -1 || audioFormat == null) {
                Log.w(TAG, "Video không có luồng âm thanh, chỉ chạy đọc chữ trên hình.")
                completed = true
                return@withContext Result.success(
                    ChunkedAudioExtraction(
                        hasAudioTrack = false,
                        chunks = emptyList(),
                        durationMs = (maxDurationUs / 1000L).coerceAtLeast(0L)
                    )
                )
            }

            val audioDurationMs = if (audioFormat.containsKey(MediaFormat.KEY_DURATION)) {
                (audioFormat.getLong(MediaFormat.KEY_DURATION) / 1000L).coerceAtLeast(1000L)
            } else {
                (maxDurationUs / 1000L).coerceAtLeast(1000L)
            }

            val chunkDir = File(context.cacheDir, "extracted_audio_chunks_${System.currentTimeMillis()}").apply {
                mkdirs()
            }

            extractor.selectTrack(audioTrackIndex)
            val safeChunkUs = chunkDurationMs.coerceAtLeast(5_000L) * 1000L
            val buffer = ByteBuffer.allocate(512 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()

            var currentChunkIdx = 0
            var currentChunkStartUs = 0L
            var muxer: MediaMuxer? = null
            var muxerTrack = -1
            var currentFile: File? = null
            var currentChunkSamples = 0

            fun closeCurrentMuxer(endTimeUs: Long) {
                val activeMuxer = muxer
                val activeFile = currentFile
                muxer = null
                currentFile = null
                if (activeMuxer != null) {
                    try {
                        if (currentChunkSamples > 0) {
                            activeMuxer.stop()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.w(TAG, "Muxer stop warning on chunk $currentChunkIdx: ${t.message}")
                    } finally {
                        try { activeMuxer.release() } catch (_: Throwable) {}
                    }
                    if (activeFile != null && activeFile.exists() && activeFile.length() > 1024 && currentChunkSamples > 0) {
                        createdChunks.add(
                            AudioChunkFile(
                                index = currentChunkIdx,
                                startTimeMs = currentChunkStartUs / 1000L,
                                endTimeMs = (endTimeUs / 1000L).coerceAtLeast(currentChunkStartUs / 1000L + 500L),
                                file = activeFile
                            )
                        )
                    } else {
                        activeFile?.delete()
                    }
                    currentChunkIdx++
                    currentChunkSamples = 0
                }
            }

            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) {
                    closeCurrentMuxer(audioDurationMs * 1000L)
                    break
                }

                val sampleTimeUs = extractor.sampleTime.coerceAtLeast(0L)
                if (muxer == null || (sampleTimeUs - currentChunkStartUs) >= safeChunkUs) {
                    if (muxer != null) {
                        closeCurrentMuxer(sampleTimeUs)
                        currentChunkStartUs = sampleTimeUs
                    } else {
                        currentChunkStartUs = 0L
                    }
                    val chunkFile = File(chunkDir, "chunk_${currentChunkIdx}.m4a")
                    currentFile = chunkFile
                    muxer = MediaMuxer(chunkFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                        muxerTrack = addTrack(audioFormat)
                        start()
                    }
                }

                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = (sampleTimeUs - currentChunkStartUs).coerceAtLeast(0L)
                bufferInfo.flags = extractor.sampleFlags
                muxer?.writeSampleData(muxerTrack, buffer, bufferInfo)
                currentChunkSamples++
                extractor.advance()
            }

            completed = true
            Result.success(
                ChunkedAudioExtraction(
                    hasAudioTrack = true,
                    chunks = createdChunks,
                    durationMs = audioDurationMs
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Lỗi chia đoạn âm thanh: ${t.message}", t)
            Result.failure(IllegalStateException("Lỗi chia đoạn âm thanh: ${t.localizedMessage ?: t.message}", t))
        } finally {
            try { extractor?.release() } catch (_: Throwable) {}
            if (!completed) {
                createdChunks.forEach { it.file.delete() }
            }
        }
    }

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
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Lỗi khi trích xuất âm thanh từ video: ${t.message}", t)
            Result.failure(IllegalStateException("Lỗi trích xuất âm thanh: ${t.localizedMessage ?: t.message}", t))
        } finally {
            try { extractor?.release() } catch (_: Throwable) {}
            try { muxer?.release() } catch (_: Throwable) {}
            // Chặn đứng rò rỉ file rác: Xóa file tạm ngay lập tức nếu trích xuất thất bại
            if (!isSuccess && outputFile != null && outputFile.exists()) {
                outputFile.delete()
            }
        }
    }
}

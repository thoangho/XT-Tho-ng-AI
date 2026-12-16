package com.example.data.video

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.Log
import android.util.LruCache
import com.example.data.model.SubtitleRoi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

object VideoFrameExtractor {
    private const val TAG = "VideoFrameExtractor"
    private val memoryCache = object : LruCache<String, Bitmap>(30) {}

    data class ExtractedFrameData(
        val index: Int,
        val timestampMs: Long,
        val fullFrameJpeg: ByteArray,
        val roiCropJpeg: ByteArray?
    )

    /**
     * Tính danh sách mốc thời gian lấy mẫu 1 khung hình mỗi giây (1 fps).
     */
    fun computeOneFpsTimestamps(durationMs: Long): List<Long> {
        if (durationMs <= 0L) return listOf(0L)
        val result = ArrayList<Long>(((durationMs / 1000L) + 2).toInt())
        var t = 0L
        while (t < durationMs) {
            result.add(t)
            t += 1000L
        }
        if (result.isEmpty()) result.add(0L)
        return result
    }

    /**
     * Extracts a frame from a local video file at the specified timestamp in milliseconds.
     * Uses LRU cache to avoid re-extracting frames during seeking or recomposition.
     */
    suspend fun extractFrame(videoPath: String, timeMs: Long): Bitmap? = withContext(Dispatchers.IO) {
        val file = File(videoPath)
        if (!file.exists() || file.length() == 0L) return@withContext null

        val roundedTime = (timeMs / 400L) * 400L
        val cacheKey = "${file.absolutePath}_$roundedTime"
        memoryCache.get(cacheKey)?.let { return@withContext it }

        var retriever: MediaMetadataRetriever? = null
        try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            val timeUs = (timeMs * 1000L).coerceAtLeast(0L)
            val bitmap = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L)
                ?: retriever.frameAtTime

            if (bitmap != null) {
                memoryCache.put(cacheKey, bitmap)
            }
            bitmap
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to extract frame at $timeMs ms from $videoPath: ${t.message}")
            null
        } finally {
            try {
                retriever?.release()
            } catch (_: Throwable) {}
        }
    }

    /**
     * Tách khoảng 1 khung hình/giây xuyên suốt video và xử lý theo từng lô nhỏ (batch)
     * để tiết kiệm RAM, đảm bảo không quá tải bộ nhớ hoặc dung lượng gửi AI.
     */
    suspend fun extractAndProcessFramesInBatches(
        videoPath: String,
        durationMsHint: Long,
        roi: SubtitleRoi,
        batchSize: Int = 10,
        onFrameExtracted: suspend (extracted: Int, total: Int) -> Unit = { _, _ -> },
        onBatchReady: suspend (batchIndex: Int, totalBatches: Int, frames: List<ExtractedFrameData>) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        val file = File(videoPath)
        if (!file.exists() || file.length() < 1024L) {
            throw IllegalStateException("Không tìm thấy tệp video để tách khung hình: $videoPath")
        }

        val normalizedRoi = roi.normalized()
        var retriever: MediaMetadataRetriever? = null
        val batchBuffer = mutableListOf<ExtractedFrameData>()
        var totalExtracted = 0

        try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)

            val metaDuration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(1000L)
                ?: durationMsHint.coerceAtLeast(1000L)

            val timestamps = computeOneFpsTimestamps(metaDuration)
            val totalFrames = timestamps.size
            val safeBatchSize = batchSize.coerceAtLeast(1)
            val totalBatches = ((totalFrames + safeBatchSize - 1) / safeBatchSize).coerceAtLeast(1)
            var currentBatchIndex = 0

            for ((idx, timeMs) in timestamps.withIndex()) {
                currentCoroutineContext().ensureActive()

                val timeUs = (timeMs * 1000L).coerceAtLeast(0L)
                val rawBitmap = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: if (idx == 0) retriever.frameAtTime else null

                if (rawBitmap != null) {
                    try {
                        val fullJpeg = encodeScaledJpeg(rawBitmap, maxDimension = 720, quality = 70)
                        val roiJpeg = cropAndEncodeRoiJpeg(rawBitmap, normalizedRoi)
                        batchBuffer.add(
                            ExtractedFrameData(
                                index = idx,
                                timestampMs = timeMs,
                                fullFrameJpeg = fullJpeg,
                                roiCropJpeg = roiJpeg
                            )
                        )
                        totalExtracted++
                    } finally {
                        if (!rawBitmap.isRecycled) {
                            rawBitmap.recycle()
                        }
                    }
                }

                onFrameExtracted(idx + 1, totalFrames)

                val isLastFrame = idx == totalFrames - 1
                if (batchBuffer.size >= safeBatchSize || (isLastFrame && batchBuffer.isNotEmpty())) {
                    val toProcess = batchBuffer.toList()
                    batchBuffer.clear()
                    onBatchReady(currentBatchIndex, totalBatches, toProcess)
                    currentBatchIndex++
                }
            }

            if (totalExtracted == 0) {
                throw IllegalStateException("Không thể đọc khung hình nào từ tệp video này.")
            }
            totalExtracted
        } finally {
            try {
                retriever?.release()
            } catch (_: Throwable) {}
        }
    }

    private fun encodeScaledJpeg(bitmap: Bitmap, maxDimension: Int, quality: Int): ByteArray {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val maxSide = max(w, h)
        val targetBitmap = if (maxSide > maxDimension) {
            val scale = maxDimension.toFloat() / maxSide.toFloat()
            val targetW = (w * scale).roundToInt().coerceAtLeast(1)
            val targetH = (h * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap
        }
        return try {
            ByteArrayOutputStream().use { out ->
                targetBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                out.toByteArray()
            }
        } finally {
            if (targetBitmap !== bitmap && !targetBitmap.isRecycled) {
                targetBitmap.recycle()
            }
        }
    }

    private fun cropAndEncodeRoiJpeg(bitmap: Bitmap, roi: SubtitleRoi): ByteArray? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 16 || h < 16) return null

        val pad = 0.02f
        val leftPx = ((roi.left - pad).coerceIn(0f, 0.94f) * w).toInt()
        val topPx = ((roi.top - pad).coerceIn(0f, 0.94f) * h).toInt()
        val rightPx = ((roi.right + pad).coerceIn(0.06f, 1f) * w).toInt().coerceAtLeast(leftPx + 8)
        val bottomPx = ((roi.bottom + pad).coerceIn(0.06f, 1f) * h).toInt().coerceAtLeast(topPx + 8)

        val cropW = (rightPx - leftPx).coerceAtMost(w - leftPx).coerceAtLeast(1)
        val cropH = (bottomPx - topPx).coerceAtMost(h - topPx).coerceAtLeast(1)

        val cropped = Bitmap.createBitmap(bitmap, leftPx, topPx, cropW, cropH)
        return try {
            encodeScaledJpeg(cropped, maxDimension = 768, quality = 82)
        } finally {
            if (!cropped.isRecycled) {
                cropped.recycle()
            }
        }
    }
}

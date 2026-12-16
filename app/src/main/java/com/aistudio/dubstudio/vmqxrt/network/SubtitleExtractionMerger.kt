package com.aistudio.dubstudio.vmqxrt.network

import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Bộ gộp chữ trùng lặp & đồng bộ kết quả đọc chữ trên hình (Vision OCR)
 * với nhận dạng giọng nói tiếng Trung (Audio ASR) cho Giai đoạn 2 của Rexth.
 */
object SubtitleExtractionMerger {

    data class RawExtractedTextItem(
        val startTimeMs: Long,
        val endTimeMs: Long,
        val textType: String,
        val originalText: String,
        val source: String
    )

    private val PUNCT_OR_SPACE_REGEX = Regex("[\\s\\p{Punct}，。！？、；：‘’“”（）【】《》·…—~]+")

    fun normalizeForComparison(text: String): String {
        val withSentinel = text.trim().replace("[?]", "\uFFFD")
        return PUNCT_OR_SPACE_REGEX.replace(withSentinel, "").lowercase()
    }

    /**
     * Kiểm tra hai đoạn chữ có phải cùng một nội dung xuất hiện liên tiếp trên video hay không.
     */
    fun isSameOrNearDuplicateText(a: String, b: String): Boolean {
        val normA = normalizeForComparison(a)
        val normB = normalizeForComparison(b)
        if (normA.isBlank() || normB.isBlank()) return false
        if (normA == normB) return true

        // Không gộp bừa hai đoạn toàn ký tự không rõ [?]
        if (normA.all { it == '\uFFFD' } || normB.all { it == '\uFFFD' }) {
            return normA == normB
        }

        val maxLen = max(normA.length, normB.length)
        val minLen = min(normA.length, normB.length)
        if (maxLen < 4) return false

        // Nếu một đoạn chứa trọn đoạn kia và chênh lệch độ dài <= 2 ký tự (do nhiễu OCR ở rìa chữ)
        if ((normA.contains(normB) || normB.contains(normA)) && (maxLen - minLen) <= 2) {
            return true
        }

        val dist = levenshteinDistance(normA, normB)
        val similarity = 1.0 - (dist.toDouble() / maxLen.toDouble())
        return similarity >= 0.85
    }

    private fun pickBetterRepresentativeText(first: String, second: String): String {
        val fTrim = first.trim()
        val sTrim = second.trim()
        val fUnknowns = Regex("\\[\\?]").findAll(fTrim).count()
        val sUnknowns = Regex("\\[\\?]").findAll(sTrim).count()
        return when {
            fUnknowns < sUnknowns -> fTrim
            sUnknowns < fUnknowns -> sTrim
            sTrim.length > fTrim.length -> sTrim
            else -> fTrim
        }
    }

    /**
     * Gộp các đoạn chữ cùng loại xuất hiện liên tiếp qua các khung hình (mỗi ~1 giây).
     */
    fun mergeConsecutiveItems(
        items: List<RawExtractedTextItem>,
        maxGapMs: Long = 1600L
    ): List<RawExtractedTextItem> {
        val cleaned = items
            .mapNotNull { item ->
                val text = item.originalText.trim()
                if (text.isBlank()) {
                    null
                } else {
                    val start = item.startTimeMs.coerceAtLeast(0L)
                    val end = item.endTimeMs.coerceAtLeast(start + 900L)
                    item.copy(
                        startTimeMs = start,
                        endTimeMs = end,
                        textType = SubtitleSegment.normalizeTextType(item.textType),
                        originalText = text
                    )
                }
            }

        if (cleaned.isEmpty()) return emptyList()

        val mergedAll = mutableListOf<RawExtractedTextItem>()
        val groupedByType = cleaned.groupBy { it.textType }

        for ((_, group) in groupedByType) {
            val sorted = group.sortedBy { it.startTimeMs }
            val currentMerged = mutableListOf<RawExtractedTextItem>()

            for (item in sorted) {
                val last = currentMerged.lastOrNull()
                if (last != null &&
                    item.startTimeMs <= last.endTimeMs + maxGapMs &&
                    isSameOrNearDuplicateText(last.originalText, item.originalText)
                ) {
                    val mergedSource = when {
                        last.source == item.source -> last.source
                        else -> SubtitleSegment.SOURCE_BOTH
                    }
                    currentMerged[currentMerged.lastIndex] = last.copy(
                        startTimeMs = min(last.startTimeMs, item.startTimeMs),
                        endTimeMs = max(last.endTimeMs, item.endTimeMs),
                        originalText = pickBetterRepresentativeText(last.originalText, item.originalText),
                        source = mergedSource
                    )
                } else {
                    currentMerged.add(item)
                }
            }
            mergedAll.addAll(currentMerged)
        }

        return mergedAll.sortedBy { it.startTimeMs }
    }

    /**
     * Tổng hợp kết quả đọc chữ trên hình (Vision OCR) + nhận dạng giọng nói tiếng Trung (Audio ASR)
     * thành danh sách bảng hoàn chỉnh: Mốc thời gian | Loại chữ | Chữ gốc.
     */
    fun mergeVisualAndAudio(
        projectId: String,
        visualItems: List<RawExtractedTextItem>,
        audioItems: List<RawExtractedTextItem>,
        videoDurationMs: Long
    ): List<SubtitleSegment> {
        val mergedVisual = mergeConsecutiveItems(visualItems, maxGapMs = 1600L).toMutableList()
        val mergedAudio = mergeConsecutiveItems(
            audioItems.map {
                it.copy(
                    textType = SubtitleSegment.TEXT_TYPE_SUBTITLE,
                    source = SubtitleSegment.SOURCE_AUDIO
                )
            },
            maxGapMs = 800L
        )

        val finalItems = mergedVisual.toMutableList()

        for (audio in mergedAudio) {
            val matchIndex = finalItems.indexOfFirst { vis ->
                vis.textType == SubtitleSegment.TEXT_TYPE_SUBTITLE &&
                    intervalsCloseOrOverlap(vis.startTimeMs, vis.endTimeMs, audio.startTimeMs, audio.endTimeMs, toleranceMs = 1200L) &&
                    isSameOrNearDuplicateText(vis.originalText, audio.originalText)
            }

            if (matchIndex != -1) {
                val existing = finalItems[matchIndex]
                finalItems[matchIndex] = existing.copy(
                    startTimeMs = min(existing.startTimeMs, audio.startTimeMs),
                    endTimeMs = max(existing.endTimeMs, audio.endTimeMs),
                    originalText = pickBetterRepresentativeText(existing.originalText, audio.originalText),
                    source = SubtitleSegment.SOURCE_BOTH
                )
            } else {
                finalItems.add(audio)
            }
        }

        val typeOrder = mapOf(
            SubtitleSegment.TEXT_TYPE_TITLE to 0,
            SubtitleSegment.TEXT_TYPE_DATETIME to 1,
            SubtitleSegment.TEXT_TYPE_CAPTION to 2,
            SubtitleSegment.TEXT_TYPE_SUBTITLE to 3
        )

        val sorted = finalItems.sortedWith(
            compareBy<RawExtractedTextItem> { it.startTimeMs }
                .thenBy { typeOrder[it.textType] ?: 4 }
        )

        val maxEndBound = if (videoDurationMs > 0L) videoDurationMs else Long.MAX_VALUE

        return sorted.mapIndexed { index, item ->
            val clampedStart = item.startTimeMs.coerceIn(0L, maxEndBound)
            val clampedEnd = item.endTimeMs
                .coerceAtLeast(clampedStart + 900L)
                .coerceAtMost(if (videoDurationMs > 0L) maxOf(videoDurationMs, clampedStart + 500L) else Long.MAX_VALUE)

            SubtitleSegment(
                projectId = projectId,
                indexNumber = index + 1,
                startTimeMs = clampedStart,
                endTimeMs = clampedEnd,
                originalChinese = item.originalText,
                vietnameseText = "",
                isEdited = false,
                isApproved = false,
                textType = SubtitleSegment.normalizeTextType(item.textType),
                extractionSource = item.source
            )
        }
    }

    private fun intervalsCloseOrOverlap(
        s1: Long,
        e1: Long,
        s2: Long,
        e2: Long,
        toleranceMs: Long
    ): Boolean {
        return s1 <= e2 + toleranceMs && s2 <= e1 + toleranceMs
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        if (m == 0) return n
        if (n == 0) return m

        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)

        for (i in 1..m) {
            curr[0] = i
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }
}

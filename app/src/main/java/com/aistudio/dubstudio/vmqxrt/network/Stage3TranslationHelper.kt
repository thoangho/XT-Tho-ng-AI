package com.aistudio.dubstudio.vmqxrt.network

import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil

data class GlossaryEntry(
    val originalTerm: String,
    val vietnameseTerm: String,
    val category: String
) {
    companion object {
        const val CATEGORY_PROPER_NAME = "Tên riêng"
        const val CATEGORY_PLACE = "Địa danh"
        const val CATEGORY_LAW = "Tên luật"

        fun normalizeCategory(raw: String?): String {
            val cleaned = raw.orEmpty().trim().lowercase()
            return when {
                cleaned.contains("luật") || cleaned.contains("luat") || cleaned.contains("điều") || cleaned.contains("law") ->
                    CATEGORY_LAW
                cleaned.contains("địa") || cleaned.contains("dia") || cleaned.contains("place") || cleaned.contains("location") ->
                    CATEGORY_PLACE
                else -> CATEGORY_PROPER_NAME
            }
        }
    }
}

data class SoftenedTermChange(
    val originalTerm: String,
    val softenedTerm: String
)

data class Stage3LineMetrics(
    val lineCount: Int,
    val maxLineChars: Int,
    val wordCount: Int,
    val durationSec: Float,
    val wordsPerSecond: Float,
    val sourceNumbers: List<String>,
    val targetNumbers: List<String>,
    val missingNumbers: List<String>,
    val extraNumbers: List<String>
) {
    val hasNumberMismatch: Boolean
        get() = missingNumbers.isNotEmpty() || extraNumbers.isNotEmpty()

    val exceedsLineCount: Boolean
        get() = lineCount > Stage3TranslationHelper.MAX_LINES

    val exceedsLineLength: Boolean
        get() = maxLineChars > Stage3TranslationHelper.MAX_CHARS_PER_LINE

    val exceedsSpeechRate: Boolean
        get() = durationSec > 0f && wordCount > 3 && wordsPerSecond > Stage3TranslationHelper.MAX_WORDS_PER_SECOND

    val isWithinAllLimits: Boolean
        get() = !hasNumberMismatch && !exceedsLineCount && !exceedsLineLength && !exceedsSpeechRate
}

/**
 * Bộ kiểm tra & chuẩn hóa Giai đoạn 3 (Rexth):
 * - Rút gọn & ngắt dòng: tối đa 2 dòng, 30–35 ký tự/dòng, tốc độ đọc ~3 từ/giây.
 * - Quản lý Bảng thuật ngữ (Tên riêng, Địa danh, Tên luật).
 * - Ghi rõ từ gốc -> từ đã đổi khi làm mềm từ ngữ bạo lực.
 * - Đối chiếu số liệu (số người, ngày giờ, điều luật) để đảm bảo không bị đổi.
 */
object Stage3TranslationHelper {
    const val MAX_LINES = 2
    const val TARGET_CHARS_PER_LINE = 32
    const val MAX_CHARS_PER_LINE = 35
    const val TARGET_WORDS_PER_SECOND = 3.0f
    const val MAX_WORDS_PER_SECOND = 3.5f

    private val ARABIC_NUMBER_REGEX = Regex("\\d+(?:[.,]\\d+)?")
    private val CHINESE_QUANTIFIER_REGEX = Regex("([一二两三四五六七八九十百千]+)([人名位条岁年月日点万元])")

    fun serializeGlossary(entries: List<GlossaryEntry>): String {
        val arr = JSONArray()
        for (entry in entries) {
            if (entry.originalTerm.isBlank() || entry.vietnameseTerm.isBlank()) continue
            val obj = JSONObject()
            obj.put("original", entry.originalTerm.trim())
            obj.put("vietnamese", entry.vietnameseTerm.trim())
            obj.put("category", GlossaryEntry.normalizeCategory(entry.category))
            arr.put(obj)
        }
        return arr.toString()
    }

    fun parseGlossary(json: String?): List<GlossaryEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val list = mutableListOf<GlossaryEntry>()
            val seen = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val orig = obj.optString("original", "").trim()
                val vi = obj.optString("vietnamese", "").trim()
                val cat = GlossaryEntry.normalizeCategory(obj.optString("category", ""))
                if (orig.isNotBlank() && vi.isNotBlank() && seen.add(orig.lowercase())) {
                    list.add(GlossaryEntry(orig, vi, cat))
                }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun serializeSoftenedChanges(changes: List<SoftenedTermChange>): String {
        val arr = JSONArray()
        for (change in changes) {
            if (change.originalTerm.isBlank() || change.softenedTerm.isBlank()) continue
            val obj = JSONObject()
            obj.put("original", change.originalTerm.trim())
            obj.put("softened", change.softenedTerm.trim())
            arr.put(obj)
        }
        return arr.toString()
    }

    fun parseSoftenedChanges(json: String?): List<SoftenedTermChange> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val list = mutableListOf<SoftenedTermChange>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val orig = obj.optString("original", "").trim()
                val soft = obj.optString("softened", "").trim()
                if (orig.isNotBlank() && soft.isNotBlank()) {
                    list.add(SoftenedTermChange(orig, soft))
                }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Ngắt câu tiếng Việt thành tối đa 2 dòng cân đối, ưu tiên <= 35 ký tự/dòng.
     * Giữ nguyên ngắt dòng thủ công nếu người dùng đã chia hợp lệ (<= 2 dòng, <= 35 ký tự/dòng).
     */
    fun formatToMaxTwoLines(rawText: String, maxCharsPerLine: Int = MAX_CHARS_PER_LINE): String {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return ""

        val existingLines = cleaned.lines().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }
        if (existingLines.size <= MAX_LINES && existingLines.all { it.length <= maxCharsPerLine }) {
            return existingLines.joinToString("\n")
        }

        val singleLine = existingLines.joinToString(" ")
        if (singleLine.length <= maxCharsPerLine) {
            return singleLine
        }

        val words = singleLine.split(" ").filter { it.isNotEmpty() }
        if (words.size <= 1) return singleLine

        // Tìm điểm chia tốt nhất sao cho cả 2 dòng cân bằng và không vượt maxCharsPerLine nếu có thể
        var bestSplitIdx = -1
        var bestScore = Int.MAX_VALUE
        for (i in 1 until words.size) {
            val line1 = words.subList(0, i).joinToString(" ")
            val line2 = words.subList(i, words.size).joinToString(" ")
            val overflowPenalty = (line1.length - maxCharsPerLine).coerceAtLeast(0) * 100 +
                (line2.length - maxCharsPerLine).coerceAtLeast(0) * 100
            val balancePenalty = kotlin.math.abs(line1.length - line2.length)
            val score = overflowPenalty + balancePenalty
            if (score < bestScore) {
                bestScore = score
                bestSplitIdx = i
            }
        }

        return if (bestSplitIdx > 0) {
            val line1 = words.subList(0, bestSplitIdx).joinToString(" ")
            val line2 = words.subList(bestSplitIdx, words.size).joinToString(" ")
            "$line1\n$line2"
        } else {
            singleLine
        }
    }

    fun targetMaxWordsForDuration(durationMs: Long): Int {
        val seconds = (durationMs.coerceAtLeast(1000L)) / 1000f
        return ceil(seconds * TARGET_WORDS_PER_SECOND).toInt().coerceAtLeast(3)
    }

    fun countVietnameseWords(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        return trimmed.split(Regex("\\s+")).count { token ->
            token.any { ch -> ch.isLetterOrDigit() }
        }
    }

    /**
     * Trích xuất các con số rõ ràng để đối chiếu dữ kiện gốc -> bản dịch.
     * Hỗ trợ số Ả Rập (ví dụ: 5, 2026, 3.5) và số đếm tiếng Trung đứng trước lượng từ/đơn vị (ví dụ: 五人 -> 5).
     */
    fun extractVerificationNumbers(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val numbers = mutableListOf<String>()

        ARABIC_NUMBER_REGEX.findAll(text).forEach { match ->
            numbers.add(normalizeNumberToken(match.value))
        }

        CHINESE_QUANTIFIER_REGEX.findAll(text).forEach { match ->
            val chineseDigits = match.groupValues[1]
            parseSimpleChineseInteger(chineseDigits)?.let { value ->
                val str = value.toString()
                if (!numbers.contains(str)) {
                    numbers.add(str)
                }
            }
        }
        return numbers
    }

    private fun normalizeNumberToken(token: String): String {
        return token.replace(',', '.').trimStart('0').ifEmpty { "0" }
    }

    private fun parseSimpleChineseInteger(raw: String): Int? {
        val digitMap = mapOf(
            '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
            '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
        )
        if (raw.length == 1) {
            return if (raw[0] == '十') 10 else digitMap[raw[0]]
        }
        if (raw == "百") return 100
        if (raw == "千") return 1000
        // Hỗ trợ các số ghép đơn giản từ 11..99 dạng 十X hoặc X十Y
        if (raw.contains('十') && raw.length <= 3) {
            val parts = raw.split('十')
            if (parts.size == 2) {
                val tens = if (parts[0].isEmpty()) 1 else (digitMap[parts[0][0]] ?: return null)
                val ones = if (parts[1].isEmpty()) 0 else (digitMap[parts[1][0]] ?: return null)
                return tens * 10 + ones
            }
        }
        return null
    }

    fun analyzeSegmentQuality(segment: SubtitleSegment): Stage3LineMetrics {
        val vi = segment.vietnameseText.trim()
        val lines = if (vi.isEmpty()) emptyList() else vi.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val maxLineChars = lines.maxOfOrNull { it.length } ?: 0
        val wordCount = countVietnameseWords(vi)
        val durationSec = (segment.durationMs.coerceAtLeast(0L)) / 1000f
        val wps = if (durationSec > 0f) wordCount / durationSec else 0f

        val srcNums = extractVerificationNumbers(segment.originalChinese)
        val dstNums = extractVerificationNumbers(vi)

        val missing = mutableListOf<String>()
        val dstCounts = dstNums.groupingBy { it }.eachCount().toMutableMap()
        for (n in srcNums) {
            val remaining = dstCounts[n] ?: 0
            if (remaining > 0) {
                dstCounts[n] = remaining - 1
            } else {
                missing.add(n)
            }
        }

        val extra = mutableListOf<String>()
        if (vi.isNotBlank()) {
            val srcCounts = srcNums.groupingBy { it }.eachCount().toMutableMap()
            for (n in dstNums) {
                val remaining = srcCounts[n] ?: 0
                if (remaining > 0) {
                    srcCounts[n] = remaining - 1
                } else {
                    extra.add(n)
                }
            }
        }

        return Stage3LineMetrics(
            lineCount = lines.size,
            maxLineChars = maxLineChars,
            wordCount = wordCount,
            durationSec = durationSec,
            wordsPerSecond = wps,
            sourceNumbers = srcNums,
            targetNumbers = dstNums,
            missingNumbers = missing,
            extraNumbers = extra
        )
    }

    fun normalizeProofreadText(raw: String): String {
        val collapsedLines = raw.trim()
            .lines()
            .map { line ->
                line.trim()
                    .replace(Regex("\\s+"), " ")
                    .replace(Regex("\\s+([,.!?;:])"), "$1")
            }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        return formatToMaxTwoLines(collapsedLines, MAX_CHARS_PER_LINE)
    }
}

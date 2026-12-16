package com.aistudio.dubstudio.vmqxrt.model

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * SubtitleSegment - Mô hình dữ liệu phân đoạn phụ đề tiêu chuẩn
 * Thuộc package chuẩn: com.aistudio.dubstudio.vmqxrt.model
 */
@Entity(tableName = "subtitle_segments")
data class SubtitleSegment(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val projectId: String = "",
    val indexNumber: Int = 0,
    val startTimeMs: Long = 0L,
    val endTimeMs: Long = 0L,
    val originalChinese: String = "",
    val vietnameseText: String = "",
    val isEdited: Boolean = false,
    val isApproved: Boolean = true,
    val audioPath: String? = null,
    val textType: String = TEXT_TYPE_SUBTITLE,
    val extractionSource: String = SOURCE_AUDIO,
    val softenedChangesJson: String = ""
) {
    val durationMs: Long
        get() = (endTimeMs - startTimeMs).coerceAtLeast(0)

    val startTimeFormatted: String
        get() = formatTimestamp(startTimeMs)

    val endTimeFormatted: String
        get() = formatTimestamp(endTimeMs)

    val shortTimeRangeFormatted: String
        get() = "${formatShortSeconds(startTimeMs)} - ${formatShortSeconds(endTimeMs)}"

    val hasUnclearText: Boolean
        get() = originalChinese.contains("[?]")

    companion object {
        const val TEXT_TYPE_SUBTITLE = "phụ đề"
        const val TEXT_TYPE_TITLE = "tiêu đề"
        const val TEXT_TYPE_DATETIME = "ngày giờ"
        const val TEXT_TYPE_CAPTION = "chú thích"

        val ALL_TEXT_TYPES = listOf(
            TEXT_TYPE_SUBTITLE,
            TEXT_TYPE_TITLE,
            TEXT_TYPE_DATETIME,
            TEXT_TYPE_CAPTION
        )

        const val SOURCE_VISUAL = "Hình ảnh"
        const val SOURCE_AUDIO = "Giọng nói"
        const val SOURCE_BOTH = "Hình + Giọng"
        const val SOURCE_MANUAL = "Thủ công"

        fun normalizeTextType(raw: String?): String {
            val cleaned = raw.orEmpty().trim().lowercase()
            return when {
                cleaned.contains("tiêu đề") || cleaned.contains("tieu de") || cleaned == "title" || cleaned == "headline" ->
                    TEXT_TYPE_TITLE
                cleaned.contains("ngày") || cleaned.contains("giờ") || cleaned.contains("ngay") || cleaned.contains("time") || cleaned == "date" || cleaned == "datetime" ->
                    TEXT_TYPE_DATETIME
                cleaned.contains("chú thích") || cleaned.contains("chu thich") || cleaned == "caption" || cleaned == "note" || cleaned == "label" ->
                    TEXT_TYPE_CAPTION
                else -> TEXT_TYPE_SUBTITLE
            }
        }

        fun formatShortSeconds(ms: Long): String {
            val totalSeconds = (ms.coerceAtLeast(0L)) / 1000L
            val minutes = totalSeconds / 60L
            val seconds = totalSeconds % 60L
            return String.format("%02d:%02d", minutes, seconds)
        }

        fun formatTimestamp(ms: Long): String {
            val totalSeconds = ms / 1000
            val minutes = totalSeconds / 60
            val seconds = totalSeconds % 60
            val millis = ms % 1000
            return String.format("%02d:%02d.%02d", minutes, seconds, millis / 10)
        }

        fun formatSrtTimestamp(ms: Long): String {
            val totalSeconds = ms / 1000
            val hours = totalSeconds / 3600
            val minutes = (totalSeconds % 3600) / 60
            val seconds = totalSeconds % 60
            val millis = ms % 1000
            return String.format("%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
        }
    }
}

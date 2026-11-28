package com.aistudio.dubstudio.vmqxrt.ui.adapter

import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * SubtitleAdapter - Quản lý và điều phối danh sách phân đoạn phụ đề (STT & Dịch thuật)
 * Chuẩn package: com.aistudio.dubstudio.vmqxrt.ui.adapter
 * Đọc đúng các thuộc tính: seg.startTimeMs, seg.endTimeMs, seg.originalChinese, seg.vietnameseText
 */
class SubtitleAdapter(
    var onItemClick: ((SubtitleSegment) -> Unit)? = null,
    var onItemEdit: ((SubtitleSegment, String) -> Unit)? = null
) {
    private val _itemsFlow = MutableStateFlow<List<SubtitleSegment>>(emptyList())
    val itemsFlow: StateFlow<List<SubtitleSegment>> = _itemsFlow.asStateFlow()

    val currentList: List<SubtitleSegment>
        get() = _itemsFlow.value

    /**
     * Cập nhật danh sách phụ đề lên UI (tương thích cú pháp ListAdapter)
     */
    fun submitList(list: List<SubtitleSegment>?) {
        _itemsFlow.value = list ?: emptyList()
    }

    fun getItem(position: Int): SubtitleSegment? = _itemsFlow.value.getOrNull(position)

    fun getItemCount(): Int = _itemsFlow.value.size

    /**
     * Bóc tách và định dạng thuộc tính hiển thị:
     * - seg.startTimeMs, seg.endTimeMs
     * - seg.originalChinese
     * - seg.vietnameseText
     */
    fun getDisplayEntry(seg: SubtitleSegment): SubtitleDisplayEntry {
        val startStr = SubtitleSegment.formatTimestamp(seg.startTimeMs)
        val endStr = SubtitleSegment.formatTimestamp(seg.endTimeMs)
        return SubtitleDisplayEntry(
            id = seg.id,
            indexNumber = seg.indexNumber,
            timeRange = "#${seg.indexNumber} [$startStr -> $endStr]",
            originalChinese = seg.originalChinese,
            vietnameseText = seg.vietnameseText
        )
    }

    data class SubtitleDisplayEntry(
        val id: Long,
        val indexNumber: Int,
        val timeRange: String,
        val originalChinese: String,
        val vietnameseText: String
    )
}

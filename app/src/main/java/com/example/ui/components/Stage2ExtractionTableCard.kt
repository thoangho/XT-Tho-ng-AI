package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBgDark
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioGreen
import com.example.ui.theme.StudioPurple
import com.example.ui.theme.StudioPurpleLight
import com.example.ui.theme.StudioRed
import com.example.ui.theme.StudioSurfaceCard

/**
 * Bảng kết quả Giai đoạn 2:
 * Mốc thời gian | Loại chữ (phụ đề / tiêu đề / ngày giờ / chú thích) | Chữ gốc
 * Chữ không rõ được ghi rõ [?] và tô nổi để người dùng đối chiếu.
 */
@Composable
fun Stage2ExtractionTableCard(
    segments: List<SubtitleSegment>,
    currentTimeMs: Long,
    onSeekTo: (Long) -> Unit,
    onUpdateOriginalText: (Long, String) -> Unit,
    onCycleTextType: (Long, String) -> Unit,
    onDeleteSegment: (SubtitleSegment) -> Unit,
    onRescanClick: () -> Unit,
    onOpenRoiSelectorTab: () -> Unit,
    onStartStage3Translation: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var selectedFilter by remember { mutableStateOf("ALL") }

    val subtitleCount = remember(segments) { segments.count { it.textType == SubtitleSegment.TEXT_TYPE_SUBTITLE } }
    val titleCount = remember(segments) { segments.count { it.textType == SubtitleSegment.TEXT_TYPE_TITLE } }
    val dateTimeCount = remember(segments) { segments.count { it.textType == SubtitleSegment.TEXT_TYPE_DATETIME } }
    val captionCount = remember(segments) { segments.count { it.textType == SubtitleSegment.TEXT_TYPE_CAPTION } }
    val unclearCount = remember(segments) { segments.count { it.hasUnclearText } }

    val filteredSegments = remember(segments, selectedFilter) {
        when (selectedFilter) {
            SubtitleSegment.TEXT_TYPE_SUBTITLE,
            SubtitleSegment.TEXT_TYPE_TITLE,
            SubtitleSegment.TEXT_TYPE_DATETIME,
            SubtitleSegment.TEXT_TYPE_CAPTION -> segments.filter { it.textType == selectedFilter }
            "UNCLEAR" -> segments.filter { it.hasUnclearText }
            else -> segments
        }
    }

    if (segments.isEmpty()) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .testTag("stage2_empty_table_card"),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
            border = BorderStroke(1.dp, StudioBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.TableChart,
                    contentDescription = null,
                    tint = StudioCyan,
                    modifier = Modifier.size(30.dp)
                )
                Text(
                    text = "Chưa có bảng chữ gốc",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Hãy khoanh vùng phụ đề gốc trên khung hình mẫu rồi bấm Quét chữ & Giọng nói để tạo bảng.",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenRoiSelectorTab,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, StudioCyan),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioCyan),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.CropFree, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Khoanh vùng", fontSize = 12.sp)
                    }
                    Button(
                        onClick = onRescanClick,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = StudioPurple, contentColor = Color.White),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Quét ngay", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        return
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("stage2_extraction_table"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header + Action
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bảng chữ gốc đã quét (${segments.size})",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Chạm mốc giờ để xem • Chạm loại chữ để đổi • [?] là chữ chưa rõ",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 11.sp
                    )
                }

                OutlinedButton(
                    onClick = onRescanClick,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, StudioCyan.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioCyan),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text("Quét lại", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Stage2FilterChip(
                    selected = selectedFilter == "ALL",
                    label = "Tất cả (${segments.size})",
                    selectedColor = StudioCyan,
                    onClick = { selectedFilter = "ALL" }
                )
                Stage2FilterChip(
                    selected = selectedFilter == SubtitleSegment.TEXT_TYPE_SUBTITLE,
                    label = "phụ đề ($subtitleCount)",
                    selectedColor = StudioCyan,
                    onClick = { selectedFilter = SubtitleSegment.TEXT_TYPE_SUBTITLE }
                )
                Stage2FilterChip(
                    selected = selectedFilter == SubtitleSegment.TEXT_TYPE_TITLE,
                    label = "tiêu đề ($titleCount)",
                    selectedColor = StudioPurpleLight,
                    onClick = { selectedFilter = SubtitleSegment.TEXT_TYPE_TITLE }
                )
                Stage2FilterChip(
                    selected = selectedFilter == SubtitleSegment.TEXT_TYPE_DATETIME,
                    label = "ngày giờ ($dateTimeCount)",
                    selectedColor = StudioAmber,
                    onClick = { selectedFilter = SubtitleSegment.TEXT_TYPE_DATETIME }
                )
                Stage2FilterChip(
                    selected = selectedFilter == SubtitleSegment.TEXT_TYPE_CAPTION,
                    label = "chú thích ($captionCount)",
                    selectedColor = StudioGreen,
                    onClick = { selectedFilter = SubtitleSegment.TEXT_TYPE_CAPTION }
                )
                if (unclearCount > 0) {
                    Stage2FilterChip(
                        selected = selectedFilter == "UNCLEAR",
                        label = "[?] Chưa rõ ($unclearCount)",
                        selectedColor = StudioRed,
                        onClick = { selectedFilter = "UNCLEAR" }
                    )
                }
            }

            // Table Column Header: Mốc thời gian | Loại chữ | Chữ gốc
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0D1426))
                    .border(1.dp, StudioBorder, RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .testTag("stage2_extraction_table_header"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Mốc thời gian",
                    color = StudioCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(0.27f)
                )
                Text(
                    text = "Loại chữ",
                    color = StudioCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(0.24f)
                )
                Text(
                    text = "Chữ gốc",
                    color = StudioCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(0.49f)
                )
            }

            // Table Rows
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                filteredSegments.forEachIndexed { idx, seg ->
                    val isActive = currentTimeMs in seg.startTimeMs..seg.endTimeMs
                    Stage2TableRow(
                        index = idx + 1,
                        segment = seg,
                        isActive = isActive,
                        onSeek = { onSeekTo(seg.startTimeMs) },
                        onCycleType = {
                            val types = SubtitleSegment.ALL_TEXT_TYPES
                            val currentIdx = types.indexOf(seg.textType).coerceAtLeast(0)
                            val nextType = types[(currentIdx + 1) % types.size]
                            onCycleTextType(seg.id, nextType)
                        },
                        onUpdateText = { onUpdateOriginalText(seg.id, it) },
                        onDelete = { onDeleteSegment(seg) }
                    )
                    if (idx < filteredSegments.lastIndex) {
                        HorizontalDivider(color = StudioBorder.copy(alpha = 0.4f), thickness = 0.5.dp)
                    }
                }
            }

            if (onStartStage3Translation != null) {
                Button(
                    onClick = onStartStage3Translation,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudioPurple,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                        .heightIn(min = 48.dp)
                        .testTag("start_stage3_translation_button")
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Dịch, Làm mềm & Duyệt (Bước 3)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun Stage2FilterChip(
    selected: Boolean,
    label: String,
    selectedColor: Color,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = selectedColor,
            selectedLabelColor = if (selectedColor == StudioRed) Color.White else StudioBgDark
        )
    )
}

@Composable
private fun Stage2TableRow(
    index: Int,
    segment: SubtitleSegment,
    isActive: Boolean,
    onSeek: () -> Unit,
    onCycleType: () -> Unit,
    onUpdateText: (String) -> Unit,
    onDelete: () -> Unit
) {
    var isEditing by remember { mutableStateOf(false) }
    var draftText by remember(segment.id, segment.originalChinese) { mutableStateOf(segment.originalChinese) }

    val typeColor = when (segment.textType) {
        SubtitleSegment.TEXT_TYPE_TITLE -> StudioPurpleLight
        SubtitleSegment.TEXT_TYPE_DATETIME -> StudioAmber
        SubtitleSegment.TEXT_TYPE_CAPTION -> StudioGreen
        else -> StudioCyan
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isActive) Color(0xFF1A2842) else Color(0xFF0C1220))
            .border(
                width = if (isActive) 1.2.dp else 0.6.dp,
                color = if (isActive) StudioCyan else StudioBorder.copy(alpha = 0.7f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .testTag("stage2_row_$index")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Col 1: Mốc thời gian
            Column(
                modifier = Modifier
                    .weight(0.27f)
                    .clickable { onSeek() },
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Xem mốc ${segment.shortTimeRangeFormatted}",
                        tint = StudioCyan,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = segment.shortTimeRangeFormatted,
                        color = StudioCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    text = segment.extractionSource,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 9.sp
                )
            }

            // Col 2: Loại chữ
            Box(modifier = Modifier.weight(0.24f)) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = typeColor.copy(alpha = 0.16f),
                    border = BorderStroke(0.8.dp, typeColor.copy(alpha = 0.75f)),
                    modifier = Modifier
                        .clickable { onCycleType() }
                        .testTag("stage2_type_chip_$index")
                ) {
                    Text(
                        text = segment.textType,
                        color = typeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }

            // Col 3: Chữ gốc
            Column(
                modifier = Modifier.weight(0.49f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isEditing) {
                    OutlinedTextField(
                        value = draftText,
                        onValueChange = {
                            draftText = it
                            onUpdateText(it)
                        },
                        textStyle = TextStyle(color = Color(0xFFFFEB3B), fontSize = 12.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = StudioCyan,
                            unfocusedBorderColor = StudioBorder
                        ),
                        singleLine = false,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        IconButton(onClick = { isEditing = false }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Check, contentDescription = "Lưu chữ gốc", tint = StudioGreen, modifier = Modifier.size(16.dp))
                        }
                    }
                } else {
                    Text(
                        text = highlightUnknownMarkers(segment.originalChinese),
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { isEditing = true },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Sửa chữ gốc",
                                tint = StudioCyan,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Xóa dòng",
                                tint = StudioRed.copy(alpha = 0.85f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun highlightUnknownMarkers(text: String): AnnotatedString = buildAnnotatedString {
    val token = "[?]"
    var cursor = 0
    while (cursor < text.length) {
        val found = text.indexOf(token, startIndex = cursor)
        if (found == -1) {
            withStyle(SpanStyle(color = Color(0xFFFFEB3B), fontWeight = FontWeight.Medium)) {
                append(text.substring(cursor))
            }
            break
        }
        if (found > cursor) {
            withStyle(SpanStyle(color = Color(0xFFFFEB3B), fontWeight = FontWeight.Medium)) {
                append(text.substring(cursor, found))
            }
        }
        withStyle(
            SpanStyle(
                color = Color(0xFFFF5252),
                background = Color(0xFF4A151B),
                fontWeight = FontWeight.ExtraBold
            )
        ) {
            append(token)
        }
        cursor = found + token.length
    }
}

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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WrapText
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry
import com.aistudio.dubstudio.vmqxrt.network.SoftenedTermChange
import com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper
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
 * Màn hình Duyệt bản dịch Giai đoạn 3 (Rexth):
 * 1. Bảng thuật ngữ thống nhất (Tên riêng, Địa danh, Tên luật)
 * 2. Hiển thị rõ từ đã làm mềm: từ gốc -> từ đã đổi
 * 3. Bộ đếm trực tiếp: <= 2 dòng, <= 35 ký tự/dòng, ~3 từ/giây, đối chiếu số liệu
 * 4. Sửa từng dòng & bấm "Duyệt" trước khi mở khóa sang bước Lồng tiếng
 */
@Composable
fun Stage3ReviewCard(
    segments: List<SubtitleSegment>,
    glossary: List<GlossaryEntry>,
    currentTimeMs: Long,
    onRunStage3Translation: () -> Unit,
    onGoToStage2Table: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onUpdateVietnameseText: (Long, String) -> Unit,
    onAutoWrapTwoLines: (Long) -> Unit,
    onToggleRowApproval: (Long) -> Unit,
    onApproveAllRows: () -> Unit,
    onProceedToVoiceStep: () -> Unit,
    onAddGlossaryEntry: (String, String, String) -> Unit,
    onRemoveGlossaryEntry: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (segments.isEmpty()) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .testTag("stage3_empty_card"),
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
                    imageVector = Icons.Default.Translate,
                    contentDescription = null,
                    tint = StudioCyan,
                    modifier = Modifier.size(30.dp)
                )
                Text(
                    text = "Chưa có dữ liệu để duyệt dịch",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Hãy quay lại tab Bảng gốc để quét chữ trên hình & giọng nói trước, sau đó bấm Dịch & Làm mềm.",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
                OutlinedButton(
                    onClick = onGoToStage2Table,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, StudioCyan),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioCyan),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Mở Bảng gốc", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }

    var glossaryExpanded by remember(glossary.size) { mutableStateOf(true) }
    var newOrigTerm by remember { mutableStateOf("") }
    var newViTerm by remember { mutableStateOf("") }
    var newCategory by remember { mutableStateOf(GlossaryEntry.CATEGORY_PROPER_NAME) }

    val rowMetrics = remember(segments) {
        segments.associate { seg -> seg.id to Stage3TranslationHelper.analyzeSegmentQuality(seg) }
    }
    val rowSoftened = remember(segments) {
        segments.associate { seg -> seg.id to Stage3TranslationHelper.parseSoftenedChanges(seg.softenedChangesJson) }
    }

    val approvedCount = remember(segments) {
        segments.count { it.isApproved && it.vietnameseText.isNotBlank() }
    }
    val mismatchCount = remember(rowMetrics) {
        rowMetrics.values.count { it.hasNumberMismatch }
    }
    val blankCount = remember(segments) {
        segments.count { it.vietnameseText.isBlank() }
    }
    val softenedRowsCount = remember(rowSoftened) {
        rowSoftened.values.count { it.isNotEmpty() }
    }
    val allApproved = segments.isNotEmpty() && approvedCount == segments.size && mismatchCount == 0 && blankCount == 0

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("stage3_review_container"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Header & Run Stage 3 AI CTA
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
            border = BorderStroke(1.dp, StudioBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Duyệt bản dịch (Giai đoạn 3)",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Sửa từng dòng • Bấm Duyệt mới sang bước lồng tiếng",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 11.sp
                        )
                    }
                    Button(
                        onClick = onRunStage3Translation,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioPurple,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 42.dp)
                            .testTag("stage3_run_ai_button")
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (blankCount == segments.size) "Dịch & Làm mềm" else "Dịch lại AI",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Summary status pills
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusMetricPill(
                        label = "Đã duyệt: $approvedCount/${segments.size}",
                        color = if (allApproved) StudioGreen else StudioCyan
                    )
                    StatusMetricPill(
                        label = "Thuật ngữ: ${glossary.size}",
                        color = StudioPurpleLight
                    )
                    StatusMetricPill(
                        label = "Làm mềm: $softenedRowsCount dòng",
                        color = StudioAmber
                    )
                    StatusMetricPill(
                        label = if (mismatchCount > 0) "Lệch số: $mismatchCount dòng" else "Số liệu: Khớp",
                        color = if (mismatchCount > 0) StudioRed else StudioGreen
                    )
                }

                if (mismatchCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = StudioRed.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, StudioRed.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = StudioRed, modifier = Modifier.size(18.dp))
                            Text(
                                text = "Có $mismatchCount dòng bị thay đổi con số so với bản gốc. Hãy sửa đúng số liệu trước khi bấm Duyệt.",
                                color = Color(0xFFFFCDD2),
                                fontSize = 11.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }

        // 2. Bảng thuật ngữ thống nhất (Tên riêng, Địa danh, Tên luật)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("stage3_glossary_card"),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
            border = BorderStroke(1.dp, StudioPurpleLight.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { glossaryExpanded = !glossaryExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Bảng thuật ngữ thống nhất (${glossary.size})",
                            color = StudioPurpleLight,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Tên riêng • Địa danh • Tên luật dùng xuyên suốt video",
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 11.sp
                        )
                    }
                    Icon(
                        imageVector = if (glossaryExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = "Mở hoặc thu gọn bảng thuật ngữ",
                        tint = StudioPurpleLight
                    )
                }

                if (glossaryExpanded) {
                    if (glossary.isEmpty()) {
                        Text(
                            text = "Chưa có thuật ngữ nào. Bấm \"Dịch & Làm mềm\" để tự trích xuất hoặc thêm thủ công bên dưới.",
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 11.sp
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            glossary.forEach { entry ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF0E1526))
                                        .border(0.7.dp, StudioBorder, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = StudioPurple.copy(alpha = 0.25f)
                                    ) {
                                        Text(
                                            text = entry.category,
                                            color = StudioPurpleLight,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text(
                                        text = "${entry.originalTerm} ➔ ${entry.vietnameseTerm}",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onRemoveGlossaryEntry(entry.originalTerm) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Xóa thuật ngữ",
                                            tint = StudioRed.copy(alpha = 0.8f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = StudioBorder.copy(alpha = 0.5f), thickness = 0.7.dp)

                    // Add custom glossary entry
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            GlossaryEntry.CATEGORY_PROPER_NAME,
                            GlossaryEntry.CATEGORY_PLACE,
                            GlossaryEntry.CATEGORY_LAW
                        ).forEach { cat ->
                            FilterChip(
                                selected = newCategory == cat,
                                onClick = { newCategory = cat },
                                label = { Text(cat, fontSize = 10.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = StudioPurple,
                                    selectedLabelColor = Color.White
                                )
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newOrigTerm,
                            onValueChange = { newOrigTerm = it },
                            placeholder = { Text("Từ gốc", fontSize = 11.sp) },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 11.sp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = StudioCyan,
                                unfocusedBorderColor = StudioBorder
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = newViTerm,
                            onValueChange = { newViTerm = it },
                            placeholder = { Text("Dịch thống nhất", fontSize = 11.sp) },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 11.sp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = StudioCyan,
                                unfocusedBorderColor = StudioBorder
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                if (newOrigTerm.isNotBlank() && newViTerm.isNotBlank()) {
                                    onAddGlossaryEntry(newOrigTerm, newViTerm, newCategory)
                                    newOrigTerm = ""
                                    newViTerm = ""
                                }
                            },
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(StudioCyan.copy(alpha = 0.2f))
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Thêm thuật ngữ", tint = StudioCyan)
                        }
                    }
                }
            }
        }

        // 3. Danh sách từng dòng duyệt
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
            border = BorderStroke(1.dp, StudioBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Kiểm tra & Duyệt từng dòng (${segments.size})",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )

                segments.forEachIndexed { idx, seg ->
                    val rowIndex = idx + 1
                    val metrics = rowMetrics[seg.id] ?: Stage3TranslationHelper.analyzeSegmentQuality(seg)
                    val softenedList = rowSoftened[seg.id].orEmpty()
                    val isActive = currentTimeMs in seg.startTimeMs..seg.endTimeMs

                    Stage3ReviewRowItem(
                        rowIndex = rowIndex,
                        segment = seg,
                        metrics = metrics,
                        softenedChanges = softenedList,
                        isActive = isActive,
                        onSeek = { onSeekTo(seg.startTimeMs) },
                        onTextChange = { newText -> onUpdateVietnameseText(seg.id, newText) },
                        onAutoWrap = { onAutoWrapTwoLines(seg.id) },
                        onToggleApproval = { onToggleRowApproval(seg.id) }
                    )
                }

                // 4. Bottom Approval & Proceed Gate
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!allApproved) {
                        OutlinedButton(
                            onClick = onApproveAllRows,
                            enabled = mismatchCount == 0 && blankCount == 0,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (mismatchCount == 0 && blankCount == 0) StudioCyan else StudioBorder
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioCyan),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("stage3_approve_all_button")
                        ) {
                            Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Duyệt cả bảng ($approvedCount/${segments.size})",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Button(
                        onClick = onProceedToVoiceStep,
                        enabled = allApproved,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioGreen,
                            contentColor = StudioBgDark,
                            disabledContainerColor = StudioBorder.copy(alpha = 0.45f),
                            disabledContentColor = Color.White.copy(alpha = 0.55f)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("stage3_proceed_to_voice_button")
                    ) {
                        Text(
                            text = if (allApproved) {
                                "Đã duyệt xong • Sang chọn giọng"
                            } else {
                                "Cần duyệt đủ ${segments.size - approvedCount} dòng nữa để đi tiếp"
                            },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Stage3ReviewRowItem(
    rowIndex: Int,
    segment: SubtitleSegment,
    metrics: com.aistudio.dubstudio.vmqxrt.network.Stage3LineMetrics,
    softenedChanges: List<SoftenedTermChange>,
    isActive: Boolean,
    onSeek: () -> Unit,
    onTextChange: (String) -> Unit,
    onAutoWrap: () -> Unit,
    onToggleApproval: () -> Unit
) {
    var draftVi by remember(segment.id, segment.vietnameseText) { mutableStateOf(segment.vietnameseText) }

    val borderColor = when {
        metrics.hasNumberMismatch -> StudioRed
        segment.isApproved -> StudioGreen.copy(alpha = 0.85f)
        isActive -> StudioCyan
        else -> StudioBorder
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isActive) Color(0xFF17253E) else Color(0xFF0C1220))
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .padding(10.dp)
            .testTag("stage3_row_$rowIndex"),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        // Row header: timestamp + textType + approved pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.clickable { onSeek() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = "Xem video tại mốc", tint = StudioCyan, modifier = Modifier.size(14.dp))
                Text(
                    text = "#$rowIndex • ${segment.shortTimeRangeFormatted}",
                    color = StudioCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = StudioPurple.copy(alpha = 0.25f)
                ) {
                    Text(
                        text = segment.textType,
                        color = StudioPurpleLight,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (segment.isApproved) StudioGreen.copy(alpha = 0.18f) else StudioAmber.copy(alpha = 0.16f)
            ) {
                Text(
                    text = if (segment.isApproved) "Đã duyệt" else "Chờ duyệt",
                    color = if (segment.isApproved) StudioGreen else StudioAmber,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        // Original Chinese line
        Text(
            text = "Gốc: ${segment.originalChinese}",
            color = Color(0xFFFFEB3B).copy(alpha = 0.9f),
            fontSize = 11.sp,
            lineHeight = 16.sp
        )

        // Softened changes audit badge (từ gốc -> từ đã đổi)
        if (softenedChanges.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = StudioAmber.copy(alpha = 0.12f),
                border = BorderStroke(0.8.dp, StudioAmber.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("stage3_softened_$rowIndex")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Làm mềm từ ngữ (giữ đúng sự thật):",
                        color = StudioAmber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                    softenedChanges.forEach { pair ->
                        Text(
                            text = "• \"${pair.originalTerm}\" ➔ \"${pair.softenedTerm}\"",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Editable Vietnamese field
        OutlinedTextField(
            value = draftVi,
            onValueChange = {
                draftVi = it
                onTextChange(it)
            },
            label = { Text("Bản dịch tiếng Việt (tối đa 2 dòng, ~30–35 ký tự/dòng)", fontSize = 10.sp) },
            textStyle = TextStyle(color = Color.White, fontSize = 13.sp, lineHeight = 18.sp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = if (metrics.hasNumberMismatch) StudioRed else StudioCyan,
                unfocusedBorderColor = StudioBorder
            ),
            minLines = 1,
            maxLines = 4,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("stage3_input_$rowIndex")
        )

        // Metrics row: lines, chars/line, speech rate (~3 words/sec)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusMetricPill(
                label = "Dòng: ${metrics.lineCount}/2",
                color = if (metrics.exceedsLineCount) StudioRed else StudioGreen
            )
            StatusMetricPill(
                label = "Dài: ${metrics.maxLineChars}/35 ký tự",
                color = if (metrics.exceedsLineLength) StudioAmber else StudioGreen
            )
            StatusMetricPill(
                label = "Tốc độ: ${"%.1f".format(metrics.wordsPerSecond)} từ/giây",
                color = if (metrics.exceedsSpeechRate) StudioAmber else StudioCyan
            )
        }

        // Numeric integrity check
        if (metrics.hasNumberMismatch) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = StudioRed.copy(alpha = 0.16f),
                border = BorderStroke(0.8.dp, StudioRed.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("stage3_number_warning_$rowIndex")
            ) {
                Text(
                    text = "⚠️ Số liệu không khớp! Gốc: [${metrics.sourceNumbers.joinToString(", ")}] • Bản dịch: [${metrics.targetNumbers.joinToString(", ")}]",
                    color = Color(0xFFFFCDD2),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        } else if (metrics.sourceNumbers.isNotEmpty()) {
            Text(
                text = "✓ Số liệu giữ nguyên: ${metrics.sourceNumbers.joinToString(", ")}",
                color = StudioGreen,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            )
        }

        // Row action bar: Auto wrap + Approve button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (metrics.exceedsLineCount || metrics.exceedsLineLength) {
                OutlinedButton(
                    onClick = onAutoWrap,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(0.8.dp, StudioAmber),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioAmber),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Icon(Icons.Default.WrapText, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Ngắt 2 dòng", fontSize = 11.sp)
                }
            }

            Spacer(Modifier.weight(1f))

            Button(
                onClick = onToggleApproval,
                enabled = segment.vietnameseText.isNotBlank() && !metrics.hasNumberMismatch,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (segment.isApproved) StudioGreen else StudioCyan,
                    contentColor = StudioBgDark,
                    disabledContainerColor = StudioBorder.copy(alpha = 0.4f),
                    disabledContentColor = Color.White.copy(alpha = 0.5f)
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier
                    .heightIn(min = 42.dp)
                    .testTag("stage3_approve_row_$rowIndex")
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (segment.isApproved) "Đã duyệt" else "Duyệt",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun StatusMetricPill(
    label: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(0.6.dp, color.copy(alpha = 0.55f))
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
        )
    }
}

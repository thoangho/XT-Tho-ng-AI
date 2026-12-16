package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.example.data.model.AspectRatio
import com.example.data.model.SubtitleRoi
import com.example.data.model.VideoProject
import com.example.data.video.VideoFrameExtractor
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBgDark
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioPurple
import com.example.ui.theme.StudioSurfaceCard
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private enum class RoiDragMode {
    NONE,
    DRAW_NEW,
    MOVE_BOX,
    RESIZE_TOP_LEFT,
    RESIZE_TOP_RIGHT,
    RESIZE_BOTTOM_LEFT,
    RESIZE_BOTTOM_RIGHT
}

/**
 * Khung chọn vùng phụ đề gốc (ROI):
 * - Hiển thị khung hình mẫu trích xuất từ video MP4.
 * - Người dùng chạm và kéo ngón tay vẽ/chỉnh hình chữ nhật khoanh vùng phụ đề gốc.
 * - Cho phép chọn giây mẫu bất kỳ để thấy rõ dòng phụ đề gốc.
 */
@Composable
fun SubtitleRoiFrameSelectorCard(
    project: VideoProject,
    roi: SubtitleRoi,
    isProcessing: Boolean,
    onRoiChange: (SubtitleRoi) -> Unit,
    onStartExtraction: () -> Unit,
    modifier: Modifier = Modifier,
    overrideSampleBitmap: Bitmap? = null
) {
    val normRoi = remember(roi) { roi.normalized() }
    val safeDurationMs = project.durationMs.coerceAtLeast(1000L)
    var sampleTimestampMs by remember(project.id) {
        mutableLongStateOf((safeDurationMs / 4L).coerceIn(0L, min(3000L, safeDurationMs)))
    }
    var sampleBitmap by remember(project.id) { mutableStateOf<Bitmap?>(overrideSampleBitmap) }

    val localVideoPath = remember(project.videoUri) {
        val raw = when {
            project.videoUri.startsWith("file://") -> project.videoUri.removePrefix("file://")
            project.videoUri.startsWith("/") -> project.videoUri
            else -> null
        }
        raw?.takeIf { File(it).exists() && File(it).length() > 1024L }
    }

    LaunchedEffect(localVideoPath, sampleTimestampMs, overrideSampleBitmap) {
        if (overrideSampleBitmap != null) {
            sampleBitmap = overrideSampleBitmap
        } else if (localVideoPath != null) {
            val extracted = VideoFrameExtractor.extractFrame(localVideoPath, sampleTimestampMs)
            if (extracted != null) {
                sampleBitmap = extracted
            }
        }
    }

    val frameAspectRatio = remember(sampleBitmap, project.aspectRatio) {
        val bm = sampleBitmap
        if (bm != null && bm.width > 0 && bm.height > 0) {
            (bm.width.toFloat() / bm.height.toFloat()).coerceIn(0.45f, 2.2f)
        } else {
            when (project.aspectRatio) {
                AspectRatio.VERTICAL_9_16 -> 9f / 16f
                AspectRatio.HORIZONTAL_16_9 -> 16f / 9f
                AspectRatio.SQUARE_1_1 -> 1f
            }
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("roi_selector_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = StudioSurfaceCard),
        border = BorderStroke(1.dp, StudioBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CropFree,
                        contentDescription = "Khoanh vùng phụ đề gốc",
                        tint = StudioCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Khoanh vùng phụ đề gốc",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = StudioCyan.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = "${normRoi.widthPercent}% × ${normRoi.heightPercent}%",
                        color = StudioCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = "Kéo ngón tay trên khung hình mẫu để vẽ hình chữ nhật khoanh vùng phụ đề gốc, rồi bấm Quét.",
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 12.sp,
                lineHeight = 17.sp
            )

            // Interactive Sample Frame + Draggable Rectangle Overlay
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 210.dp, max = 330.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0A0F1D))
                    .border(1.dp, StudioBorder, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                var activeRoi by remember(normRoi) { mutableStateOf(normRoi) }
                var dragMode by remember { mutableStateOf(RoiDragMode.NONE) }
                var dragAnchor by remember { mutableStateOf(Offset.Zero) }
                var dragInitialRoi by remember { mutableStateOf(normRoi) }

                BoxWithConstraints(
                    modifier = Modifier
                        .aspectRatio(frameAspectRatio)
                        .fillMaxSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black)
                        .testTag("roi_frame_canvas")
                        .pointerInput(normRoi) {
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val nx = (startOffset.x / w).coerceIn(0f, 1f)
                                    val ny = (startOffset.y / h).coerceIn(0f, 1f)
                                    val cur = activeRoi
                                    val cornerRadius = 0.08f

                                    dragMode = when {
                                        hypot(nx - cur.left, ny - cur.top) <= cornerRadius -> RoiDragMode.RESIZE_TOP_LEFT
                                        hypot(nx - cur.right, ny - cur.top) <= cornerRadius -> RoiDragMode.RESIZE_TOP_RIGHT
                                        hypot(nx - cur.left, ny - cur.bottom) <= cornerRadius -> RoiDragMode.RESIZE_BOTTOM_LEFT
                                        hypot(nx - cur.right, ny - cur.bottom) <= cornerRadius -> RoiDragMode.RESIZE_BOTTOM_RIGHT
                                        nx in cur.left..cur.right && ny in cur.top..cur.bottom -> RoiDragMode.MOVE_BOX
                                        else -> RoiDragMode.DRAW_NEW
                                    }
                                    dragAnchor = Offset(nx, ny)
                                    dragInitialRoi = cur

                                    if (dragMode == RoiDragMode.DRAW_NEW) {
                                        val started = SubtitleRoi(
                                            left = nx,
                                            top = ny,
                                            right = (nx + 0.06f).coerceAtMost(1f),
                                            bottom = (ny + 0.06f).coerceAtMost(1f)
                                        ).normalized()
                                        activeRoi = started
                                    }
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val h = size.height.toFloat().coerceAtLeast(1f)
                                    val nx = (change.position.x / w).coerceIn(0f, 1f)
                                    val ny = (change.position.y / h).coerceIn(0f, 1f)
                                    val init = dragInitialRoi

                                    val updated = when (dragMode) {
                                        RoiDragMode.DRAW_NEW -> SubtitleRoi(
                                            left = min(dragAnchor.x, nx),
                                            top = min(dragAnchor.y, ny),
                                            right = max(dragAnchor.x, nx),
                                            bottom = max(dragAnchor.y, ny)
                                        ).normalized()

                                        RoiDragMode.MOVE_BOX -> {
                                            val boxW = init.right - init.left
                                            val boxH = init.bottom - init.top
                                            val dx = nx - dragAnchor.x
                                            val dy = ny - dragAnchor.y
                                            val newLeft = (init.left + dx).coerceIn(0f, (1f - boxW).coerceAtLeast(0f))
                                            val newTop = (init.top + dy).coerceIn(0f, (1f - boxH).coerceAtLeast(0f))
                                            SubtitleRoi(
                                                left = newLeft,
                                                top = newTop,
                                                right = (newLeft + boxW).coerceAtMost(1f),
                                                bottom = (newTop + boxH).coerceAtMost(1f)
                                            ).normalized()
                                        }

                                        RoiDragMode.RESIZE_TOP_LEFT -> SubtitleRoi(
                                            left = nx.coerceAtMost(init.right - 0.06f),
                                            top = ny.coerceAtMost(init.bottom - 0.06f),
                                            right = init.right,
                                            bottom = init.bottom
                                        ).normalized()

                                        RoiDragMode.RESIZE_TOP_RIGHT -> SubtitleRoi(
                                            left = init.left,
                                            top = ny.coerceAtMost(init.bottom - 0.06f),
                                            right = nx.coerceAtLeast(init.left + 0.06f),
                                            bottom = init.bottom
                                        ).normalized()

                                        RoiDragMode.RESIZE_BOTTOM_LEFT -> SubtitleRoi(
                                            left = nx.coerceAtMost(init.right - 0.06f),
                                            top = init.top,
                                            right = init.right,
                                            bottom = ny.coerceAtLeast(init.top + 0.06f)
                                        ).normalized()

                                        RoiDragMode.RESIZE_BOTTOM_RIGHT -> SubtitleRoi(
                                            left = init.left,
                                            top = init.top,
                                            right = nx.coerceAtLeast(init.left + 0.06f),
                                            bottom = ny.coerceAtLeast(init.top + 0.06f)
                                        ).normalized()

                                        RoiDragMode.NONE -> activeRoi
                                    }
                                    activeRoi = updated
                                    onRoiChange(updated)
                                },
                                onDragEnd = {
                                    dragMode = RoiDragMode.NONE
                                    onRoiChange(activeRoi.normalized())
                                },
                                onDragCancel = {
                                    dragMode = RoiDragMode.NONE
                                }
                            )
                        }
                ) {
                    if (sampleBitmap != null) {
                        Image(
                            bitmap = sampleBitmap!!.asImageBitmap(),
                            contentDescription = "Khung hình mẫu để khoanh vùng phụ đề gốc",
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF141C2F)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Khung hình mẫu video\n(Kéo để khoanh vùng phụ đề gốc)",
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }

                    // Overlay spotlight + cyan rectangle + 4 corner handles
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val left = activeRoi.left * w
                        val top = activeRoi.top * h
                        val right = activeRoi.right * w
                        val bottom = activeRoi.bottom * h
                        val scrimColor = Color.Black.copy(alpha = 0.45f)

                        // Dim 4 areas outside ROI
                        if (top > 0f) drawRect(scrimColor, Offset.Zero, Size(w, top))
                        if (bottom < h) drawRect(scrimColor, Offset(0f, bottom), Size(w, h - bottom))
                        if (left > 0f && bottom > top) {
                            drawRect(scrimColor, Offset(0f, top), Size(left, bottom - top))
                        }
                        if (right < w && bottom > top) {
                            drawRect(scrimColor, Offset(right, top), Size(w - right, bottom - top))
                        }

                        // ROI Border
                        drawRect(
                            color = StudioCyan,
                            topLeft = Offset(left, top),
                            size = Size((right - left).coerceAtLeast(1f), (bottom - top).coerceAtLeast(1f)),
                            style = Stroke(width = 3.dp.toPx())
                        )

                        // 4 Corner Handles
                        val handleRadius = 6.dp.toPx()
                        val corners = listOf(
                            Offset(left, top),
                            Offset(right, top),
                            Offset(left, bottom),
                            Offset(right, bottom)
                        )
                        corners.forEach { pt ->
                            drawCircle(color = Color.White, radius = handleRadius, center = pt)
                            drawCircle(color = StudioCyan, radius = handleRadius - 2.dp.toPx(), center = pt)
                        }
                    }

                    // Corner label
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = StudioCyan,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                    ) {
                        Text(
                            text = "Khung mẫu • ${SubtitleSegment.formatShortSeconds(sampleTimestampMs)}",
                            color = StudioBgDark,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            // Sample timestamp selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = { sampleTimestampMs = (sampleTimestampMs - 1000L).coerceAtLeast(0L) },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FastRewind,
                        contentDescription = "Lùi 1 giây",
                        tint = StudioCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Chọn giây mẫu",
                            color = Color.White.copy(alpha = 0.75f),
                            fontSize = 11.sp
                        )
                        Text(
                            text = "${SubtitleSegment.formatShortSeconds(sampleTimestampMs)} / ${SubtitleSegment.formatShortSeconds(safeDurationMs)}",
                            color = StudioAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Slider(
                        value = sampleTimestampMs.toFloat().coerceIn(0f, safeDurationMs.toFloat()),
                        onValueChange = { sampleTimestampMs = it.toLong() },
                        valueRange = 0f..safeDurationMs.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = StudioCyan,
                            activeTrackColor = StudioCyan,
                            inactiveTrackColor = StudioBorder
                        ),
                        modifier = Modifier.testTag("sample_frame_time_slider")
                    )
                }

                IconButton(
                    onClick = { sampleTimestampMs = (sampleTimestampMs + 1000L).coerceAtMost(safeDurationMs) },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FastForward,
                        contentDescription = "Tới 1 giây",
                        tint = StudioCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onRoiChange(SubtitleRoi()) },
                    enabled = !isProcessing,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, StudioBorder),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("reset_roi_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Đặt lại khung", fontSize = 12.sp)
                }

                Button(
                    onClick = onStartExtraction,
                    enabled = !isProcessing,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudioPurple,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("start_stage2_extraction_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isProcessing) "Đang quét..." else "Quét chữ & Giọng nói",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

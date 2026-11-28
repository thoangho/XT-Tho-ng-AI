package com.aistudio.dubstudio.vmqxrt.ui.activity

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.network.GeminiAudioSubtitler
import com.aistudio.dubstudio.vmqxrt.ui.adapter.SubtitleAdapter
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.DubbingViewModel
import com.example.util.configureAppCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * DubbingActivity - Giao diện lồng tiếng và hiển thị phân đoạn phụ đề
 * Chuẩn package: com.aistudio.dubstudio.vmqxrt.ui.activity
 */
class DubbingActivity : ComponentActivity() {

    private val dubbingViewModel: DubbingViewModel by viewModels()
    val subtitleAdapter: SubtitleAdapter by lazy { SubtitleAdapter() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        dubbingViewModel.initService(this)

        setContent {
            MyApplicationTheme {
                DubbingScreen(
                    viewModel = dubbingViewModel,
                    onBackClick = { finish() },
                    onExtractClick = { videoPath ->
                        if (videoPath.isNotBlank()) {
                            extractSubtitles(File(videoPath))
                        } else {
                            Toast.makeText(this, "Chưa chọn tệp video/âm thanh", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        }
    }

    fun extractSubtitles(videoFile: File, videoTitle: String = "", currentProjectId: String = "") {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = GeminiAudioSubtitler.defaultInstance.extractAudioAndGenerateSubtitles(
                context = this@DubbingActivity,
                audioOrVideoFile = videoFile,
                userApiKey = ApiKeyManager.instance.getApiKey(this@DubbingActivity),
                videoTitle = videoTitle,
                projectId = currentProjectId
            )

            withContext(Dispatchers.Main) {
                result.onSuccess { segments ->
                    subtitleAdapter.submitList(segments)
                    Toast.makeText(this@DubbingActivity, "Đã bóc tách ${segments.size} câu phụ đề!", Toast.LENGTH_SHORT).show()
                }.onFailure { error ->
                    Toast.makeText(this@DubbingActivity, "Lỗi: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DubbingScreen(
    viewModel: DubbingViewModel,
    onBackClick: () -> Unit,
    onExtractClick: (String) -> Unit
) {
    val progress by viewModel.dubbingProgress.collectAsState()
    val statusText by viewModel.statusText.collectAsState()
    val isDubbing by viewModel.isDubbing.collectAsState()

    var sampleSegments by remember {
        mutableStateOf(
            listOf(
                SubtitleSegment(
                    id = 1,
                    indexNumber = 1,
                    startTimeMs = 0,
                    endTimeMs = 3200,
                    originalChinese = "欢迎来到 XT Thoáng AI",
                    vietnameseText = "Chào mừng bạn đến với XT Thoáng AI"
                ),
                SubtitleSegment(
                    id = 2,
                    indexNumber = 2,
                    startTimeMs = 3500,
                    endTimeMs = 7000,
                    originalChinese = "智能语音与视频合成工作室",
                    vietnameseText = "Studio lồng tiếng và ghép video AI chuyên nghiệp"
                )
            )
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Lồng tiếng AI & Phụ đề", color = Color.White) },
                navigationIcon = {
                    IconButton(
                        onClick = onBackClick,
                        modifier = Modifier.testTag("dubbing_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Quay lại",
                            tint = Color.White
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF0F172A))
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B0F19))
                .padding(padding)
                .padding(16.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Trạng thái tiến trình",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF94A3B8)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    if (isDubbing) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = Color(0xFF00E5FF)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Danh sách phụ đề (${sampleSegments.size} câu)",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White
            )

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                items(sampleSegments, key = { it.id }) { seg ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF161F30)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "#${seg.indexNumber} [${seg.startTimeFormatted} -> ${seg.endTimeFormatted}]",
                                    fontSize = 12.sp,
                                    color = Color(0xFF00E5FF)
                                )
                            }
                            if (seg.originalChinese.isNotBlank()) {
                                Text(
                                    text = "Gốc: ${seg.originalChinese}",
                                    fontSize = 13.sp,
                                    color = Color(0xFF94A3B8),
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            Text(
                                text = seg.vietnameseText,
                                fontSize = 15.sp,
                                color = Color.White,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { viewModel.processSegmentsDubbing(sampleSegments) },
                    enabled = !isDubbing,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("start_dubbing_button")
                ) {
                    Icon(imageVector = Icons.Default.Mic, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Tạo lồng tiếng")
                }
            }
        }
    }
}

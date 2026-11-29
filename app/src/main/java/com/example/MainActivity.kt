package com.example

import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.aistudio.dubstudio.vmqxrt.network.GeminiAudioSubtitler
import com.aistudio.dubstudio.vmqxrt.ui.adapter.SubtitleAdapter
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.attemptAutoSignIn
import com.example.ui.auth.authStateFlow
import com.example.ui.auth.signOut
import com.example.ui.screens.StudioMainScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.CloudSyncViewModel
import com.example.ui.viewmodel.StudioViewModel
import com.example.util.configureAppCheck
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val studioViewModel: StudioViewModel by viewModels()
    val subtitleAdapter: SubtitleAdapter by lazy { SubtitleAdapter() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        // 1. Khởi tạo ban đầu: Chưa có video đầu vào -> Ẩn hoàn toàn 2 nút 'Dịch Phụ Đề' & 'Xuất video'
        updateActionButtonVisibility(hasVideo = false)

        // 2. Bảo vệ tiến trình xử lý:
        // Chỉ giữ FLAG_KEEP_SCREEN_ON khi đang xử lý; không khóa chạm (FLAG_NOT_TOUCHABLE).
        lifecycleScope.launch {
            studioViewModel.uiState
                .map { it.isProcessing || it.isDubbingGenerating || it.isRenderingFFmpeg || it.isRetranslatingAll }
                .distinctUntilChanged()
                .collect { isActiveProcessing ->
                    if (isActiveProcessing) {
                        enableDubbingProtectionMode()
                    } else {
                        disableDubbingProtectionMode()
                    }
                }
        }

        setContent {
            MyApplicationTheme {
                AppContent(studioViewModel = studioViewModel)
            }
        }
    }

    @Composable
    private fun AppContent(studioViewModel: StudioViewModel) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val credentialManager = remember(context) { CredentialManager.create(context) }
        val auth = remember { Firebase.auth }
        val currentUser by auth.authStateFlow()
            .collectAsStateWithLifecycle(initialValue = auth.currentUser)

        LaunchedEffect(Unit) {
            if (auth.currentUser == null) {
                attemptAutoSignIn(
                    context = context,
                    credentialManager = credentialManager,
                    onAuthSuccess = {},
                    onUnauthenticated = {},
                    scope = scope
                )
            }
        }

        val user = currentUser
        if (user == null) {
            AuthScreen(
                onAuthSuccess = {},
                modifier = Modifier.fillMaxSize()
            )
        } else {
            key(user.uid) {
                val cloudSyncViewModel: CloudSyncViewModel = viewModel(
                    key = user.uid,
                    factory = CloudSyncViewModel.factory(user.uid)
                )
                StudioMainScreen(
                    viewModel = studioViewModel,
                    cloudSyncViewModel = cloudSyncViewModel,
                    userDisplayName = user.displayName,
                    userEmail = user.email,
                    onSignOut = {
                        signOut(
                            credentialManager = credentialManager,
                            scope = scope
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }

    /**
     * Bật giữ sáng màn hình khi đang xử lý (FLAG_KEEP_SCREEN_ON).
     */
    fun enableDubbingProtectionMode() {
        runOnUiThread {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /**
     * Tắt giữ sáng màn hình khi tiến trình kết thúc hoặc bị hủy.
     */
    fun disableDubbingProtectionMode() {
        runOnUiThread {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /**
     * Quản lý trạng thái UI: Ẩn/Hiện 2 nút hành động (Dịch Phụ Đề, Xuất video)
     * - hasVideo = false: Ẩn hoàn toàn (tương đương GONE)
     * - hasVideo = true: Hiển thị lại (tương đương VISIBLE)
     */
    fun updateActionButtonVisibility(hasVideo: Boolean) {
        studioViewModel.updateActionButtonVisibility(hasVideo)
    }

    /**
     * Được kích hoạt sau khi chọn hoặc nhận kết quả video từ Picker / Storage
     */
    fun onVideoSelected(videoUri: android.net.Uri) {
        // Cập nhật trạng thái hiển thị 2 nút hành động khi đã có video
        updateActionButtonVisibility(hasVideo = true)
        studioViewModel.importCustomVideo(videoUri, this)
    }

    /**
     * Mở trực tiếp trang Facebook Admin:
     * - Ưu tiên mở bằng ứng dụng Facebook nếu đã cài (com.facebook.katana)
     * - Tự động fallback sang trình duyệt web nếu chưa cài Facebook
     */
    fun contactAdminFacebook() {
        val fbUrl = "https://www.facebook.com/share/19o6cDY1cf/"
        try {
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(fbUrl)).apply {
                setPackage("com.facebook.katana")
            }
            startActivity(intent)
        } catch (e: Exception) {
            val webIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(fbUrl))
            startActivity(webIntent)
        }
    }

    /**
     * Kích hoạt giữ sáng màn hình khi Render Video (FLAG_KEEP_SCREEN_ON).
     */
    fun enableRenderProtectionMode() {
        runOnUiThread {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /**
     * Gỡ bỏ giữ sáng màn hình sau khi Render Video kết thúc.
     */
    fun disableRenderProtectionMode() {
        runOnUiThread {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /**
     * Bóc tách âm thanh và tạo phụ đề tự động bằng Gemini AI Multimodal
     */
    fun extractSubtitlesWithGemini(
        videoFile: File,
        videoTitle: String = "",
        currentProjectId: String = ""
    ) {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = GeminiAudioSubtitler.defaultInstance.extractAudioAndGenerateSubtitles(
                context = this@MainActivity,
                audioOrVideoFile = videoFile,
                userApiKey = ApiKeyManager.instance.getApiKey(),
                videoTitle = videoTitle,
                projectId = currentProjectId
            )

            withContext(Dispatchers.Main) {
                result.onSuccess { segments ->
                    // Cập nhật Adapter hiển thị phụ đề lên UI
                    subtitleAdapter.submitList(segments)
                    Toast.makeText(this@MainActivity, "Đã trích xuất ${segments.size} câu phụ đề thành công!", Toast.LENGTH_SHORT).show()
                }.onFailure { error ->
                    // Hướng dẫn người dùng hoặc hiển thị thông báo lỗi
                    Toast.makeText(this@MainActivity, "Lỗi: ${error.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}

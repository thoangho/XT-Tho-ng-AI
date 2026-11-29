package com.example.data.video

import android.content.Context
import android.util.Log
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * VideoExportEngine - Động cơ thực thi xử lý video FFmpeg 3 bước
 * Validate đầy đủ tệp đầu vào, dọn tệp tạm khi thất bại và trả về thông báo lỗi thật.
 */
class VideoExportEngine(private val context: Context) {

    companion object {
        private const val TAG = "VideoExportEngine"
    }

    suspend fun executeThreeStepExport(
        inputVideo: File,
        subtitleFile: File,
        dubbedAudioFile: File,
        outputFile: File,
        onStepChange: (String) -> Unit
    ): Boolean = executeThreeStepExportWithResult(
        inputVideo = inputVideo,
        subtitleFile = subtitleFile,
        dubbedAudioFile = dubbedAudioFile,
        outputFile = outputFile,
        onStepChange = onStepChange
    ).isSuccess

    /**
     * Quy trình xuất video 3 bước:
     * Bước 1: Gắn / thiêu kết phụ đề tiếng Việt vào video
     * Bước 2: Hòa trộn âm thanh lồng tiếng
     * Bước 3: Đóng gói luồng MP4 hoàn chỉnh (+faststart)
     */
    suspend fun executeThreeStepExportWithResult(
        inputVideo: File,
        subtitleFile: File,
        dubbedAudioFile: File,
        outputFile: File,
        onStepChange: (String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!inputVideo.exists() || inputVideo.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("Video nguồn không tồn tại hoặc rỗng: ${inputVideo.name}"))
        }
        if (!subtitleFile.exists() || subtitleFile.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("Tệp phụ đề không tồn tại hoặc rỗng: ${subtitleFile.name}"))
        }
        if (!dubbedAudioFile.exists() || dubbedAudioFile.length() == 0L) {
            return@withContext Result.failure(IllegalStateException("Tệp âm thanh lồng tiếng không tồn tại hoặc rỗng: ${dubbedAudioFile.name}"))
        }

        Log.d(TAG, "Bắt đầu quy trình xuất video 3 bước (Không giới hạn timeout)...")
        val step1Video = File(context.cacheDir, "step1_subtitled_${System.currentTimeMillis()}.mp4")
        val step2Video = File(context.cacheDir, "step2_audio_merged_${System.currentTimeMillis()}.mp4")

        try {
            // BƯỚC 1: Chèn phụ đề vào Video
            onStepChange("Bước 1/3: Đang chèn phụ đề...")
            val cmdStep1 = "-i \"${inputVideo.absolutePath}\" -vf subtitles=\"${subtitleFile.absolutePath}\" -c:a copy \"${step1Video.absolutePath}\" -y"
            val step1Res = runFFmpegCommand(cmdStep1)
            if (step1Res.isFailure) {
                return@withContext Result.failure(
                    IllegalStateException("Bước 1 (nhúng phụ đề) thất bại: ${step1Res.exceptionOrNull()?.message}")
                )
            }

            // BƯỚC 2: Trộn âm thanh lồng tiếng
            onStepChange("Bước 2/3: Đang xử lý âm thanh lồng tiếng...")
            val cmdStep2 = "-i \"${step1Video.absolutePath}\" -i \"${dubbedAudioFile.absolutePath}\" -c:v copy -c:a aac -map 0:v:0 -map 1:a:0 \"${step2Video.absolutePath}\" -y"
            val step2Res = runFFmpegCommand(cmdStep2)
            if (step2Res.isFailure) {
                return@withContext Result.failure(
                    IllegalStateException("Bước 2 (trộn âm thanh) thất bại: ${step2Res.exceptionOrNull()?.message}")
                )
            }

            // BƯỚC 3: Hợp nhất và xuất tệp MP4 hoàn chỉnh
            onStepChange("Bước 3/3: Đang đóng gói video hoàn chỉnh...")
            val cmdStep3 = "-i \"${step2Video.absolutePath}\" -c copy -movflags +faststart \"${outputFile.absolutePath}\" -y"
            val step3Res = runFFmpegCommand(cmdStep3)
            if (step3Res.isFailure || !outputFile.exists() || outputFile.length() <= 1000L) {
                if (outputFile.exists()) outputFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("Bước 3 (đóng gói MP4) thất bại: ${step3Res.exceptionOrNull()?.message ?: "Tệp đầu ra rỗng"}")
                )
            }

            Log.d(TAG, "Hoàn tất quy trình xuất video 3 bước: ${outputFile.absolutePath}")
            Result.success(outputFile)
        } finally {
            step1Video.delete()
            step2Video.delete()
        }
    }

    private fun runFFmpegCommand(command: String): Result<String> {
        Log.d(TAG, "Thực thi FFmpeg (Không timeout): $command")
        val session = FFmpegKit.execute(command)
        val success = ReturnCode.isSuccess(session.returnCode)
        Log.d(TAG, "FFmpeg kết thúc với mã trả về: ${session.returnCode}, thành công = $success")
        return if (success) {
            Result.success(session.output)
        } else {
            Result.failure(IllegalStateException(session.output.ifBlank { "Mã lỗi FFmpeg: ${session.returnCode.value}" }))
        }
    }
}

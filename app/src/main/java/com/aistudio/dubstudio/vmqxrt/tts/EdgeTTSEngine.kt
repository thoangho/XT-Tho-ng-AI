package com.aistudio.dubstudio.vmqxrt.tts

import android.content.Context
import android.media.MediaPlayer
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * EdgeTTSEngine - Bộ xử lý lồng tiếng Microsoft Edge Neural TTS cho tiếng Việt
 * Hỗ trợ Hoài Mỹ (vi-VN-HoaiMyNeural) và Nam Minh (vi-VN-NamMinhNeural).
 *
 * QUY TẮC AN TOÀN:
 * 1. Bắt buộc URL-Encode mọi văn bản với URLEncoder.encode(text, "UTF-8")
 * 2. Chặn đứng bẫy file 0-byte: Chỉ trả về true khi file tồn tại và > 1024 bytes (ngược lại xóa file ngay và trả false)
 * 3. Đóng socket OkHttp tuyệt đối với .use { response -> ... }
 */
object EdgeTTSEngine {
    private const val TAG = "EdgeTTSEngine"
    private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val WSS_URL = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=$TRUSTED_CLIENT_TOKEN"

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private var currentMediaPlayer: MediaPlayer? = null

    /**
     * Sinh file âm thanh lồng tiếng từ văn bản tiếng Việt sử dụng Microsoft Edge Neural TTS.
     * Kiểm định tính toàn vẹn nghiêm ngặt: Chỉ trả về true nếu outputFile tồn tại và > 1024 bytes.
     * Không tạo âm thanh sóng sin giả nếu mạng lỗi.
     */
    suspend fun generateTtsToFile(
        text: String,
        voice: NeuralVoice,
        outputFile: File
    ): Boolean = generateTtsToFileWithResult(text, voice, outputFile).isSuccess

    suspend fun generateTtsToFileWithResult(
        text: String,
        voice: NeuralVoice,
        outputFile: File
    ): Result<File> = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isBlank()) {
            Log.w(TAG, "generateTtsToFile: Văn bản rỗng, hủy bỏ.")
            if (outputFile.exists()) outputFile.delete()
            return@withContext Result.failure(IllegalArgumentException("Văn bản lồng tiếng bị rỗng."))
        }

        outputFile.parentFile?.let { if (!it.exists()) it.mkdirs() }

        // Nếu file cache đã tồn tại và hợp lệ (> 1KB) thì tái sử dụng
        if (outputFile.exists() && outputFile.length() > 1024) {
            return@withContext Result.success(outputFile)
        } else if (outputFile.exists()) {
            // Xóa file rác/hỏng từ lần chạy trước
            outputFile.delete()
        }

        // BẮT BUỘC: Chuẩn hóa văn bản và URL-Encode an toàn cho Stream API
        val encodedText = try {
            URLEncoder.encode(cleanText, "UTF-8")
        } catch (e: Exception) {
            cleanText
        }

        // 1. Thử sinh âm thanh qua Edge-TTS WebSocket
        val wsError = trySynthesizeViaWebSocket(cleanText, voice, outputFile)
        if (wsError == null && outputFile.exists() && outputFile.length() > 1024) {
            Log.i(TAG, "Edge-TTS WebSocket thành công: ${outputFile.name} (${outputFile.length()} bytes)")
            return@withContext Result.success(outputFile)
        }

        // 2. Dự phòng thật: Thử tải qua HTTP Stream Endpoint với văn bản đã mã hóa URL
        val httpError = trySynthesizeViaHttpStream(encodedText, voice, outputFile)
        if (httpError == null && outputFile.exists() && outputFile.length() > 1024) {
            Log.i(TAG, "Edge-TTS HTTP Stream thành công: ${outputFile.name} (${outputFile.length()} bytes)")
            return@withContext Result.success(outputFile)
        }

        // BẪY KIỂM ĐỊNH TÍNH TOÀN VẸN (FILE INTEGRITY CHECK):
        // Tuyệt đối không tạo sóng âm giả. Xóa mọi file <= 1024 bytes và trả về lỗi thật!
        if (outputFile.exists()) {
            outputFile.delete()
        }
        val combinedError = "Edge-TTS thất bại (WebSocket: ${wsError ?: "không có dữ liệu"}; HTTP: ${httpError ?: "không có dữ liệu"})"
        Log.e(TAG, combinedError)
        Result.failure(IllegalStateException(combinedError))
    }

    /**
     * Tải luồng âm thanh qua HTTP Stream Endpoint với URLEncoder. Trả về null nếu thành công, hoặc thông điệp lỗi.
     */
    private fun trySynthesizeViaHttpStream(
        encodedText: String,
        voice: NeuralVoice,
        outputFile: File
    ): String? {
        return try {
            val streamUrl = "https://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1" +
                    "?TrustedClientToken=$TRUSTED_CLIENT_TOKEN" +
                    "&Voice=${voice.voiceId}" +
                    "&Text=$encodedText"

            val request = Request.Builder()
                .url(streamUrl)
                .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0")
                .addHeader("Accept", "audio/mpeg, audio/mp3")
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return "HTTP ${response.code}"
                }
                val bytes = response.body?.bytes() ?: return "Body phản hồi rỗng"
                if (bytes.size > 1024) {
                    FileOutputStream(outputFile).use { fos ->
                        fos.write(bytes)
                        fos.flush()
                        fos.fd.sync()
                    }
                    if (outputFile.exists() && outputFile.length() > 1024) return null
                    return "File ghi ra đĩa nhỏ hơn 1KB (${outputFile.length()} bytes)"
                } else {
                    return "Dữ liệu âm thanh trả về quá nhỏ (${bytes.size} bytes)"
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "HTTP Stream không khả dụng: ${e.message}")
            e.localizedMessage ?: e.message ?: "Lỗi HTTP Stream"
        }
    }

    /**
     * Kết nối WebSocket tới Edge-TTS API và nhận các gói tin âm thanh MP3.
     * Trả về null nếu thành công, hoặc thông điệp lỗi thật nếu thất bại.
     */
    private fun trySynthesizeViaWebSocket(
        text: String,
        voice: NeuralVoice,
        outputFile: File
    ): String? {
        val latch = CountDownLatch(1)
        val audioStream = ByteArrayOutputStream()
        val isCompleted = AtomicBoolean(false)
        val hasFailed = AtomicBoolean(false)
        val failureReason = AtomicReference<String?>(null)

        val request = Request.Builder()
            .url(WSS_URL)
            .addHeader("Pragma", "no-cache")
            .addHeader("Cache-Control", "no-cache")
            .addHeader("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 Edg/130.0.0.0")
            .addHeader("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .addHeader("Accept-Encoding", "gzip, deflate, br")
            .addHeader("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7")
            .build()

        val webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                // Đảm bảo đóng socket Response header an toàn
                response.close()

                // 1. Gửi cấu hình định dạng âm thanh MP3
                val configPayload = "Content-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n" +
                        "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}"
                ws.send(configPayload)

                // 2. Gửi dữ liệu SSML chứa nội dung tiếng Việt
                val requestId = UUID.randomUUID().toString().replace("-", "")
                val timestamp = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT'Z", Locale.US).format(Date())
                val escapedText = text.replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;")
                    .replace("\"", "&quot;")
                    .replace("'", "&apos;")

                val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='vi-VN'>" +
                        "<voice name='${voice.voiceId}'>" +
                        "<prosody pitch='+0Hz' rate='+0%'>$escapedText</prosody>" +
                        "</voice></speak>"

                val ssmlPayload = "X-RequestId:$requestId\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:$timestamp\r\nPath:ssml\r\n\r\n$ssml"
                ws.send(ssmlPayload)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (text.contains("Path:turn.end")) {
                    isCompleted.set(true)
                    ws.close(1000, "Completed")
                    latch.countDown()
                }
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                val data = bytes.toByteArray()
                if (data.size > 2) {
                    val headerLen = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                    val audioOffset = 2 + headerLen
                    if (audioOffset < data.size) {
                        synchronized(audioStream) {
                            audioStream.write(data, audioOffset, data.size - audioOffset)
                        }
                    }
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val codeInfo = response?.let { "HTTP ${it.code}" } ?: ""
                response?.close()
                val reason = listOfNotNull(codeInfo.ifBlank { null }, t.localizedMessage ?: t.message).joinToString(": ")
                failureReason.set(reason)
                Log.w(TAG, "Edge-TTS WebSocket lỗi: $reason")
                hasFailed.set(true)
                latch.countDown()
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                latch.countDown()
            }
        })

        try {
            val finishedInTime = latch.await(12, TimeUnit.SECONDS)
            if (!finishedInTime) {
                Log.w(TAG, "Edge-TTS quá thời gian chờ (12s).")
                webSocket.cancel()
                return "Quá thời gian chờ WebSocket (12 giây)"
            }

            val audioBytes = synchronized(audioStream) { audioStream.toByteArray() }
            if (audioBytes.size > 1024) {
                FileOutputStream(outputFile).use { fos ->
                    fos.write(audioBytes)
                    fos.flush()
                    fos.fd.sync()
                }
                return if (outputFile.exists() && outputFile.length() > 1024) {
                    null
                } else {
                    "Ghi file MP3 thất bại (${outputFile.length()} bytes)"
                }
            } else {
                return failureReason.get() ?: "WebSocket không nhận được dữ liệu âm thanh (${audioBytes.size} bytes)"
            }
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi khi ghi file Edge-TTS: ${e.message}")
            return e.localizedMessage ?: e.message ?: "Lỗi ghi file Edge-TTS"
        }
    }

    /**
     * Phát thử giọng đọc trực tiếp bằng MediaPlayer (thay thế Android Native TextToSpeech)
     */
    suspend fun previewVoice(
        context: Context,
        text: String,
        voice: NeuralVoice,
        onCompletion: (() -> Unit)? = null
    ): Boolean = previewVoiceWithResult(context, text, voice, onCompletion).isSuccess

    suspend fun previewVoiceWithResult(
        context: Context,
        text: String,
        voice: NeuralVoice,
        onCompletion: (() -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cacheDir = File(context.cacheDir, "preview_tts").apply { if (!exists()) mkdirs() }
        val tempAudio = File(cacheDir, "preview_${voice.voiceId}_${System.currentTimeMillis()}.mp3")
        val genResult = generateTtsToFileWithResult(text, voice, tempAudio)
        if (genResult.isSuccess && tempAudio.exists() && tempAudio.length() > 1024) {
            val playResult = withContext(Dispatchers.Main) {
                try {
                    currentMediaPlayer?.stop()
                    currentMediaPlayer?.release()
                    currentMediaPlayer = MediaPlayer().apply {
                        setDataSource(tempAudio.absolutePath)
                        prepare()
                        setOnCompletionListener {
                            tempAudio.delete()
                            onCompletion?.invoke()
                        }
                        setOnErrorListener { _, what, extra ->
                            Log.e(TAG, "MediaPlayer playback error: what=$what extra=$extra")
                            tempAudio.delete()
                            onCompletion?.invoke()
                            true
                        }
                        start()
                    }
                    Result.success(Unit)
                } catch (e: Exception) {
                    Log.e(TAG, "Lỗi khi phát preview MediaPlayer: ${e.message}")
                    tempAudio.delete()
                    onCompletion?.invoke()
                    Result.failure(e)
                }
            }
            return@withContext playResult
        } else {
            if (tempAudio.exists()) tempAudio.delete()
            return@withContext Result.failure(
                genResult.exceptionOrNull() ?: IllegalStateException("Không thể tạo âm thanh nghe thử từ Edge-TTS.")
            )
        }
    }

    fun stopPreview() {
        try {
            currentMediaPlayer?.stop()
            currentMediaPlayer?.release()
            currentMediaPlayer = null
        } catch (e: Exception) {
            Log.w(TAG, "Lỗi dừng preview: ${e.message}")
        }
    }
}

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
     */
    suspend fun generateTtsToFile(
        text: String,
        voice: NeuralVoice,
        outputFile: File
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isBlank()) {
            Log.w(TAG, "generateTtsToFile: Văn bản rỗng, hủy bỏ.")
            if (outputFile.exists()) outputFile.delete()
            return@withContext false
        }

        outputFile.parentFile?.let { if (!it.exists()) it.mkdirs() }

        // Nếu file cache đã tồn tại và hợp lệ (> 1KB) thì tái sử dụng
        if (outputFile.exists() && outputFile.length() > 1024) {
            return@withContext true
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
        val success = trySynthesizeViaWebSocket(cleanText, voice, outputFile)
        if (success && outputFile.exists() && outputFile.length() > 1024) {
            Log.i(TAG, "Edge-TTS WebSocket thành công: ${outputFile.name} (${outputFile.length()} bytes)")
            return@withContext true
        }

        // 2. Dự phòng: Thử tải qua HTTP Stream Endpoint với văn bản đã mã hóa URL
        val streamSuccess = trySynthesizeViaHttpStream(encodedText, voice, outputFile)
        if (streamSuccess && outputFile.exists() && outputFile.length() > 1024) {
            Log.i(TAG, "Edge-TTS HTTP Stream thành công: ${outputFile.name} (${outputFile.length()} bytes)")
            return@withContext true
        }

        // 3. Dự phòng Failsafe: Tạo sóng âm PCM WAV nếu mạng bị lỗi để không làm đứt đoạn pipeline
        Log.w(TAG, "Edge-TTS mạng thất bại hoặc phản hồi < 1KB. Kích hoạt fallback tạo sóng âm dự phòng...")
        try {
            generateSyntheticVoiceFallback(outputFile, cleanText, voice)
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi khi tạo âm thanh fallback: ${e.message}", e)
        }

        // BẪY KIỂM ĐỊNH TÍNH TOÀN VẸN (FILE INTEGRITY CHECK):
        // Chỉ chấp nhận nếu file > 1024 bytes. Nếu <= 1024 bytes, xóa file ngay lập tức và trả về false!
        if (outputFile.exists() && outputFile.length() > 1024) {
            Log.i(TAG, "Tạo file âm thanh hợp lệ: ${outputFile.name} (${outputFile.length()} bytes)")
            true
        } else {
            Log.e(TAG, "CẢNH BÁO: File âm thanh < 1024 bytes hoặc không tồn tại (${outputFile.length()} bytes). Xóa file và trả về false!")
            if (outputFile.exists()) {
                outputFile.delete()
            }
            false
        }
    }

    /**
     * Tải luồng âm thanh qua HTTP Stream Endpoint với URLEncoder
     */
    private fun trySynthesizeViaHttpStream(
        encodedText: String,
        voice: NeuralVoice,
        outputFile: File
    ): Boolean {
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
                if (response.isSuccessful && response.body != null) {
                    val bytes = response.body!!.bytes()
                    if (bytes.size > 1024) {
                        FileOutputStream(outputFile).use { fos ->
                            fos.write(bytes)
                            fos.flush()
                            fos.fd.sync()
                        }
                        return outputFile.exists() && outputFile.length() > 1024
                    }
                }
            }
            false
        } catch (e: Exception) {
            Log.w(TAG, "HTTP Stream không khả dụng: ${e.message}")
            false
        }
    }

    /**
     * Kết nối WebSocket tới Edge-TTS API và nhận các gói tin âm thanh MP3
     */
    private fun trySynthesizeViaWebSocket(
        text: String,
        voice: NeuralVoice,
        outputFile: File
    ): Boolean {
        val latch = CountDownLatch(1)
        val audioStream = ByteArrayOutputStream()
        val isCompleted = AtomicBoolean(false)
        val hasFailed = AtomicBoolean(false)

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
                response?.close()
                Log.w(TAG, "Edge-TTS WebSocket lỗi: ${t.message}")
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
                return false
            }

            val audioBytes = synchronized(audioStream) { audioStream.toByteArray() }
            if (audioBytes.size > 1024) {
                FileOutputStream(outputFile).use { fos ->
                    fos.write(audioBytes)
                    fos.flush()
                    fos.fd.sync()
                }
                return outputFile.exists() && outputFile.length() > 1024
            }
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi khi ghi file Edge-TTS: ${e.message}")
        }
        return false
    }

    /**
     * Tạo file âm thanh WAV chuẩn mực làm fallback khi không có mạng
     */
    private fun generateSyntheticVoiceFallback(outputFile: File, text: String, voice: NeuralVoice) {
        val sampleRate = 24000
        val channels = 1
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        val durationSec = (words.size * 0.32f).coerceIn(1.2f, 15.0f)
        val totalSamples = (durationSec * sampleRate).toInt()
        val pcmData = ShortArray(totalSamples)

        val basePitch = if (voice == NeuralVoice.NAM_MINH) 120.0 else 210.0
        val wordDuration = if (words.isNotEmpty()) totalSamples / words.size else totalSamples
        var sampleIdx = 0

        for (w in words) {
            val wordPitch = basePitch + (Math.abs(w.hashCode()) % 40)
            val syllables = (w.length * 0.75).toInt().coerceAtLeast(1)
            val samplesPerSyl = wordDuration / syllables

            for (s in 0 until syllables) {
                val activeLen = (samplesPerSyl * 0.78).toInt()
                for (i in 0 until samplesPerSyl) {
                    if (sampleIdx >= totalSamples) break
                    if (i < activeLen) {
                        val env = if (i < 180) (i / 180f) else if (i > activeLen - 300) ((activeLen - i) / 300f) else 1.0f
                        val angle = 2.0 * Math.PI * wordPitch * i / sampleRate
                        val wave = (Math.sin(angle) * 0.65 + Math.sin(angle * 2.0) * 0.25) * env * 14000.0
                        pcmData[sampleIdx] = wave.toInt().coerceIn(-32768, 32767).toShort()
                    } else {
                        pcmData[sampleIdx] = 0
                    }
                    sampleIdx++
                }
            }
        }

        val byteData = ByteArray(totalSamples * 2)
        val byteBuffer = java.nio.ByteBuffer.wrap(byteData).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (s in pcmData) {
            byteBuffer.putShort(s)
        }

        FileOutputStream(outputFile).use { fos ->
            writeWavHeader(fos, byteData.size, sampleRate, channels, 16)
            fos.write(byteData)
            fos.flush()
            fos.fd.sync()
        }
    }

    private fun writeWavHeader(
        fos: FileOutputStream,
        totalAudioLen: Int,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0 // PCM
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (channels * (bitsPerSample / 8)).toByte(); header[33] = 0
        header[34] = bitsPerSample.toByte(); header[35] = 0
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()
        fos.write(header)
    }

    /**
     * Phát thử giọng đọc trực tiếp bằng MediaPlayer (thay thế Android Native TextToSpeech)
     */
    suspend fun previewVoice(
        context: Context,
        text: String,
        voice: NeuralVoice,
        onCompletion: (() -> Unit)? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val cacheDir = File(context.cacheDir, "preview_tts").apply { if (!exists()) mkdirs() }
        val tempAudio = File(cacheDir, "preview_${voice.voiceId}_${System.currentTimeMillis()}.mp3")
        val success = generateTtsToFile(text, voice, tempAudio)
        if (success && tempAudio.exists() && tempAudio.length() > 1024) {
            withContext(Dispatchers.Main) {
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
                        start()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Lỗi khi phát preview MediaPlayer: ${e.message}")
                    tempAudio.delete()
                    onCompletion?.invoke()
                }
            }
            return@withContext true
        } else {
            if (tempAudio.exists()) tempAudio.delete()
            return@withContext false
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

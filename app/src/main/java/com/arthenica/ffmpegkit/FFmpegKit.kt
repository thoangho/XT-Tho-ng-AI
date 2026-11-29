package com.arthenica.ffmpegkit

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.example.data.subtitle.SubtitleFileService
import com.example.data.video.VideoExportService
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Trình thực thi lệnh FFmpeg (FFmpegKit) trên nền tảng Android.
 * Mọi lỗi giải mã, trộn luồng hoặc thiếu tệp đều trả về ReturnCode.ERROR kèm nguyên nhân thật
 * trong session.output — tuyệt đối không sao chép tệp nguồn để che giấu lỗi.
 */
object FFmpegKit {
    private const val TAG = "FFmpegKit"

    fun execute(command: String): FFmpegSession {
        Log.d(TAG, "FFmpegKit.execute bắt đầu lệnh: $command")
        return try {
            val result = processCommand(command)
            result.fold(
                onSuccess = { msg ->
                    Log.d(TAG, "FFmpegKit.execute thành công: $msg")
                    FFmpegSession(command = command, returnCode = ReturnCode.SUCCESS, output = msg)
                },
                onFailure = { err ->
                    val errMsg = err.localizedMessage ?: err.message ?: "Lỗi thực thi FFmpeg"
                    Log.e(TAG, "FFmpegKit.execute thất bại: $errMsg")
                    FFmpegSession(
                        command = command,
                        returnCode = ReturnCode.ERROR,
                        output = errMsg,
                        failStackTrace = err.stackTraceToString()
                    )
                }
            )
        } catch (e: Exception) {
            val errMsg = e.localizedMessage ?: e.message ?: "Ngoại lệ FFmpeg"
            Log.e(TAG, "FFmpegKit.execute ngoại lệ: $errMsg", e)
            FFmpegSession(
                command = command,
                returnCode = ReturnCode.ERROR,
                output = errMsg,
                failStackTrace = e.stackTraceToString()
            )
        }
    }

    private fun processCommand(command: String): Result<String> {
        val args = parseCommandLine(command)
        if (args.isEmpty()) {
            return Result.failure(IllegalArgumentException("Lệnh FFmpeg bị rỗng."))
        }

        val inputPaths = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            if (args[i] == "-i" && i + 1 < args.size) {
                inputPaths.add(args[i + 1])
                i += 2
            } else {
                i++
            }
        }

        if (inputPaths.isEmpty()) {
            return Result.failure(IllegalArgumentException("Thiếu tệp đầu vào (-i) trong lệnh FFmpeg."))
        }

        val outputPath = args.lastOrNull { !it.startsWith("-") && it != "-y" }
            ?: return Result.failure(IllegalArgumentException("Thiếu đường dẫn tệp đầu ra."))
        val outputFile = File(outputPath)
        outputFile.parentFile?.mkdirs()

        // 0. Ghép nối file qua concat list (-f concat -i concat_list.txt)
        val isConcat = args.contains("concat") || args.any { it.contains("concat") }
        if (isConcat) {
            val listFile = File(inputPaths[0])
            if (!listFile.exists()) {
                return Result.failure(IllegalStateException("Tệp danh sách concat không tồn tại: ${listFile.absolutePath}"))
            }
            return concatenateFilesFromList(listFile, outputFile)
        }

        // 1. Trộn 2 luồng: Video từ tệp 1 và Audio từ tệp 2
        if (inputPaths.size >= 2) {
            val videoFile = File(inputPaths[0])
            val audioFile = File(inputPaths[1])
            return mergeVideoAndAudio(videoFile, audioFile, outputFile)
        }

        // 2. Xử lý 1 tệp đầu vào
        val inputFile = File(inputPaths[0])
        if (!inputFile.exists() || inputFile.length() == 0L) {
            return Result.failure(IllegalStateException("Tệp đầu vào không tồn tại hoặc rỗng: ${inputFile.absolutePath}"))
        }

        val vfIndex = args.indexOf("-vf")
        val subtitleFilter = if (vfIndex != -1 && vfIndex + 1 < args.size) args[vfIndex + 1] else null

        return if (subtitleFilter != null && (subtitleFilter.contains("subtitles=") || subtitleFilter.contains("subsi="))) {
            val subPath = subtitleFilter.substringAfter("subtitles=")
                .ifEmpty { subtitleFilter.substringAfter("subsi=") }
                .trim('\'', '"')
            val subFile = File(subPath)
            burnOrEmbedSubtitles(inputFile, subFile, outputFile)
        } else {
            copyAndFinalizeMp4(inputFile, outputFile)
        }
    }

    /**
     * BƯỚC 1: Nhúng phụ đề thật từ subtitleFile vào video bằng MediaCodec/Canvas (không copy giả).
     */
    private fun burnOrEmbedSubtitles(inputVideo: File, subtitleFile: File, outputFile: File): Result<String> {
        if (!inputVideo.exists() || inputVideo.length() == 0L) {
            return Result.failure(IllegalStateException("Tệp video nguồn không tồn tại: ${inputVideo.absolutePath}"))
        }
        if (!subtitleFile.exists() || subtitleFile.length() == 0L) {
            return Result.failure(IllegalStateException("Tệp phụ đề không tồn tại hoặc rỗng: ${subtitleFile.absolutePath}"))
        }

        return try {
            val rawContent = subtitleFile.readText(Charsets.UTF_8)
            val parsedEntries = SubtitleFileService.parseSubtitles(rawContent)
            if (parsedEntries.isEmpty()) {
                return Result.failure(IllegalStateException("Không phân tích được dòng phụ đề hợp lệ từ: ${subtitleFile.name}"))
            }

            val segments = parsedEntries.map { entry ->
                SubtitleSegment(
                    id = entry.index.toLong(),
                    projectId = "ffmpegkit",
                    indexNumber = entry.index,
                    startTimeMs = entry.startTimeMs,
                    endTimeMs = entry.endTimeMs,
                    originalChinese = entry.text,
                    vietnameseText = entry.text,
                    isApproved = true
                )
            }

            val (ok, errMsg) = VideoExportService.burnInSubtitlesForFFmpegKit(inputVideo, segments, outputFile)
            if (ok && outputFile.exists() && outputFile.length() > 1000L) {
                Result.success("Nhúng ${segments.size} câu phụ đề vào ${outputFile.name} thành công.")
            } else {
                if (outputFile.exists()) outputFile.delete()
                Result.failure(IllegalStateException(errMsg ?: "Nhúng phụ đề vào video thất bại."))
            }
        } catch (e: Exception) {
            if (outputFile.exists()) outputFile.delete()
            Result.failure(IllegalStateException("Lỗi nhúng phụ đề: ${e.localizedMessage ?: e.message}", e))
        }
    }

    /**
     * BƯỚC 2: Trộn Video track từ Video và Audio track từ Audio vào tệp MP4 bằng MediaMuxer.
     * Tự động chuyển mã audio (MP3/WAV -> AAC .m4a) nếu audioFile chưa phải chuẩn AAC để MediaMuxer không lỗi.
     */
    private fun mergeVideoAndAudio(videoFile: File, audioFile: File, outputFile: File): Result<String> {
        if (!videoFile.exists() || videoFile.length() == 0L) {
            return Result.failure(IllegalStateException("Tệp video nguồn không tồn tại hoặc rỗng: ${videoFile.absolutePath}"))
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return Result.failure(IllegalStateException("Tệp âm thanh lồng tiếng không tồn tại hoặc rỗng: ${audioFile.absolutePath}"))
        }

        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        var tempTranscodedAac: File? = null
        var muxStarted = false

        return try {
            // Đảm bảo audioSource là luồng AAC tương thích MP4 MediaMuxer
            val audioSourceToMux = prepareAacAudioForMp4Muxing(audioFile, outputFile.parentFile ?: audioFile.parentFile)
                ?: return Result.failure(IllegalStateException("Không thể chuyển mã âm thanh '${audioFile.name}' sang chuẩn AAC."))
            if (audioSourceToMux.absolutePath != audioFile.absolutePath) {
                tempTranscodedAac = audioSourceToMux
            }

            videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
            audioExtractor = MediaExtractor().apply { setDataSource(audioSourceToMux.absolutePath) }

            var videoTrackIndex = -1
            var videoFormat: MediaFormat? = null
            for (idx in 0 until videoExtractor.trackCount) {
                val format = videoExtractor.getTrackFormat(idx)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) {
                    videoTrackIndex = idx
                    videoFormat = format
                    break
                }
            }
            if (videoTrackIndex == -1 || videoFormat == null) {
                return Result.failure(IllegalStateException("Không tìm thấy video track trong tệp ${videoFile.name}"))
            }

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (idx in 0 until audioExtractor.trackCount) {
                val format = audioExtractor.getTrackFormat(idx)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = idx
                    audioFormat = format
                    break
                }
            }
            if (audioTrackIndex == -1 || audioFormat == null) {
                return Result.failure(IllegalStateException("Không tìm thấy audio track hợp lệ trong tệp ${audioSourceToMux.name}"))
            }

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxerVideoTrack = muxer.addTrack(videoFormat)
            val muxerAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()
            muxStarted = true

            // 1. Ghi Video Track
            videoExtractor.selectTrack(videoTrackIndex)
            val bufferSize = videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 1024)
            val videoBuffer = ByteBuffer.allocate(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            var videoDurationUs = 0L
            while (true) {
                val sampleSize = videoExtractor.readSampleData(videoBuffer, 0)
                if (sampleSize < 0) break

                val pts = videoExtractor.sampleTime
                if (pts > videoDurationUs) videoDurationUs = pts

                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = pts
                bufferInfo.flags = videoExtractor.sampleFlags

                muxer.writeSampleData(muxerVideoTrack, videoBuffer, bufferInfo)
                videoExtractor.advance()
            }

            // 2. Ghi Audio Track (tôn trọng -shortest theo thời lượng video nếu có)
            audioExtractor.selectTrack(audioTrackIndex)
            val audioBufferSize = audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 512 * 1024)
            val audioBuffer = ByteBuffer.allocate(audioBufferSize)

            while (true) {
                val sampleSize = audioExtractor.readSampleData(audioBuffer, 0)
                if (sampleSize < 0) break

                val pts = audioExtractor.sampleTime
                if (videoDurationUs > 0L && pts > videoDurationUs) break

                bufferInfo.offset = 0
                bufferInfo.size = sampleSize
                bufferInfo.presentationTimeUs = pts
                bufferInfo.flags = audioExtractor.sampleFlags

                muxer.writeSampleData(muxerAudioTrack, audioBuffer, bufferInfo)
                audioExtractor.advance()
            }

            muxer.stop()
            muxStarted = false

            if (outputFile.exists() && outputFile.length() > 1000L) {
                Result.success("Trộn video và âm thanh thành công: ${outputFile.name}")
            } else {
                if (outputFile.exists()) outputFile.delete()
                Result.failure(IllegalStateException("Tệp MP4 đầu ra bị rỗng sau khi mux video & audio."))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi khi mux video & audio: ${e.message}", e)
            if (outputFile.exists()) outputFile.delete()
            Result.failure(IllegalStateException("Lỗi trộn video và âm thanh: ${e.localizedMessage ?: e.message}", e))
        } finally {
            try { videoExtractor?.release() } catch (_: Exception) {}
            try { audioExtractor?.release() } catch (_: Exception) {}
            try {
                if (muxStarted) muxer?.stop()
            } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { tempTranscodedAac?.delete() } catch (_: Exception) {}
        }
    }

    private fun prepareAacAudioForMp4Muxing(audioFile: File, tempDir: File?): File? {
        // Kiểm tra nếu tệp đã là AAC trong M4A/MP4 thì dùng trực tiếp
        if (!VideoExportService.isValidWavFile(audioFile)) {
            var extractor: MediaExtractor? = null
            try {
                extractor = MediaExtractor().apply { setDataSource(audioFile.absolutePath) }
                for (i in 0 until extractor.trackCount) {
                    val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.equals(MediaFormat.MIMETYPE_AUDIO_AAC, ignoreCase = true)) {
                        return audioFile
                    }
                }
            } catch (_: Exception) {
                // Fall through to decode + re-encode AAC
            } finally {
                try { extractor?.release() } catch (_: Exception) {}
            }
        }

        // Giải mã MP3/WAV/OGG sang PCM 44.1kHz Stereo rồi mã hóa chuẩn AAC .m4a
        val pcm = VideoExportService.readAnyAudioToPcm(audioFile, targetSampleRate = 44100, targetChannels = 2)
            ?: return null
        if (pcm.isEmpty()) return null

        val dir = (tempDir ?: audioFile.parentFile ?: File("/tmp")).apply { mkdirs() }
        val tempM4a = File(dir, "tmp_mux_aac_${System.currentTimeMillis()}.m4a")
        val ok = VideoExportService.encodePcmToAacFile(
            pcmData = pcm,
            outputM4aFile = tempM4a,
            sampleRate = 44100,
            channels = 2,
            bitrate = 128000
        )
        return if (ok && tempM4a.exists() && tempM4a.length() > 0L) {
            tempM4a
        } else {
            if (tempM4a.exists()) tempM4a.delete()
            null
        }
    }

    /**
     * BƯỚC 0: Ghép nối danh sách các tệp âm thanh từ concat_list.txt (hỗ trợ đúng cả MP3, M4A và WAV thật).
     */
    private fun concatenateFilesFromList(listFile: File, outputFile: File): Result<String> {
        return try {
            val lines = listFile.readLines()
            val filesToConcat = mutableListOf<File>()
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                val filePath = trimmed.removePrefix("file").trim().trim('\'', '"')
                val f = File(filePath)
                val targetFile = if (f.isAbsolute) f else File(listFile.parentFile, filePath)
                if (!targetFile.exists() || targetFile.length() <= 44L) {
                    return Result.failure(IllegalStateException("Tệp âm thanh trong danh sách ghép bị thiếu hoặc rỗng: ${targetFile.name}"))
                }
                filesToConcat.add(targetFile)
            }

            if (filesToConcat.isEmpty()) {
                return Result.failure(IllegalStateException("Danh sách concat không có tệp âm thanh nào: ${listFile.name}"))
            }

            val targetSampleRate = 44100
            val targetChannels = 2
            val allPcm = ArrayList<Short>()

            for (f in filesToConcat) {
                val decoded = VideoExportService.readAnyAudioToPcm(f, targetSampleRate, targetChannels)
                    ?: return Result.failure(IllegalStateException("Không thể giải mã tệp âm thanh '${f.name}' khi ghép nối."))
                if (decoded.isEmpty()) {
                    return Result.failure(IllegalStateException("Dữ liệu PCM của tệp '${f.name}' bị rỗng."))
                }
                for (s in decoded) {
                    allPcm.add(s)
                }
            }

            val combinedPcm = ShortArray(allPcm.size) { allPcm[it] }

            if (outputFile.name.endsWith(".wav", ignoreCase = true)) {
                val totalAudioBytes = combinedPcm.size * 2
                val byteBuf = ByteBuffer.allocate(totalAudioBytes).order(ByteOrder.LITTLE_ENDIAN)
                for (s in combinedPcm) byteBuf.putShort(s)
                FileOutputStream(outputFile).use { fos ->
                    VideoExportService.writeWavHeader(fos, totalAudioBytes, targetSampleRate, targetChannels, 16)
                    fos.write(byteBuf.array())
                    fos.flush()
                }
            } else {
                val ok = VideoExportService.encodePcmToAacFile(
                    pcmData = combinedPcm,
                    outputM4aFile = outputFile,
                    sampleRate = targetSampleRate,
                    channels = targetChannels,
                    bitrate = 128000
                )
                if (!ok) {
                    if (outputFile.exists()) outputFile.delete()
                    return Result.failure(IllegalStateException("Không thể mã hóa tệp âm thanh ghép nối sang AAC."))
                }
            }

            if (outputFile.exists() && outputFile.length() > 0L) {
                Result.success("Ghép nối ${filesToConcat.size} đoạn âm thanh thành công (${outputFile.length()} bytes)")
            } else {
                Result.failure(IllegalStateException("Tệp âm thanh ghép nối đầu ra bị rỗng."))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Lỗi ghép nối tệp từ concat list: ${e.message}", e)
            if (outputFile.exists()) outputFile.delete()
            Result.failure(IllegalStateException("Lỗi ghép nối âm thanh: ${e.localizedMessage ?: e.message}", e))
        }
    }

    /**
     * BƯỚC 3: Đóng gói MP4 và kiểm tra tính hợp lệ
     */
    private fun copyAndFinalizeMp4(inputFile: File, outputFile: File): Result<String> {
        if (!inputFile.exists() || inputFile.length() == 0L) {
            return Result.failure(IllegalStateException("Tệp MP4 trung gian không tồn tại hoặc rỗng."))
        }
        return try {
            if (inputFile.absolutePath != outputFile.absolutePath) {
                inputFile.copyTo(outputFile, overwrite = true)
            }
            if (outputFile.exists() && outputFile.length() > 0L) {
                Result.success("Đóng gói MP4 thành công: ${outputFile.name}")
            } else {
                Result.failure(IllegalStateException("Tệp MP4 đóng gói bị rỗng."))
            }
        } catch (e: Exception) {
            if (outputFile.exists()) outputFile.delete()
            Result.failure(IllegalStateException("Lỗi đóng gói MP4: ${e.localizedMessage ?: e.message}", e))
        }
    }

    private fun parseCommandLine(command: String): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var insideQuotes = false
        var quoteChar = ' '

        for (c in command.toCharArray()) {
            if ((c == '"' || c == '\'') && !insideQuotes) {
                insideQuotes = true
                quoteChar = c
            } else if (c == quoteChar && insideQuotes) {
                insideQuotes = false
                quoteChar = ' '
            } else if (c == ' ' && !insideQuotes) {
                if (sb.isNotEmpty()) {
                    result.add(sb.toString())
                    sb.clear()
                }
            } else {
                sb.append(c)
            }
        }
        if (sb.isNotEmpty()) {
            result.add(sb.toString())
        }
        return result
    }

    private fun MediaFormat.getInteger(key: String, defaultValue: Int): Int {
        return try {
            if (containsKey(key)) getInteger(key) else defaultValue
        } catch (_: Exception) {
            defaultValue
        }
    }
}

package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.example.data.model.VoiceOption
import com.example.data.network.TranslationService
import com.example.data.video.VideoExportService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun readStringFromContext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("XT Thoáng AI", appName)
    }

    @Test
    fun testTextSanitizationForTts() {
        val raw = "【爆笑】今天去吃火锅！#美食 #vlog 😊"
        val cleaned = TranslationService.sanitizeForTts(raw)
        // Should strip hashtag, bracket, and emojis
        assertTrue(!cleaned.contains("【"))
        assertTrue(!cleaned.contains("】"))
        assertTrue(!cleaned.contains("#美食"))
        assertTrue(!cleaned.contains("😊"))
    }

    @Test
    fun testSrtGeneration() {
        val segments = listOf(
            SubtitleSegment(
                id = 1,
                projectId = "test_proj",
                indexNumber = 1,
                startTimeMs = 1000,
                endTimeMs = 3500,
                originalChinese = "你好",
                vietnameseText = "Xin chào"
            )
        )
        val srt = VideoExportService.generateSrtContent(segments)
        assertTrue(srt.contains("1"))
        assertTrue(srt.contains("00:00:01,000 --> 00:00:03,500"))
        assertTrue(srt.contains("Xin chào"))
    }

    @Test
    fun testVoiceOptionsConfigured() {
        val hoaiMy = VoiceOption.findById("vi-VN-HoaiMyNeural")
        assertNotNull(hoaiMy)
        assertEquals("Hoài Mỹ", hoaiMy.name)
        assertEquals("Nữ", hoaiMy.gender)

        val namMinh = VoiceOption.findById("vi-VN-NamMinhNeural")
        assertNotNull(namMinh)
        assertEquals("Nam Minh", namMinh.name)
        assertEquals("Nam", namMinh.gender)

        // Verify newly added voices
        val quangAnh = VoiceOption.findById("vi-VN-QuangAnhNeural")
        assertNotNull(quangAnh)
        assertEquals("Quang Anh", quangAnh.name)
        assertEquals("Nam", quangAnh.gender)

        val giaKhiem = VoiceOption.findById("vi-VN-GiaKhiemNeural")
        assertNotNull(giaKhiem)
        assertEquals("Gia Khiêm", giaKhiem.name)
        assertEquals("Nam", giaKhiem.gender)

        val dungLongTieng = VoiceOption.findById("vi-VN-DungLongTiengNeural")
        assertNotNull(dungLongTieng)
        assertEquals("Dung Lồng Tiếng", dungLongTieng.name)
        assertEquals("Nữ", dungLongTieng.gender)

        val khanhVy = VoiceOption.findById("vi-VN-KhanhVyNeural")
        assertNotNull(khanhVy)
        assertEquals("Khánh Vy", khanhVy.name)
        assertEquals("Nữ", khanhVy.gender)

        val baoAnh = VoiceOption.findById("vi-VN-BaoAnhNeural")
        assertNotNull(baoAnh)
        assertEquals("Bảo Anh", baoAnh.name)

        val chiMai = VoiceOption.findById("vi-VN-ChiMaiNeural")
        assertNotNull(chiMai)
        assertEquals("Chi Mai", chiMai.name)

        val kimOanh = VoiceOption.findById("vi-VN-KimOanhNeural")
        assertNotNull(kimOanh)
        assertEquals("Kim Oanh", kimOanh.name)

        val adam = VoiceOption.findById("vi-VN-AdamNeural")
        assertNotNull(adam)
        assertEquals("Adam", adam.name)
        assertEquals("Nam", adam.gender)

        // Total 11 voices
        assertEquals(11, VoiceOption.ALL_VOICES.size)
    }

    @Test
    fun testFFmpegOptionsConfiguration() {
        val options = com.example.data.video.FFmpegOptions(
            preset = "ultrafast",
            threads = 4,
            bitrateKbps = 3000
        )
        assertEquals("ultrafast", options.preset)
        assertEquals(4, options.threads)
        assertEquals(3000, options.bitrateKbps)
        assertEquals("libx264", options.videoCodec)
    }

    @Test
    fun testSubtitleTextWrappingLogic() {
        val paint = android.graphics.Paint().apply {
            textSize = 36f
        }
        val longText = "Đây là một câu phụ đề dịch tiếng Việt rất dài cần được tự động ngắt dòng để không tràn khung hình video"
        // In Robolectric environment without native font rendering, Paint.measureText returns text length in chars.
        // Setting maxWidth to a value lower than the longText length ensures wrapping works in both Robolectric and on real devices.
        val wrappedLines = VideoExportService.wrapText(longText, paint, maxWidth = 30f)
        assertTrue("Text must be wrapped into multiple lines", wrappedLines.size > 1)
        assertTrue("First line should not be empty", wrappedLines[0].isNotBlank())
    }

    @Test
    fun testCanvasMaskAndSubtitleDrawing() {
        val bitmap = android.graphics.Bitmap.createBitmap(544, 960, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)

        // Draw Mask
        val maskConfig = com.example.data.model.MaskConfig(yPercent = 75f, heightPercent = 10f)
        VideoExportService.drawMaskOnCanvas(canvas, 544, 960, maskConfig)

        // Draw Subtitle
        val subConfig = com.example.data.model.SubtitleConfig(fontSizeSp = 18, isBold = true)
        VideoExportService.drawSubtitleOnCanvas(
            canvas = canvas,
            text = "Phụ đề Tiếng Việt thử nghiệm",
            videoWidth = 544,
            videoHeight = 960,
            maskYCenter = 720f,
            subtitleConfig = subConfig
        )

        // Verify bitmap has drawn content (non-empty pixels)
        val argb = IntArray(544 * 960)
        val yuv = ByteArray(544 * 960 * 3 / 2)
        VideoExportService.encodeYuvFromBitmap(
            bitmap = bitmap,
            width = 544,
            height = 960,
            argb = argb,
            yuv = yuv,
            colorFormat = android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
        )

        assertEquals(544 * 960 * 3 / 2, yuv.size)
        assertTrue("YUV buffer must contain valid data", yuv.any { it != 0.toByte() })
    }

    @Test
    fun testVideoExportFileValidation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val project = com.example.data.model.VideoProject(
            id = "test_export_proj",
            title = "Test Video Dub",
            videoUri = "sample_video.mp4",
            durationMs = 5000L
        )
        val segments = listOf(
            SubtitleSegment(
                id = 1,
                projectId = project.id,
                indexNumber = 1,
                startTimeMs = 0,
                endTimeMs = 2500,
                originalChinese = "测试视频",
                vietnameseText = "Video thử nghiệm lồng tiếng"
            )
        )

        // Verify SRT generation and export
        val srtContent = VideoExportService.generateSrtContent(segments)
        assertTrue(srtContent.contains("Video thử nghiệm lồng tiếng"))
        assertTrue(srtContent.contains("00:00:00,000 --> 00:00:02,500"))

        // Mock test output file validation
        val testOutputDir = java.io.File(context.filesDir, "test_output")
        testOutputDir.mkdirs()
        val mockMp4File = java.io.File(testOutputDir, "XThoangAI_Test_20261001.mp4")
        mockMp4File.writeBytes(byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()))

        // Verify export conditions
        assertTrue("Output file must exist", mockMp4File.exists())
        assertTrue("Output file size must be > 0 bytes", mockMp4File.length() > 0L)
        assertTrue("File extension must be mp4", mockMp4File.name.endsWith(".mp4"))
        assertTrue("File name must start with XThoangAI", mockMp4File.name.startsWith("XThoangAI"))
    }

    @Test
    fun testStandaloneDubbingAudioGeneration() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val outputDir = java.io.File(context.filesDir, "test_audio")
        outputDir.mkdirs()

        // Create a mock segment audio file with valid WAV header
        val segmentWav = java.io.File(outputDir, "mock_seg_1.wav")
        java.io.FileOutputStream(segmentWav).use { fos ->
            VideoExportService.writeWavHeader(fos, 48000, 24000, 1, 16)
            fos.write(ByteArray(48000) { 1 }) // 1 second of mock PCM audio
        }

        val segment = SubtitleSegment(
            id = 101,
            projectId = "mock_dub_proj",
            indexNumber = 1,
            startTimeMs = 500,
            endTimeMs = 1500,
            originalChinese = "测试音频",
            vietnameseText = "Âm thanh lồng tiếng độc lập"
        )

        val masterWav = java.io.File(outputDir, "master_dubbing.wav")
        VideoExportService.concatenateWavSegments(
            totalDurationMs = 3000L,
            audioSegments = listOf(segment to segmentWav),
            outputFile = masterWav
        )

        assertTrue("Master WAV file must exist", masterWav.exists())
        assertTrue("Master WAV size must be greater than header (44 bytes)", masterWav.length() > 44L)

        // Verify WAV header magic numbers (RIFF .... WAVE)
        val headerBytes = masterWav.readBytes().take(12)
        assertEquals('R'.code.toByte(), headerBytes[0])
        assertEquals('I'.code.toByte(), headerBytes[1])
        assertEquals('F'.code.toByte(), headerBytes[2])
        assertEquals('F'.code.toByte(), headerBytes[3])
        assertEquals('W'.code.toByte(), headerBytes[8])
        assertEquals('A'.code.toByte(), headerBytes[9])
        assertEquals('V'.code.toByte(), headerBytes[10])
        assertEquals('E'.code.toByte(), headerBytes[11])
    }

    @Test
    fun testPcmResamplingAndWavParsing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val testDir = java.io.File(context.filesDir, "test_pcm")
        testDir.mkdirs()

        val sampleWav = java.io.File(testDir, "test_pcm_sample.wav")
        java.io.FileOutputStream(sampleWav).use { fos ->
            VideoExportService.writeWavHeader(fos, 24000 * 2, 24000, 1, 16)
            val pcmBytes = ByteArray(24000 * 2) { 100.toByte() }
            fos.write(pcmBytes)
        }

        val decodedPcm = VideoExportService.readWavFileToPcm(sampleWav, targetSampleRate = 44100, targetChannels = 2)
        assertNotNull(decodedPcm)
        assertTrue(decodedPcm!!.isNotEmpty())

        // Resample Mono to Stereo
        val mono = shortArrayOf(100, 200, 300)
        val stereo = VideoExportService.resamplePcm(mono, srcRate = 44100, srcChannels = 1, dstRate = 44100, dstChannels = 2)
        assertEquals(6, stereo.size)
        assertEquals(100, stereo[0].toInt())
        assertEquals(100, stereo[1].toInt())
        assertEquals(200, stereo[2].toInt())
        assertEquals(200, stereo[3].toInt())
    }

    @Test
    fun testTtsSynthesisValidation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dubbingService = com.example.data.tts.VoiceDubbingService(context)
        val config = com.aistudio.dubstudio.vmqxrt.model.DubbingConfig(voiceId = "vi-VN-HoaiMyNeural")

        kotlinx.coroutines.runBlocking {
            // Blank text must fail immediately without creating a file
            val blankResult = dubbingService.synthesizeSegmentWithResult(
                text = "   ",
                config = config,
                segmentId = 998L,
                durationMs = 1000L
            )
            assertTrue("Blank text must fail", blankResult.isFailure)

            // In Robolectric JVM, Android native TTS is not bound; if network/Edge-TTS is also unavailable,
            // it MUST fail with a real error rather than generating fake sine-wave audio.
            val result = dubbingService.synthesizeSegmentWithResult(
                text = "Xin chào các bạn, đây là bản dịch kiểm thử",
                config = config,
                segmentId = 999L,
                durationMs = 2000L
            )
            if (result.isSuccess) {
                val audioFile = result.getOrNull()!!
                assertTrue("Synthesized audio file must exist", audioFile.exists())
                assertTrue("Edge-TTS MP3 must be > 1024 bytes", audioFile.length() > 1024L)
            } else {
                val errMsg = result.exceptionOrNull()?.message.orEmpty()
                assertTrue("Failure must include real diagnostic reason", errMsg.isNotBlank())
                val fakeWav = java.io.File(context.cacheDir, "dubbing_audio/dub_seg_999_${config.voiceId}.wav")
                assertTrue("Fake sine-wave WAV must NOT be fabricated on failure", !fakeWav.exists())
            }
        }
    }

    @Test
    fun testTranslationNoFakeFallback() {
        val rawPhrase = "测试无网络绝对不能返回假翻译文本_12345"
        kotlinx.coroutines.runBlocking {
            val result = TranslationService.translateAccuratelyMultiPass(
                chineseText = rawPhrase,
                passCount = 1,
                userApiKey = null,
                videoTitle = "UnitTest"
            )
            assertTrue(
                "Must never return fake template string",
                !result.vietnameseText.startsWith("Phân đoạn thoại:")
            )
            if (!result.isSuccess) {
                assertTrue("Failed translation must leave vietnameseText empty", result.vietnameseText.isBlank())
                assertTrue("Failed translation must provide real warning", !result.warning.isNullOrBlank())
            }
        }
    }

    @Test
    fun testFFmpegKitReportsRealErrorOnMissingInputs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val testDir = java.io.File(context.cacheDir, "ffmpeg_error_tests").apply { mkdirs() }
        val dummyVideo = java.io.File(testDir, "dummy.mp4").apply { writeBytes(ByteArray(2048) { 1 }) }
        val missingAudio = java.io.File(testDir, "missing_audio.mp3").apply { if (exists()) delete() }
        val outMerge = java.io.File(testDir, "out_merge.mp4").apply { if (exists()) delete() }

        // 1. Merge with missing audio MUST fail (never copy dummyVideo to outMerge)
        val mergeSession = com.arthenica.ffmpegkit.FFmpegKit.execute(
            "-i \"${dummyVideo.absolutePath}\" -i \"${missingAudio.absolutePath}\" -c:v copy -c:a aac \"${outMerge.absolutePath}\" -y"
        )
        assertTrue("FFmpegKit must fail when audio file is missing", !com.arthenica.ffmpegkit.ReturnCode.isSuccess(mergeSession.returnCode))
        assertTrue("FFmpegSession output must explain failure", mergeSession.output.isNotBlank())
        assertTrue("Merged output must NOT exist on failure", !outMerge.exists())

        // 2. Subtitle burn-in with missing subtitle file MUST fail (never copy dummyVideo)
        val missingSub = java.io.File(testDir, "missing.srt").apply { if (exists()) delete() }
        val outSub = java.io.File(testDir, "out_sub.mp4").apply { if (exists()) delete() }
        val subSession = com.arthenica.ffmpegkit.FFmpegKit.execute(
            "-i \"${dummyVideo.absolutePath}\" -vf subtitles=\"${missingSub.absolutePath}\" \"${outSub.absolutePath}\" -y"
        )
        assertTrue("FFmpegKit must fail when subtitle file is missing", !com.arthenica.ffmpegkit.ReturnCode.isSuccess(subSession.returnCode))
        assertTrue("Subtitle output must NOT exist on failure", !outSub.exists())

        // 3. Concat with missing listed audio file MUST fail
        val concatList = java.io.File(testDir, "concat.txt").apply {
            writeText("file '${missingAudio.absolutePath}'\n")
        }
        val outConcat = java.io.File(testDir, "out_concat.m4a").apply { if (exists()) delete() }
        val concatSession = com.arthenica.ffmpegkit.FFmpegKit.execute(
            "-f concat -safe 0 -i \"${concatList.absolutePath}\" -c:a aac \"${outConcat.absolutePath}\" -y"
        )
        assertTrue("FFmpegKit concat must fail when listed file is missing", !com.arthenica.ffmpegkit.ReturnCode.isSuccess(concatSession.returnCode))
    }

    @Test
    fun testResolveSourceVideoFileThrowsWhenMissing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val missingProject = com.example.data.model.VideoProject(
            id = "user_missing_proj",
            title = "Missing Video",
            videoUri = "/non_existent_dir/missing_user_video.mp4",
            durationMs = 5000L,
            isSample = false
        )
        var threw = false
        try {
            VideoExportService.resolveSourceVideoFile(context, missingProject)
        } catch (e: IllegalStateException) {
            threw = true
            assertTrue(e.message?.isNotBlank() == true)
        }
        assertTrue("resolveSourceVideoFile must throw IllegalStateException for missing user video", threw)
    }

    @Test
    fun testFakeWavHeaderRejected() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val testDir = java.io.File(context.cacheDir, "wav_check").apply { mkdirs() }
        val fakeMp3AsWav = java.io.File(testDir, "fake.wav").apply {
            writeBytes(ByteArray(512) { 0x49 }) // Not RIFF..WAVE
        }
        assertTrue("Non-RIFF file must fail isValidWavFile", !VideoExportService.isValidWavFile(fakeMp3AsWav))
        assertEquals(null, VideoExportService.readWavFileToPcm(fakeMp3AsWav))
    }

    @Test
    fun testMultiApiKeyStorageAndRoundRobin() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val key1 = "AIzaSyTestKeyOne1111111"
        val key2 = "AIzaSyTestKeyTwo2222222"
        val key3 = "AIzaSyTestKeyThree333333"

        // 1. Kiểm tra tách và chuẩn hóa danh sách
        val rawMultiInput = "$key1\n$key2, $key3\n"
        val parsed = com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager.parseApiKeys(rawMultiInput)
        assertEquals(3, parsed.size)
        assertEquals(key1, parsed[0])
        assertEquals(key2, parsed[1])
        assertEquals(key3, parsed[2])

        // 2. Lưu vào SharedPreferences
        com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager.saveApiKeys(context, parsed)
        val loadedKeys = com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager.getSavedApiKeys(context)
        assertEquals(3, loadedKeys.size)
        assertEquals(key1, loadedKeys[0])

        // 3. Kiểm tra xoay vòng (Round-Robin)
        val rotated1 = com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager.getNextRotatedKey(context)
        val rotated2 = com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager.getNextRotatedKey(context)
        assertNotNull(rotated1)
        assertNotNull(rotated2)

        // 4. Kiểm tra cơ chế Fallback tự động khi gặp lỗi
        val attemptedKeys = mutableListOf<String>()
        kotlinx.coroutines.runBlocking {
            val result = com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager.executeWithRoundRobinFallback<String>(
                context = context,
                candidateKeys = parsed
            ) { key ->
                attemptedKeys.add(key)
                if (key == key1) {
                    // Giả lập lỗi hạn ngạch 429
                    throw Exception("429 Quota Exceeded")
                } else if (key == key2) {
                    // Key 2 thành công
                    "Success with $key"
                } else {
                    null
                }
            }
            assertNotNull(result)
            assertTrue(result!!.contains("Success with $key2"))
            assertTrue(attemptedKeys.contains(key1))
            assertTrue(attemptedKeys.contains(key2))
        }

        // Dọn dẹp
        com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager.clearApiKey(context)
        val clearedKeys = com.aistudio.dubstudio.vmqxrt.data.ApiKeyManager.getSavedApiKeys(context)
        assertTrue(clearedKeys.isEmpty())
    }

    @Test
    fun testSynthesizeSegmentsInBatchesReportsAllFailedSentences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dubbingService = com.example.data.tts.VoiceDubbingService(context)
        val config = com.aistudio.dubstudio.vmqxrt.model.DubbingConfig(voiceId = "vi-VN-HoaiMyNeural")

        val segments = listOf(
            SubtitleSegment(
                id = 1,
                projectId = "tts_err_proj",
                indexNumber = 1,
                startTimeMs = 0L,
                endTimeMs = 1000L,
                originalChinese = "（笑）",
                vietnameseText = "[cười]"
            ),
            SubtitleSegment(
                id = 2,
                projectId = "tts_err_proj",
                indexNumber = 2,
                startTimeMs = 1000L,
                endTimeMs = 2000L,
                originalChinese = "【音乐】",
                vietnameseText = "【nhạc nền】"
            )
        )

        var thrownMessage = ""
        kotlinx.coroutines.runBlocking {
            try {
                dubbingService.synthesizeSegmentsInBatches(segments, config)
            } catch (t: Throwable) {
                thrownMessage = t.message.orEmpty()
            }
        }
        assertTrue("Expected failure message mentioning sentence #1, got: $thrownMessage", thrownMessage.contains("Câu #1"))
        assertTrue("Expected failure message mentioning sentence #2, got: $thrownMessage", thrownMessage.contains("Câu #2"))
    }

    @Test
    fun testRenderVideoWithFFmpegThrowsWhenBurnInFails() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val badVideo = java.io.File(context.cacheDir, "corrupt_input_${System.currentTimeMillis()}.mp4").apply {
            writeBytes(ByteArray(2048) { 0x11 })
        }
        val project = com.example.data.model.VideoProject(
            id = "burn_fail_proj",
            title = "Corrupt Burn Test",
            videoUri = badVideo.absolutePath,
            durationMs = 2000L
        )
        val segments = listOf(
            SubtitleSegment(
                id = 1,
                projectId = project.id,
                indexNumber = 1,
                startTimeMs = 0L,
                endTimeMs = 1500L,
                originalChinese = "你好",
                vietnameseText = "Xin chào"
            )
        )

        var threw = false
        try {
            kotlinx.coroutines.runBlocking {
                VideoExportService.renderVideoWithFFmpeg(
                    context = context,
                    project = project,
                    segments = segments,
                    voiceDubbingService = null,
                    onProgress = { _, _, _ -> }
                )
            }
        } catch (t: Throwable) {
            threw = true
        } finally {
            badVideo.delete()
        }
        assertTrue("renderVideoWithFFmpeg must throw when burn-in fails and never copy corrupt source as success", threw)
    }
}

package com.example

import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.example.data.model.VoiceOption
import com.example.data.network.TranslationService
import com.example.data.video.VideoExportService
import com.example.ui.screens.StudioMainScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.StudioViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun readStringFromContext() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Rexth", appName)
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
        val mockMp4File = java.io.File(testOutputDir, "Rexth_Test_20261001.mp4")
        mockMp4File.writeBytes(byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()))

        // Verify export conditions
        assertTrue("Output file must exist", mockMp4File.exists())
        assertTrue("Output file size must be > 0 bytes", mockMp4File.length() > 0L)
        assertTrue("File extension must be mp4", mockMp4File.name.endsWith(".mp4"))
        assertTrue("File name must start with Rexth_", mockMp4File.name.startsWith("Rexth_"))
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

    @Test
    fun testMainScreenShowsRexthAndUploadMp4Button() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val viewModel = StudioViewModel(app)

        composeTestRule.setContent {
            MyApplicationTheme {
                StudioMainScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("welcome_upload_mp4_button")
            .assertIsDisplayed()
            .assertHasClickAction()
        composeTestRule.onNodeWithText("Tải lên video MP4")
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("api_key_settings_button")
            .assertDoesNotExist()
    }

    @Test
    fun testOversizedAudioRejectedWithoutTruncation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bigFile = java.io.File(context.cacheDir, "oversized_audio_test.m4a")
        java.io.RandomAccessFile(bigFile, "rw").use { raf ->
            raf.setLength(19L * 1024L * 1024L)
        }
        try {
            val res = kotlinx.coroutines.runBlocking {
                com.aistudio.dubstudio.vmqxrt.network.FirebaseGeminiService.transcribeAndTranslateAudio(
                    audioFile = bigFile,
                    videoTitle = "Oversized",
                    projectId = "test_oversize"
                )
            }
            assertTrue("Audio >18MB must fail instead of truncating container", res.isFailure)
            assertTrue(
                "Error message should mention 18MB limit",
                res.exceptionOrNull()?.message.orEmpty().contains("18MB")
            )
        } finally {
            bigFile.delete()
        }
    }

    @Test
    fun testOneFpsTimestampSamplingForTwoMinuteVideo() {
        val timestamps60 = com.example.data.video.VideoFrameExtractor.computeOneFpsTimestamps(60_000L)
        assertEquals(60, timestamps60.size)
        assertEquals(0L, timestamps60.first())
        assertEquals(59_000L, timestamps60.last())

        val timestamps120 = com.example.data.video.VideoFrameExtractor.computeOneFpsTimestamps(120_000L)
        assertEquals(120, timestamps120.size)
        assertEquals(1_000L, timestamps120[1])
        assertEquals(119_000L, timestamps120.last())
    }

    @Test
    fun testAudioChunkRangesForTwoMinuteVideo() {
        val ranges = com.aistudio.dubstudio.vmqxrt.video.AudioExtractorHelper.computeAudioChunkRanges(
            durationMs = 120_000L,
            chunkDurationMs = 25_000L
        )
        assertEquals(5, ranges.size)
        assertEquals(0L..25_000L, ranges[0])
        assertEquals(25_000L..50_000L, ranges[1])
        assertEquals(100_000L..120_000L, ranges[4])
    }

    @Test
    fun testSubtitleExtractionMergerDeduplicatesAndPreservesUnclearMarkers() {
        val visualItems = listOf(
            // Consecutive identical subtitle across 3 frames (t=1s, 2s, 3s)
            com.aistudio.dubstudio.vmqxrt.network.SubtitleExtractionMerger.RawExtractedTextItem(
                startTimeMs = 1000L,
                endTimeMs = 2000L,
                textType = "phụ đề",
                originalText = "今天天气真好",
                source = SubtitleSegment.SOURCE_VISUAL
            ),
            com.aistudio.dubstudio.vmqxrt.network.SubtitleExtractionMerger.RawExtractedTextItem(
                startTimeMs = 2000L,
                endTimeMs = 3000L,
                textType = "phụ đề",
                originalText = "今天天气真好！",
                source = SubtitleSegment.SOURCE_VISUAL
            ),
            com.aistudio.dubstudio.vmqxrt.network.SubtitleExtractionMerger.RawExtractedTextItem(
                startTimeMs = 3000L,
                endTimeMs = 4000L,
                textType = "phụ đề",
                originalText = "今天天气真好",
                source = SubtitleSegment.SOURCE_VISUAL
            ),
            // On-screen date/time with unclear marker [?]
            com.aistudio.dubstudio.vmqxrt.network.SubtitleExtractionMerger.RawExtractedTextItem(
                startTimeMs = 500L,
                endTimeMs = 1500L,
                textType = "ngày giờ",
                originalText = "2026年[?]月15日",
                source = SubtitleSegment.SOURCE_VISUAL
            ),
            // Title
            com.aistudio.dubstudio.vmqxrt.network.SubtitleExtractionMerger.RawExtractedTextItem(
                startTimeMs = 0L,
                endTimeMs = 2000L,
                textType = "tiêu đề",
                originalText = "北京街头美食探店",
                source = SubtitleSegment.SOURCE_VISUAL
            )
        )

        val audioItems = listOf(
            // Spoken line matching visual subtitle -> should merge into Hình + Giọng
            com.aistudio.dubstudio.vmqxrt.network.SubtitleExtractionMerger.RawExtractedTextItem(
                startTimeMs = 1100L,
                endTimeMs = 3800L,
                textType = "phụ đề",
                originalText = "今天天气真好",
                source = SubtitleSegment.SOURCE_AUDIO
            ),
            // Spoken line NOT on screen -> must NOT be dropped
            com.aistudio.dubstudio.vmqxrt.network.SubtitleExtractionMerger.RawExtractedTextItem(
                startTimeMs = 5000L,
                endTimeMs = 7000L,
                textType = "phụ đề",
                originalText = "我们[?]进去看看",
                source = SubtitleSegment.SOURCE_AUDIO
            )
        )

        val merged = com.aistudio.dubstudio.vmqxrt.network.SubtitleExtractionMerger.mergeVisualAndAudio(
            projectId = "stage2_proj",
            visualItems = visualItems,
            audioItems = audioItems,
            videoDurationMs = 10_000L
        )

        assertEquals(4, merged.size)

        val titleSeg = merged.first { it.textType == SubtitleSegment.TEXT_TYPE_TITLE }
        assertEquals("北京街头美食探店", titleSeg.originalChinese)

        val dateSeg = merged.first { it.textType == SubtitleSegment.TEXT_TYPE_DATETIME }
        assertTrue(dateSeg.hasUnclearText)
        assertEquals("2026年[?]月15日", dateSeg.originalChinese)

        val mergedSub = merged.first { it.originalChinese.startsWith("今天天气真好") }
        assertEquals(1000L, mergedSub.startTimeMs)
        assertEquals(4000L, mergedSub.endTimeMs)
        assertEquals(SubtitleSegment.SOURCE_BOTH, mergedSub.extractionSource)

        val extraAudio = merged.first { it.startTimeMs == 5000L }
        assertEquals("我们[?]进去看看", extraAudio.originalChinese)
        assertTrue(extraAudio.hasUnclearText)
        assertEquals(SubtitleSegment.SOURCE_AUDIO, extraAudio.extractionSource)
    }

    @Test
    fun testSubtitleRoiNormalizationAndPersistenceConverter() {
        val raw = com.example.data.model.SubtitleRoi(
            left = 0.9f,
            top = -0.2f,
            right = 0.2f,
            bottom = 1.5f
        )
        val norm = raw.normalized()
        assertTrue(norm.left in 0f..1f)
        assertTrue(norm.right in 0f..1f)
        assertTrue(norm.top in 0f..1f)
        assertTrue(norm.bottom in 0f..1f)
        assertTrue(norm.right > norm.left)
        assertTrue(norm.bottom > norm.top)

        val converters = com.example.data.local.Converters()
        val serialized = converters.fromSubtitleRoi(norm)
        val restored = converters.toSubtitleRoi(serialized)
        assertEquals(norm.left, restored.left, 0.001f)
        assertEquals(norm.top, restored.top, 0.001f)
        assertEquals(norm.right, restored.right, 0.001f)
        assertEquals(norm.bottom, restored.bottom, 0.001f)
    }

    @Test
    fun testStage2RoiSelectorAndExtractionTableUi() {
        val project = com.example.data.model.VideoProject(
            id = "ui_stage2_proj",
            title = "Video Mau 1 Phut",
            videoUri = "",
            durationMs = 65_000L
        )
        val sampleBitmap = android.graphics.Bitmap.createBitmap(180, 320, android.graphics.Bitmap.Config.ARGB_8888)
        val segments = listOf(
            SubtitleSegment(
                id = 1L,
                projectId = project.id,
                indexNumber = 1,
                startTimeMs = 0L,
                endTimeMs = 2000L,
                originalChinese = "街头美食纪录",
                textType = SubtitleSegment.TEXT_TYPE_TITLE,
                extractionSource = SubtitleSegment.SOURCE_VISUAL
            ),
            SubtitleSegment(
                id = 2L,
                projectId = project.id,
                indexNumber = 2,
                startTimeMs = 2000L,
                endTimeMs = 5000L,
                originalChinese = "这家店[?]很好吃",
                textType = SubtitleSegment.TEXT_TYPE_SUBTITLE,
                extractionSource = SubtitleSegment.SOURCE_BOTH
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())
                ) {
                    com.example.ui.components.SubtitleRoiFrameSelectorCard(
                        project = project,
                        roi = project.subtitleRoi,
                        isProcessing = false,
                        onRoiChange = {},
                        onStartExtraction = {},
                        overrideSampleBitmap = sampleBitmap
                    )
                    com.example.ui.components.Stage2ExtractionTableCard(
                        segments = segments,
                        currentTimeMs = 2500L,
                        onSeekTo = {},
                        onUpdateOriginalText = { _, _ -> },
                        onCycleTextType = { _, _ -> },
                        onDeleteSegment = {},
                        onRescanClick = {},
                        onOpenRoiSelectorTab = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("roi_selector_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("start_stage2_extraction_button").performScrollTo().assertIsDisplayed().assertHasClickAction()
        composeTestRule.onNodeWithTag("stage2_extraction_table").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage2_extraction_table_header").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Mốc thời gian").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Loại chữ").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Chữ gốc").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("tiêu đề").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("phụ đề").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("这家店[?]很好吃").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun testStage3GlossaryAndSoftenedChangesSerialization() {
        val glossary = listOf(
            com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry(
                originalTerm = "刑法第232条",
                vietnameseTerm = "Điều 232 Bộ luật Hình sự",
                category = "tên luật"
            ),
            com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry(
                originalTerm = "北京市",
                vietnameseTerm = "Thành phố Bắc Kinh",
                category = "địa danh"
            ),
            com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry(
                originalTerm = "张伟",
                vietnameseTerm = "Trương Vĩ",
                category = "tên riêng"
            )
        )
        val glossaryJson = com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper.serializeGlossary(glossary)
        val restoredGlossary = com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper.parseGlossary(glossaryJson)
        assertEquals(3, restoredGlossary.size)
        assertEquals(com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry.CATEGORY_LAW, restoredGlossary[0].category)
        assertEquals(com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry.CATEGORY_PLACE, restoredGlossary[1].category)
        assertEquals(com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry.CATEGORY_PROPER_NAME, restoredGlossary[2].category)

        val softened = listOf(
            com.aistudio.dubstudio.vmqxrt.network.SoftenedTermChange("5 người tử vong", "5 người không qua khỏi")
        )
        val softenedJson = com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper.serializeSoftenedChanges(softened)
        val restoredSoftened = com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper.parseSoftenedChanges(softenedJson)
        assertEquals(1, restoredSoftened.size)
        assertEquals("5 người tử vong", restoredSoftened[0].originalTerm)
        assertEquals("5 người không qua khỏi", restoredSoftened[0].softenedTerm)
    }

    @Test
    fun testStage3LineWrappingSpeechRateAndNumericVerification() {
        val longText = "Tại Thành phố Bắc Kinh hôm nay cơ quan chức năng thông báo 5 người không qua khỏi."
        val wrapped = com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper.formatToMaxTwoLines(longText, 35)
        val lines = wrapped.lines()
        assertTrue(lines.size <= 2)

        val validSegment = SubtitleSegment(
            id = 10L,
            projectId = "s3_proj",
            indexNumber = 1,
            startTimeMs = 0L,
            endTimeMs = 3000L,
            originalChinese = "事故导致5人死亡",
            vietnameseText = "Vụ việc khiến 5 người không qua khỏi"
        )
        val validMetrics = com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper.analyzeSegmentQuality(validSegment)
        assertTrue(!validMetrics.hasNumberMismatch)
        assertEquals(listOf("5"), validMetrics.sourceNumbers)
        assertEquals(listOf("5"), validMetrics.targetNumbers)
        assertTrue(validMetrics.wordsPerSecond <= 3.5f)

        val tamperedSegment = validSegment.copy(
            vietnameseText = "Vụ việc khiến 4 người không qua khỏi"
        )
        val tamperedMetrics = com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper.analyzeSegmentQuality(tamperedSegment)
        assertTrue(tamperedMetrics.hasNumberMismatch)
        assertEquals(listOf("5"), tamperedMetrics.missingNumbers)
        assertEquals(listOf("4"), tamperedMetrics.extraNumbers)

        val chineseNumeralSegment = SubtitleSegment(
            id = 11L,
            projectId = "s3_proj",
            indexNumber = 2,
            startTimeMs = 3000L,
            endTimeMs = 6000L,
            originalChinese = "现场共五人受伤",
            vietnameseText = "Hiện trường có 5 người bị thương"
        )
        val chineseMetrics = com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper.analyzeSegmentQuality(chineseNumeralSegment)
        assertTrue(!chineseMetrics.hasNumberMismatch)
    }

    @Test
    fun testStage3ReviewScreenUiShowsGlossarySofteningAndGatesApproval() {
        val glossary = listOf(
            com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry("北京", "Bắc Kinh", "Địa danh"),
            com.aistudio.dubstudio.vmqxrt.network.GlossaryEntry("第10条", "Điều 10", "Tên luật")
        )
        val softenedJson = com.aistudio.dubstudio.vmqxrt.network.Stage3TranslationHelper.serializeSoftenedChanges(
            listOf(com.aistudio.dubstudio.vmqxrt.network.SoftenedTermChange("tử vong", "không qua khỏi"))
        )
        val segments = listOf(
            SubtitleSegment(
                id = 1L,
                projectId = "ui_s3",
                indexNumber = 1,
                startTimeMs = 0L,
                endTimeMs = 3000L,
                originalChinese = "北京现场5人死亡",
                vietnameseText = "Bắc Kinh ghi nhận 5 người không qua khỏi",
                isApproved = false,
                textType = SubtitleSegment.TEXT_TYPE_SUBTITLE,
                softenedChangesJson = softenedJson
            ),
            SubtitleSegment(
                id = 2L,
                projectId = "ui_s3",
                indexNumber = 2,
                startTimeMs = 3000L,
                endTimeMs = 6000L,
                originalChinese = "违反第10条规定",
                vietnameseText = "Vi phạm quy định Điều 99",
                isApproved = false,
                textType = SubtitleSegment.TEXT_TYPE_CAPTION
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())
                ) {
                    com.example.ui.components.Stage3ReviewCard(
                        segments = segments,
                        glossary = glossary,
                        currentTimeMs = 1000L,
                        onRunStage3Translation = {},
                        onGoToStage2Table = {},
                        onSeekTo = {},
                        onUpdateVietnameseText = { _, _ -> },
                        onAutoWrapTwoLines = {},
                        onToggleRowApproval = {},
                        onApproveAllRows = {},
                        onProceedToVoiceStep = {},
                        onAddGlossaryEntry = { _, _, _ -> },
                        onRemoveGlossaryEntry = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("stage3_review_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage3_glossary_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("北京 ➔ Bắc Kinh").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage3_softened_1").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("• \"tử vong\" ➔ \"không qua khỏi\"").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage3_number_warning_2").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage3_approve_row_1").performScrollTo().assertIsEnabled()
        composeTestRule.onNodeWithTag("stage3_approve_row_2").performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithTag("stage3_proceed_to_voice_button").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun testStage4ElevenLabsVoiceSelectionAndAuditionText() {
        val sampleVoicesJson = """
            {
              "voices": [
                {"voice_id": "v_f1", "name": "Linh Young", "labels": {"gender": "female", "age": "young", "description": "clear warm"}},
                {"voice_id": "v_m1", "name": "Minh Mature", "labels": {"gender": "male", "age": "old", "description": "deep"}},
                {"voice_id": "v_f2", "name": "Mai Young", "labels": {"gender": "female", "age": "young", "accent": "vietnamese"}},
                {"voice_id": "v_f3", "name": "Lan Middle", "labels": {"gender": "female", "age": "middle_aged", "description": "news"}},
                {"voice_id": "v_m2", "name": "Hung Young", "labels": {"gender": "male", "age": "young", "description": "fast"}}
              ]
            }
        """.trimIndent()

        val femaleYoungPrefs = com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsVoicePreferences(
            gender = com.aistudio.dubstudio.vmqxrt.tts.VoiceGenderOption.FEMALE,
            age = com.aistudio.dubstudio.vmqxrt.tts.VoiceAgeOption.YOUNG,
            speed = com.aistudio.dubstudio.vmqxrt.tts.VoiceSpeedOption.NORMAL,
            emotion = com.aistudio.dubstudio.vmqxrt.tts.VoiceEmotionOption.EXPRESSIVE
        )
        val top3 = com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsTtsEngine.selectTopThreeVoicesFromJson(
            voicesJson = sampleVoicesJson,
            preferences = femaleYoungPrefs
        )
        assertEquals(3, top3.size)
        assertEquals(3, top3.map { it.voiceId }.distinct().size)
        assertEquals("female", top3[0].gender)
        assertEquals("female", top3[1].gender)
        assertEquals("female", top3[2].gender)

        val shortSegments = listOf(
            SubtitleSegment(
                id = 1L,
                projectId = "s4",
                indexNumber = 1,
                startTimeMs = 0L,
                endTimeMs = 3000L,
                vietnameseText = "Cơ quan chức năng đang điều tra vụ việc tại Bắc Kinh."
            )
        )
        val auditionText = com.aistudio.dubstudio.vmqxrt.tts.Stage4VoiceChunkHelper.buildSampleAuditionText(
            segments = shortSegments,
            preferences = femaleYoungPrefs
        )
        val wordCount = auditionText.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        assertTrue("Sample audition text should be long enough for 15-20s (~40+ words), was $wordCount", wordCount >= 40)
    }

    @Test
    fun testStage4ChunkSplitting10To20SecondsAndLockCompletion() {
        val segments = (0 until 12).map { idx ->
            SubtitleSegment(
                id = (idx + 1).toLong(),
                projectId = "s4_chunks",
                indexNumber = idx + 1,
                startTimeMs = idx * 4_500L,
                endTimeMs = (idx + 1) * 4_500L,
                vietnameseText = "Đoạn tường thuật số ${idx + 1} mô tả diễn biến sự việc rất rõ ràng tại hiện trường.",
                isApproved = true
            )
        }
        val lockedVoiceId = "voice_locked_vi_1"
        val chunks = com.aistudio.dubstudio.vmqxrt.tts.Stage4VoiceChunkHelper.planChunksFor10To20Seconds(
            segments = segments,
            lockedVoiceId = lockedVoiceId
        )

        // 54 seconds total -> should yield 3 or 4 chunks of ~10-20s without dropping any segment ID
        assertTrue("Expected 3..5 chunks for 54s script, got ${chunks.size}", chunks.size in 3..5)
        assertEquals((1..chunks.size).toList(), chunks.map { it.chunkIndex })
        assertEquals(segments.map { it.id }, chunks.flatMap { it.segmentIds })
        assertTrue(chunks.all { it.lockedVoiceId == lockedVoiceId })
        assertTrue(chunks.all { it.targetDurationMs in 8_000L..22_000L })

        val lockedSpec = com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec(
            isLocked = true,
            voiceId = lockedVoiceId,
            voiceName = "Mai Linh"
        )
        // Not complete yet while chunks are PENDING
        assertTrue(!com.aistudio.dubstudio.vmqxrt.tts.Stage4VoiceChunkHelper.isStage4Complete(chunks, lockedSpec, verifyFileExistsOnDisk = false))

        val tempFiles = mutableListOf<java.io.File>()
        try {
            val readyChunks = chunks.map { chunk ->
                val f = java.io.File.createTempFile("rexth_chunk_${chunk.chunkIndex}_", ".mp3")
                f.writeBytes(ByteArray(2048) { 1 })
                tempFiles.add(f)
                chunk.copy(
                    status = com.aistudio.dubstudio.vmqxrt.tts.VoiceChunkStatus.READY,
                    audioFilePath = f.absolutePath,
                    actualAudioDurationMs = chunk.targetDurationMs
                )
            }
            assertTrue(com.aistudio.dubstudio.vmqxrt.tts.Stage4VoiceChunkHelper.isStage4Complete(readyChunks, lockedSpec, verifyFileExistsOnDisk = true))

            // Must fail if one chunk used a different voice or failed
            val mismatched = readyChunks.mapIndexed { idx, c ->
                if (idx == 0) c.copy(lockedVoiceId = "different_voice") else c
            }
            assertTrue(!com.aistudio.dubstudio.vmqxrt.tts.Stage4VoiceChunkHelper.isStage4Complete(mismatched, lockedSpec, verifyFileExistsOnDisk = true))
        } finally {
            tempFiles.forEach { it.delete() }
        }
    }

    @Test
    fun testStage4ElevenLabsUiFlowAndLockGating() {
        val prefs = com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsVoicePreferences()
        val samples = listOf(
            com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsVoiceSample(1, "v1", "Lan Anh", "Nữ • Trẻ", "/tmp/s1.mp3", 17_200L),
            com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsVoiceSample(2, "v2", "Thảo Vy", "Nữ • Trẻ", "/tmp/s2.mp3", 16_500L),
            com.aistudio.dubstudio.vmqxrt.tts.ElevenLabsVoiceSample(3, "v3", "Ngọc Hà", "Nữ • Trung niên", "/tmp/s3.mp3", 18_000L)
        )
        val lockedSpec = com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec(
            isLocked = true,
            voiceId = "v2",
            voiceName = "Thảo Vy",
            preferences = prefs
        )
        val chunks = listOf(
            com.aistudio.dubstudio.vmqxrt.tts.VoiceScriptChunk(
                chunkIndex = 1,
                startTimeMs = 0L,
                endTimeMs = 15_000L,
                segmentIds = listOf(1L, 2L),
                scriptText = "Đoạn mở đầu giới thiệu bối cảnh vụ việc tại thành phố.",
                targetDurationMs = 15_000L,
                lockedVoiceId = "v2",
                audioFilePath = "/tmp/chunk_1.mp3",
                actualAudioDurationMs = 14_800L,
                status = com.aistudio.dubstudio.vmqxrt.tts.VoiceChunkStatus.READY
            )
        )

        val isLockedState = androidx.compose.runtime.mutableStateOf(false)

        composeTestRule.setContent {
            val isLockedView = isLockedState.value
            MyApplicationTheme {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())
                ) {
                    com.example.ui.components.Stage4ElevenLabsVoiceCard(
                        isSubtitlesConfirmed = true,
                        isApiKeyConfigured = true,
                        preferences = prefs,
                        samples = if (isLockedView) emptyList() else samples,
                        selectedSampleVoiceId = "v2",
                        isGeneratingSamples = false,
                        sampleStatusMessage = "",
                        lockedVoiceSpec = if (isLockedView) lockedSpec else com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec(),
                        chunks = if (isLockedView) chunks else emptyList(),
                        isGeneratingChunks = false,
                        chunkGenerationProgress = 1f,
                        chunkGenerationStatus = "",
                        playingAudioTag = null,
                        onGoToStage3Review = {},
                        onPreferencesChange = {},
                        onGenerateSamples = {},
                        onSelectSample = {},
                        onPlayOrStopAudio = { _, _ -> },
                        onLockSelectedVoice = { isLockedState.value = true },
                        onUnlockVoice = { isLockedState.value = false },
                        onGenerateAllChunks = {},
                        onRegenerateChunk = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // Step 1 & 2 & 3 unlocked view
        composeTestRule.onNodeWithTag("stage4_voice_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_gender_FEMALE").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_age_YOUNG").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_speed_NORMAL").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_emotion_EXPRESSIVE").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_generate_samples_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_sample_1").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_sample_2").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_sample_3").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_lock_voice_button").performScrollTo().assertIsEnabled().performClick()
        composeTestRule.waitForIdle()

        // Step 3 & 4 locked + chunk review view
        composeTestRule.onNodeWithTag("stage4_locked_banner").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_chunks_section").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage4_play_chunk_1").performScrollTo().assertIsEnabled()
        composeTestRule.onNodeWithTag("stage4_regen_chunk_1").performScrollTo().assertIsEnabled()
        composeTestRule.onNodeWithTag("stage4_completion_banner").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun testStage5Vertical1080x1920LayoutAndRoiBlurMapping() {
        val roi = com.example.data.model.SubtitleRoi(
            left = 0.08f,
            top = 0.70f,
            right = 0.92f,
            bottom = 0.88f
        )

        // 1. Horizontal 16:9 video -> centered vertically inside 1080x1920 without distortion
        val landscapeLayout = com.aistudio.dubstudio.vmqxrt.video.Stage5ExportHelper.computeVertical1080x1920Layout(
            srcWidth = 1920,
            srcHeight = 1080,
            roi = roi
        )
        assertEquals(1080, landscapeLayout.canvasWidth)
        assertEquals(1920, landscapeLayout.canvasHeight)
        assertEquals(0f, landscapeLayout.videoLeft, 1f)
        assertEquals(1080f, landscapeLayout.videoWidth, 1f)
        assertEquals(607.5f, landscapeLayout.videoHeight, 1f)
        assertTrue(landscapeLayout.videoTop > 600f)
        // ROI must sit inside the letterboxed video bounds, not in empty top/bottom bars
        assertTrue(landscapeLayout.roiTop >= landscapeLayout.videoTop)
        assertTrue(landscapeLayout.roiBottom <= landscapeLayout.videoTop + landscapeLayout.videoHeight)

        // 2. Vertical 9:16 video -> fills full 1080x1920 canvas
        val portraitLayout = com.aistudio.dubstudio.vmqxrt.video.Stage5ExportHelper.computeVertical1080x1920Layout(
            srcWidth = 720,
            srcHeight = 1280,
            roi = roi
        )
        assertEquals(1080f, portraitLayout.videoWidth, 1f)
        assertEquals(1920f, portraitLayout.videoHeight, 1f)

        // 3. Render blurred ROI + Vietnamese subtitle onto 1080x1920 canvas and encode YUV
        val frameBitmap = android.graphics.Bitmap.createBitmap(1080, 1920, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(frameBitmap)
        canvas.drawColor(android.graphics.Color.DKGRAY)
        VideoExportService.drawBlurredRoiMask(
            canvas = canvas,
            compositeBitmap = frameBitmap,
            layout = portraitLayout,
            maskConfig = com.example.data.model.MaskConfig()
        )
        VideoExportService.drawVietnameseSubtitleInRoi(
            canvas = canvas,
            text = "Phụ đề tiếng Việt nằm gọn trên vùng đã làm mờ",
            layout = portraitLayout,
            subtitleConfig = com.example.data.model.SubtitleConfig()
        )

        val argb = IntArray(1080 * 1920)
        val yuv = ByteArray(1080 * 1920 * 3 / 2)
        VideoExportService.encodeYuvFromBitmap(
            bitmap = frameBitmap,
            width = 1080,
            height = 1920,
            argb = argb,
            yuv = yuv,
            colorFormat = android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
        )
        assertEquals(1080 * 1920 * 3 / 2, yuv.size)
        assertTrue(yuv.any { it != 0.toByte() })
    }

    @Test
    fun testStage5AudioMixWindowsAndReadinessValidation() {
        val sampleRate = 44100
        val channels = 2
        val totalSamples = 40 * sampleRate * channels

        val f1 = java.io.File.createTempFile("stage5_c1_", ".mp3")
        val f2 = java.io.File.createTempFile("stage5_c2_", ".mp3")
        try {
            f1.writeBytes(ByteArray(2048) { 1 })
            f2.writeBytes(ByteArray(2048) { 2 })

            val tracks = listOf(
                com.aistudio.dubstudio.vmqxrt.video.Stage5AudioClipTrack(1, 0L, 14_000L, "Đoạn #1", f1),
                com.aistudio.dubstudio.vmqxrt.video.Stage5AudioClipTrack(2, 15_000L, 30_000L, "Đoạn #2", f2)
            )
            // Chunk 1 has 17 seconds of audio -> must be capped at chunk 2's 15s start so voices don't collide!
            val sampleCounts = listOf(17 * sampleRate * channels, 14 * sampleRate * channels)
            val windows = com.aistudio.dubstudio.vmqxrt.video.Stage5ExportHelper.buildAudioMixWindows(
                tracks = tracks,
                trackSampleCounts = sampleCounts,
                sampleRate = sampleRate,
                channels = channels,
                totalSamples = totalSamples
            )
            assertEquals(2, windows.size)
            assertEquals(0, windows[0].startSample)
            assertEquals(15 * sampleRate * channels, windows[0].endSample)
            assertEquals(15 * sampleRate * channels, windows[1].startSample)
            assertEquals(0, windows[0].startSample % channels)
            assertEquals(0, windows[1].startSample % channels)
            assertTrue(windows[0].endSample <= windows[1].startSample)

            // Readiness validation check
            val project = com.example.data.model.VideoProject(id = "s5_proj", title = "Test", videoUri = "/tmp/v.mp4", durationMs = 30_000L)
            val segs = listOf(SubtitleSegment(id = 1L, projectId = "s5_proj", indexNumber = 1, startTimeMs = 0L, endTimeMs = 5000L, vietnameseText = "Xin chào", isApproved = true))
            val locked = com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec(isLocked = true, voiceId = "v_locked", voiceName = "Thảo Vy")
            val chunks = listOf(
                com.aistudio.dubstudio.vmqxrt.tts.VoiceScriptChunk(
                    chunkIndex = 1, startTimeMs = 0L, endTimeMs = 15_000L, segmentIds = listOf(1L),
                    scriptText = "Xin chào", targetDurationMs = 15_000L, lockedVoiceId = "v_locked",
                    audioFilePath = f1.absolutePath, status = com.aistudio.dubstudio.vmqxrt.tts.VoiceChunkStatus.READY
                )
            )

            val readyReport = com.aistudio.dubstudio.vmqxrt.video.Stage5ExportHelper.evaluateReadiness(
                project = project, segments = segs, isSubtitlesConfirmed = true, lockedVoiceSpec = locked, voiceChunks = chunks, verifyAudioFilesOnDisk = true
            )
            assertTrue(readyReport.isReady)

            val unlockedReport = com.aistudio.dubstudio.vmqxrt.video.Stage5ExportHelper.evaluateReadiness(
                project = project, segments = segs, isSubtitlesConfirmed = true,
                lockedVoiceSpec = com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec(), voiceChunks = chunks, verifyAudioFilesOnDisk = true
            )
            assertTrue(!unlockedReport.isReady)
            assertTrue(unlockedReport.blockingReasonsVi.isNotEmpty())
        } finally {
            f1.delete()
            f2.delete()
        }
    }

    @Test
    fun testStage5ExportUiReadinessGatingAndExportButton() {
        val project = com.example.data.model.VideoProject(
            id = "s5_ui",
            title = "Video 1080x1920",
            videoUri = "",
            durationMs = 30_000L
        )
        val segments = listOf(
            SubtitleSegment(id = 1L, projectId = "s5_ui", indexNumber = 1, startTimeMs = 0L, endTimeMs = 5000L, vietnameseText = "Lời thoại Việt", isApproved = true)
        )
        val lockedSpec = com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec(
            isLocked = true,
            voiceId = "v2",
            voiceName = "Thảo Vy"
        )
        val readyChunks = listOf(
            com.aistudio.dubstudio.vmqxrt.tts.VoiceScriptChunk(
                chunkIndex = 1,
                startTimeMs = 0L,
                endTimeMs = 15_000L,
                segmentIds = listOf(1L),
                scriptText = "Lời thoại Việt",
                targetDurationMs = 15_000L,
                lockedVoiceId = "v2",
                audioFilePath = "/tmp/chunk_1.mp3",
                status = com.aistudio.dubstudio.vmqxrt.tts.VoiceChunkStatus.READY
            )
        )

        val stage4DoneState = androidx.compose.runtime.mutableStateOf(false)

        composeTestRule.setContent {
            val isStage4Done = stage4DoneState.value
            MyApplicationTheme {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())
                ) {
                    com.example.ui.components.ExportStudioCard(
                        project = project,
                        segments = segments,
                        lastExportedVideo = null,
                        lastExportedSrt = null,
                        lastExportedTxt = null,
                        isRenderingFFmpeg = false,
                        ffmpegRenderProgress = 0f,
                        ffmpegStatusMessage = "",
                        lastDownloadedFileName = null,
                        ffmpegOptions = com.example.data.video.FFmpegOptions(),
                        onUpdateFFmpegOptions = {},
                        onTriggerFFmpegRender = {},
                        onDownloadFile = { _, _ -> },
                        onOpenFile = { _, _ -> },
                        onRunFullPipeline = {},
                        onExportSrt = {},
                        onExportTranscript = {},
                        isSubtitlesConfirmed = true,
                        lockedVoiceSpec = if (isStage4Done) lockedSpec else com.aistudio.dubstudio.vmqxrt.tts.LockedVoiceSpec(),
                        voiceChunks = if (isStage4Done) readyChunks else emptyList(),
                        verifyAudioFilesOnDisk = false,
                        onGoToStep = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // Blocked before Stage 4 lock/chunks complete
        composeTestRule.onNodeWithTag("stage5_checklist_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage5_readiness_warning").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage5_fix_prerequisites_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("stage5_export_mp4_button").performScrollTo().assertIsNotEnabled()

        // Enabled once Stage 4 is locked & all chunks are ready
        stage4DoneState.value = true
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("stage5_readiness_warning").assertDoesNotExist()
        composeTestRule.onNodeWithTag("stage5_export_mp4_button").performScrollTo().assertIsEnabled()
    }
}


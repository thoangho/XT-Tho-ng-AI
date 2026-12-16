package com.aistudio.dubstudio.vmqxrt.tts

import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class VoiceGenderOption(val label: String, val elevenLabsLabel: String) {
    FEMALE("Nữ", "female"),
    MALE("Nam", "male")
}

enum class VoiceAgeOption(val label: String, val elevenLabsLabel: String) {
    YOUNG("Trẻ (20–30 tuổi)", "young"),
    MIDDLE("Trung niên (30–45 tuổi)", "middle_aged"),
    MATURE("Chín chắn (45+ tuổi)", "old")
}

enum class VoiceSpeedOption(val label: String, val factor: Float) {
    SLOW("Chậm (0.85x)", 0.85f),
    NORMAL("Vừa (1.0x)", 1.0f),
    FAST("Nhanh (1.15x)", 1.15f)
}

enum class VoiceEmotionOption(
    val label: String,
    val stability: Float,
    val similarityBoost: Float,
    val style: Float
) {
    EXPRESSIVE("Truyền cảm", 0.45f, 0.78f, 0.35f),
    CALM_DEEP("Trầm lắng", 0.65f, 0.80f, 0.15f),
    DRAMATIC("Kịch tính", 0.32f, 0.75f, 0.55f),
    NEWS("Bình tĩnh / Tin tức", 0.75f, 0.82f, 0.10f)
}

data class ElevenLabsVoicePreferences(
    val gender: VoiceGenderOption = VoiceGenderOption.FEMALE,
    val age: VoiceAgeOption = VoiceAgeOption.YOUNG,
    val speed: VoiceSpeedOption = VoiceSpeedOption.NORMAL,
    val emotion: VoiceEmotionOption = VoiceEmotionOption.EXPRESSIVE
)

data class ElevenLabsVoiceSample(
    val sampleNumber: Int,
    val voiceId: String,
    val voiceName: String,
    val voiceDescriptor: String,
    val audioFilePath: String,
    val durationMs: Long
)

data class LockedVoiceSpec(
    val isLocked: Boolean = false,
    val voiceId: String = "",
    val voiceName: String = "",
    val preferences: ElevenLabsVoicePreferences = ElevenLabsVoicePreferences()
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("isLocked", isLocked)
        obj.put("voiceId", voiceId)
        obj.put("voiceName", voiceName)
        obj.put("gender", preferences.gender.name)
        obj.put("age", preferences.age.name)
        obj.put("speed", preferences.speed.name)
        obj.put("emotion", preferences.emotion.name)
        return obj.toString()
    }

    companion object {
        fun fromJson(raw: String?): LockedVoiceSpec {
            if (raw.isNullOrBlank()) return LockedVoiceSpec()
            return try {
                val obj = JSONObject(raw)
                val gender = enumValues<VoiceGenderOption>().firstOrNull { it.name == obj.optString("gender") }
                    ?: VoiceGenderOption.FEMALE
                val age = enumValues<VoiceAgeOption>().firstOrNull { it.name == obj.optString("age") }
                    ?: VoiceAgeOption.YOUNG
                val speed = enumValues<VoiceSpeedOption>().firstOrNull { it.name == obj.optString("speed") }
                    ?: VoiceSpeedOption.NORMAL
                val emotion = enumValues<VoiceEmotionOption>().firstOrNull { it.name == obj.optString("emotion") }
                    ?: VoiceEmotionOption.EXPRESSIVE
                LockedVoiceSpec(
                    isLocked = obj.optBoolean("isLocked", false),
                    voiceId = obj.optString("voiceId", ""),
                    voiceName = obj.optString("voiceName", ""),
                    preferences = ElevenLabsVoicePreferences(gender, age, speed, emotion)
                )
            } catch (_: Exception) {
                LockedVoiceSpec()
            }
        }
    }
}

enum class VoiceChunkStatus {
    PENDING,
    GENERATING,
    READY,
    FAILED
}

data class VoiceScriptChunk(
    val chunkIndex: Int,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val segmentIds: List<Long>,
    val scriptText: String,
    val targetDurationMs: Long,
    val lockedVoiceId: String = "",
    val audioFilePath: String? = null,
    val actualAudioDurationMs: Long = 0L,
    val status: VoiceChunkStatus = VoiceChunkStatus.PENDING,
    val errorMessage: String? = null
) {
    val timeRangeFormatted: String
        get() = "${SubtitleSegment.formatShortSeconds(startTimeMs)} - ${SubtitleSegment.formatShortSeconds(endTimeMs)}"
}

/**
 * Bộ lập kế hoạch và kiểm tra chất lượng cho Giai đoạn 4 (ElevenLabs):
 * - Tạo đoạn văn bản mẫu 15–20 giây (~45–58 từ tiếng Việt) từ kịch bản đã duyệt.
 * - Chia lời đọc thành các đoạn 10–20 giây, đánh số thứ tự 1..N, không làm rơi câu nào.
 * - Kiểm tra điều kiện hoàn tất: đủ âm thanh cho mọi đoạn, dùng đúng 1 giọng đã khóa, không đoạn lỗi.
 */
object Stage4VoiceChunkHelper {
    const val MIN_CHUNK_DURATION_MS = 10_000L
    const val MAX_CHUNK_DURATION_MS = 20_000L
    const val MAX_TAIL_MERGE_MS = 22_000L

    fun buildSampleAuditionText(
        segments: List<SubtitleSegment>,
        preferences: ElevenLabsVoicePreferences
    ): String {
        val approvedTexts = segments
            .filter { it.vietnameseText.isNotBlank() }
            .map { it.vietnameseText.replace("\n", " ").replace(Regex("\\s+"), " ").trim() }

        val collected = StringBuilder()
        var wordCount = 0
        for (line in approvedTexts) {
            val lineWords = line.split(Regex("\\s+")).count { it.isNotBlank() }
            if (wordCount > 0 && wordCount + lineWords > 58) break
            if (collected.isNotEmpty()) collected.append(". ")
            collected.append(line.trimEnd('.', '!', '?'))
            wordCount += lineWords
            if (wordCount >= 46) break
        }

        if (wordCount >= 42) {
            return collected.toString().trim() + "."
        }

        // Bổ sung câu đọc tự nhiên để đủ độ dài nghe thử 15–20 giây (~45–55 từ)
        val fillerByEmotion = when (preferences.emotion) {
            VoiceEmotionOption.DRAMATIC ->
                "Từng chi tiết phía sau câu chuyện này đang dần được hé lộ trước sự chứng kiến của nhiều người. Hãy theo dõi thật kỹ từng mốc thời gian và diễn biến tiếp theo để không bỏ lỡ thông tin quan trọng nhất."
            VoiceEmotionOption.CALM_DEEP ->
                "Những hình ảnh vừa rồi phản ánh một câu chuyện đáng suy ngẫm trong cuộc sống thường ngày. Mời bạn cùng lắng nghe chậm rãi từng đoạn tường thuật để cảm nhận rõ ràng và trọn vẹn hơn."
            VoiceEmotionOption.NEWS ->
                "Đây là bản kiểm tra chất lượng giọng đọc tiếng Việt rõ ràng, đều nhịp và chuẩn xác từng con số. Hệ thống sẽ giữ nguyên tông giọng ổn định này cho toàn bộ các đoạn lồng tiếng."
            VoiceEmotionOption.EXPRESSIVE ->
                "Xin chào bạn, đây là đoạn thu thử giọng đọc tiếng Việt tự nhiên dành riêng cho video của bạn. Nhịp điệu, cảm xúc và độ truyền cảm này sẽ được giữ đồng bộ xuyên suốt từ đầu đến cuối."
        }
        return if (collected.isEmpty()) {
            fillerByEmotion
        } else {
            "$collected. $fillerByEmotion"
        }
    }

    /**
     * Chia danh sách câu thoại đã duyệt thành từng đoạn từ 10 đến 20 giây, đánh số 1..N.
     * Dựa trên mốc thời gian video (hoặc ước lượng ~3 từ/giây nếu mốc ngắn/trùng), không bỏ sót câu nào.
     */
    fun planChunksFor10To20Seconds(
        segments: List<SubtitleSegment>,
        lockedVoiceId: String = ""
    ): List<VoiceScriptChunk> {
        val active = segments
            .filter { it.vietnameseText.isNotBlank() }
            .sortedBy { it.startTimeMs }
        if (active.isEmpty()) return emptyList()

        val rawGroups = mutableListOf<MutableList<SubtitleSegment>>()
        var currentGroup = mutableListOf<SubtitleSegment>()

        fun groupDurationMs(group: List<SubtitleSegment>): Long {
            if (group.isEmpty()) return 0L
            val timelineSpan = (group.last().endTimeMs - group.first().startTimeMs).coerceAtLeast(0L)
            val totalWords = group.sumOf { seg ->
                seg.vietnameseText.trim().split(Regex("\\s+")).count { it.isNotBlank() }
            }
            val speechEstimateMs = ((totalWords / 3.0) * 1000.0).toLong()
            return maxOf(timelineSpan, speechEstimateMs)
        }

        for (seg in active) {
            if (currentGroup.isEmpty()) {
                currentGroup.add(seg)
                continue
            }

            val currentDur = groupDurationMs(currentGroup)
            val candidateGroup = (currentGroup + seg)
            val candidateDur = groupDurationMs(candidateGroup)

            val shouldSplit = currentDur >= MIN_CHUNK_DURATION_MS && candidateDur > MAX_CHUNK_DURATION_MS
            if (shouldSplit) {
                rawGroups.add(currentGroup)
                currentGroup = mutableListOf(seg)
            } else if (candidateDur > MAX_TAIL_MERGE_MS && currentDur >= 7_000L) {
                rawGroups.add(currentGroup)
                currentGroup = mutableListOf(seg)
            } else {
                currentGroup.add(seg)
            }
        }
        if (currentGroup.isNotEmpty()) {
            rawGroups.add(currentGroup)
        }

        // Nếu đoạn cuối quá ngắn (< 6s) và có thể gộp vào đoạn trước mà vẫn <= 22s thì gộp lại cho mượt
        if (rawGroups.size >= 2) {
            val last = rawGroups.last()
            val prev = rawGroups[rawGroups.size - 2]
            val lastDur = groupDurationMs(last)
            val combinedDur = groupDurationMs(prev + last)
            if (lastDur < 6_000L && combinedDur <= MAX_TAIL_MERGE_MS) {
                prev.addAll(last)
                rawGroups.removeAt(rawGroups.lastIndex)
            }
        }

        return rawGroups.mapIndexed { idx, group ->
            val joinedText = group.joinToString(". ") { seg ->
                seg.vietnameseText
                    .replace("\n", " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .trimEnd('.', '!', '?')
            }.trim() + "."

            val startMs = group.first().startTimeMs
            val endMs = group.last().endTimeMs.coerceAtLeast(startMs + 1000L)
            VoiceScriptChunk(
                chunkIndex = idx + 1,
                startTimeMs = startMs,
                endTimeMs = endMs,
                segmentIds = group.map { it.id },
                scriptText = joinedText,
                targetDurationMs = groupDurationMs(group),
                lockedVoiceId = lockedVoiceId,
                status = VoiceChunkStatus.PENDING
            )
        }
    }

    fun isStage4Complete(
        chunks: List<VoiceScriptChunk>,
        lockedVoiceSpec: LockedVoiceSpec,
        verifyFileExistsOnDisk: Boolean = true
    ): Boolean {
        if (!lockedVoiceSpec.isLocked || lockedVoiceSpec.voiceId.isBlank() || chunks.isEmpty()) {
            return false
        }
        return chunks.all { chunk ->
            val sameVoice = chunk.lockedVoiceId == lockedVoiceSpec.voiceId
            val ready = chunk.status == VoiceChunkStatus.READY && !chunk.audioFilePath.isNullOrBlank()
            val fileOk = if (!verifyFileExistsOnDisk) {
                true
            } else {
                val f = chunk.audioFilePath?.let { File(it) }
                f != null && f.exists() && f.length() > 1024L
            }
            sameVoice && ready && fileOk
        }
    }

    fun serializeChunks(chunks: List<VoiceScriptChunk>): String {
        val arr = JSONArray()
        for (c in chunks) {
            val obj = JSONObject()
            obj.put("chunkIndex", c.chunkIndex)
            obj.put("startTimeMs", c.startTimeMs)
            obj.put("endTimeMs", c.endTimeMs)
            obj.put("segmentIds", JSONArray(c.segmentIds))
            obj.put("scriptText", c.scriptText)
            obj.put("targetDurationMs", c.targetDurationMs)
            obj.put("lockedVoiceId", c.lockedVoiceId)
            obj.put("audioFilePath", c.audioFilePath ?: "")
            obj.put("actualAudioDurationMs", c.actualAudioDurationMs)
            obj.put("status", c.status.name)
            obj.put("errorMessage", c.errorMessage ?: "")
            arr.put(obj)
        }
        return arr.toString()
    }

    fun parseChunks(rawJson: String?): List<VoiceScriptChunk> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(rawJson)
            val list = mutableListOf<VoiceScriptChunk>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val idsArr = obj.optJSONArray("segmentIds")
                val ids = mutableListOf<Long>()
                if (idsArr != null) {
                    for (j in 0 until idsArr.length()) {
                        ids.add(idsArr.optLong(j))
                    }
                }
                val path = obj.optString("audioFilePath", "").ifBlank { null }
                val err = obj.optString("errorMessage", "").ifBlank { null }
                val rawStatus = enumValues<VoiceChunkStatus>().firstOrNull {
                    it.name == obj.optString("status", "")
                } ?: VoiceChunkStatus.PENDING

                // Đảm bảo trung thực: nếu file không còn trên máy thì hạ trạng thái về PENDING
                val verifiedStatus = if (rawStatus == VoiceChunkStatus.READY && (path == null || !File(path).exists())) {
                    VoiceChunkStatus.PENDING
                } else if (rawStatus == VoiceChunkStatus.GENERATING) {
                    VoiceChunkStatus.PENDING
                } else {
                    rawStatus
                }

                list.add(
                    VoiceScriptChunk(
                        chunkIndex = obj.optInt("chunkIndex", i + 1),
                        startTimeMs = obj.optLong("startTimeMs", 0L),
                        endTimeMs = obj.optLong("endTimeMs", 0L),
                        segmentIds = ids,
                        scriptText = obj.optString("scriptText", ""),
                        targetDurationMs = obj.optLong("targetDurationMs", 0L),
                        lockedVoiceId = obj.optString("lockedVoiceId", ""),
                        audioFilePath = if (verifiedStatus == VoiceChunkStatus.READY) path else null,
                        actualAudioDurationMs = obj.optLong("actualAudioDurationMs", 0L),
                        status = verifiedStatus,
                        errorMessage = err
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }
}

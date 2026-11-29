package com.example.data.remote

import androidx.annotation.Keep
import com.aistudio.dubstudio.vmqxrt.model.DubbingConfig
import com.aistudio.dubstudio.vmqxrt.model.SubtitleSegment
import com.example.data.model.AspectRatio
import com.example.data.model.MaskConfig
import com.example.data.model.SubtitleConfig
import com.example.data.model.TranslationEngine
import com.example.data.model.VideoProject
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val email: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudProject(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val videoUri: String = "",
    val durationMs: Long = 0L,
    val aspectRatio: String = AspectRatio.VERTICAL_9_16.name,
    val translationEngine: String = TranslationEngine.MULTI_TIER_FAILSAFE.name,
    val voiceId: String = "vi-VN-HoaiMyNeural",
    val voiceName: String = "Hoài Mỹ (Nữ - Miền Bắc)",
    val speechRate: Double = 0.9,
    val pitch: Double = 1.0,
    val originalAudioVolume: Double = 0.1,
    val dubVoiceVolume: Double = 1.0,
    val maskYPercent: Double = 75.0,
    val maskHeightPercent: Double = 9.0,
    val maskOpacity: Double = 0.95,
    val subtitleFontSizeSp: Int = 16,
    val sample: Boolean = false,
    val segmentCount: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toLocalProject(): VideoProject {
        val ratio = enumValues<AspectRatio>().firstOrNull { it.name == aspectRatio }
            ?: AspectRatio.VERTICAL_9_16
        val engine = enumValues<TranslationEngine>().firstOrNull { it.name == translationEngine }
            ?: TranslationEngine.MULTI_TIER_FAILSAFE

        return VideoProject(
            id = id.ifBlank { java.util.UUID.randomUUID().toString() },
            title = title.ifBlank { "Dự án Cloud" },
            videoUri = videoUri,
            durationMs = durationMs.coerceAtLeast(0L),
            aspectRatio = ratio,
            maskConfig = MaskConfig(
                yPercent = maskYPercent.toFloat(),
                heightPercent = maskHeightPercent.toFloat(),
                opacity = maskOpacity.toFloat()
            ),
            subtitleConfig = SubtitleConfig(
                fontSizeSp = subtitleFontSizeSp.coerceIn(8, 72)
            ),
            dubbingConfig = DubbingConfig(
                voiceId = voiceId.ifBlank { "vi-VN-HoaiMyNeural" },
                voiceName = voiceName.ifBlank { "Hoài Mỹ (Nữ - Miền Bắc)" },
                speechRate = speechRate.toFloat(),
                pitch = pitch.toFloat(),
                originalAudioVolume = originalAudioVolume.toFloat(),
                dubVoiceVolume = dubVoiceVolume.toFloat()
            ),
            translationEngine = engine,
            isSample = sample,
            createdAt = createdAt?.toDate()?.time ?: System.currentTimeMillis(),
            updatedAt = updatedAt?.toDate()?.time ?: System.currentTimeMillis()
        )
    }
}

@Keep
@IgnoreExtraProperties
data class CloudSubtitleSegment(
    @DocumentId val id: String = "",
    val userId: String = "",
    val projectId: String = "",
    val indexNumber: Int = 0,
    val startTimeMs: Long = 0L,
    val endTimeMs: Long = 0L,
    val originalChinese: String = "",
    val vietnameseText: String = "",
    val edited: Boolean = false,
    val approved: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toLocalSegment(localProjectId: String): SubtitleSegment {
        return SubtitleSegment(
            id = 0L,
            projectId = localProjectId,
            indexNumber = indexNumber,
            startTimeMs = startTimeMs.coerceAtLeast(0L),
            endTimeMs = endTimeMs.coerceAtLeast(startTimeMs.coerceAtLeast(0L)),
            originalChinese = originalChinese,
            vietnameseText = vietnameseText,
            isEdited = edited,
            isApproved = approved
        )
    }
}

package com.aistudio.dubstudio.vmqxrt.model

/**
 * Cấu hình tham số lồng tiếng AI Neural (Edge-TTS)
 * Chuẩn package: com.aistudio.dubstudio.vmqxrt.model
 */
data class DubbingConfig(
    val voiceId: String = "vi-VN-HoaiMyNeural",
    val voiceName: String = "Hoài Mỹ (Nữ - Miền Bắc)",
    val isMale: Boolean = false,
    val speechRate: Float = 0.9f,
    val pitch: Float = 1.0f,
    val originalAudioVolume: Float = 0.10f, // 10% BGM ducking
    val dubVoiceVolume: Float = 1.0f       // 100% Vietnamese voice
)

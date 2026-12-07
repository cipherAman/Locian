// Copyright (c) 2026 Aman Kumar. All rights reserved.
// SPDX-License-Identifier: Apache-2.0

package io.locian.core.model

enum class VoiceGender {
    FEMALE,
    MALE
}

data class NeuralVoice(
    val speakerId: Int,
    val code: String,
    val displayName: String,
    val gender: VoiceGender,
    val description: String
)

sealed interface VoicePackState {
    data object NotInstalled : VoicePackState

    data class Downloading(
        val progressPercent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val currentFileLabel: String
    ) : VoicePackState

    data class Installed(
        val totalBytes: Long
    ) : VoicePackState

    data class Failed(
        val errorMessage: String
    ) : VoicePackState
}

enum class SpeechEngineKind {
    NONE,
    SUPERTONIC_NEURAL,
    SYSTEM_TTS
}

data class SpeechPlaybackState(
    val activeMessageId: String? = null,
    val isPreparing: Boolean = false,
    val isSpeaking: Boolean = false,
    val engineKind: SpeechEngineKind = SpeechEngineKind.NONE,
    val activeVoiceLabel: String = "",
    val speechSpeed: Float = 1.0f,
    val previewText: String = "",
    val errorMessage: String? = null
)

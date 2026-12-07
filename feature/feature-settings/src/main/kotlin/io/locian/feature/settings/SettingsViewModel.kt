// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Aman Kumar. All rights reserved.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package io.locian.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.locian.core.model.InferenceConfig
import io.locian.core.model.NeuralVoice
import io.locian.core.model.VoicePackState
import io.locian.data.datastore.AppPreferences
import io.locian.domain.inference.repository.SpeechController
import io.locian.domain.inference.repository.VoiceRepository
import io.locian.inference.DeviceMemoryHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val config: InferenceConfig = InferenceConfig(),
    val isDarkTheme: Boolean? = null,
    val showThinking: Boolean = true,
    val autoReadResponses: Boolean = false,
    val speechSpeed: Float = 1.0f,
    val selectedSpeakerId: Int = AppPreferences.DEFAULT_SUPERTONIC_SPEAKER_ID,
    val availableVoices: List<NeuralVoice> = emptyList(),
    val voicePackState: VoicePackState = VoicePackState.NotInstalled,
    val isTestingVoice: Boolean = false,
    val speechErrorMessage: String? = null,
    val maxCpuCores: Int = 8
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appPreferences: AppPreferences,
    private val voiceRepository: VoiceRepository,
    private val speechController: SpeechController
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            availableVoices = voiceRepository.availableVoices,
            maxCpuCores = Runtime.getRuntime().availableProcessors()
        )
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        appPreferences.inferenceConfig.onEach { conf ->
            _uiState.update { it.copy(config = conf) }
        }.launchIn(viewModelScope)

        appPreferences.isDarkTheme.onEach { dark ->
            _uiState.update { it.copy(isDarkTheme = dark) }
        }.launchIn(viewModelScope)

        appPreferences.showThinking.onEach { show ->
            _uiState.update { it.copy(showThinking = show) }
        }.launchIn(viewModelScope)

        appPreferences.autoReadResponses.onEach { enabled ->
            _uiState.update { it.copy(autoReadResponses = enabled) }
        }.launchIn(viewModelScope)

        appPreferences.speechSpeed.onEach { speed ->
            _uiState.update { it.copy(speechSpeed = speed) }
        }.launchIn(viewModelScope)

        appPreferences.supertonicSpeakerId.onEach { speakerId ->
            _uiState.update { it.copy(selectedSpeakerId = speakerId) }
        }.launchIn(viewModelScope)

        voiceRepository.voicePackState.onEach { packState ->
            _uiState.update { it.copy(voicePackState = packState) }
            if (packState is VoicePackState.Installed) {
                speechController.warmUp()
            }
        }.launchIn(viewModelScope)

        speechController.state.onEach { speech ->
            val testing = speech.activeMessageId == "__voice_sample__" &&
                (speech.isPreparing || speech.isSpeaking)
            _uiState.update {
                it.copy(
                    isTestingVoice = testing,
                    speechErrorMessage = speech.errorMessage
                )
            }
        }.launchIn(viewModelScope)
    }

    fun updateConfig(config: InferenceConfig) {
        viewModelScope.launch {
            appPreferences.updateInferenceConfig(config)
        }
    }

    fun setDarkTheme(isDark: Boolean?) {
        viewModelScope.launch {
            appPreferences.setDarkTheme(isDark)
        }
    }

    fun setShowThinking(show: Boolean) {
        viewModelScope.launch {
            appPreferences.setShowThinking(show)
        }
    }

    fun setAutoReadResponses(enabled: Boolean) {
        viewModelScope.launch {
            appPreferences.setAutoReadResponses(enabled)
        }
    }

    fun setSpeechSpeed(speed: Float) {
        speechController.setSpeed(speed)
    }

    fun selectVoice(speakerId: Int) {
        viewModelScope.launch {
            appPreferences.setSupertonicSpeakerId(speakerId)
        }
    }

    fun downloadVoicePack() {
        voiceRepository.startDownloadVoicePack()
    }

    fun cancelVoiceDownload() {
        voiceRepository.cancelDownload()
    }

    fun deleteVoicePack() {
        viewModelScope.launch {
            voiceRepository.deleteVoicePack()
        }
    }

    fun toggleTestVoice() {
        if (_uiState.value.isTestingVoice) {
            speechController.stop()
        } else {
            speechController.speakSample(speakerId = _uiState.value.selectedSpeakerId)
        }
    }

    fun resetToHardwareDefaults() {
        viewModelScope.launch {
            val optimal = DeviceMemoryHelper.getOptimalInferenceConfig(context)
            appPreferences.updateInferenceConfig(optimal)
        }
    }
}

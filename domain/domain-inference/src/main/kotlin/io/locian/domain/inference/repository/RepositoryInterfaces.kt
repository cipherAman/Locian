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

package io.locian.domain.inference.repository

import io.locian.core.common.AppResult
import io.locian.core.model.ChatMessage
import io.locian.core.model.ContextMemory
import io.locian.core.model.Conversation
import io.locian.core.model.DownloadProgress
import io.locian.core.model.InferenceConfig
import io.locian.core.model.ModelBenchmarkMetrics
import io.locian.core.model.ModelInfo
import io.locian.core.model.NeuralVoice
import io.locian.core.model.ResponseLength
import io.locian.core.model.RetrievedContext
import io.locian.core.model.SpeechPlaybackState
import io.locian.core.model.VoicePackState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.InputStream

data class InferenceRequest(
    val prompt: String,
    val contextBlock: String = "",
    val systemPromptOverride: String? = null,
    val maxNewTokens: Int = 512,
    val maxThinkingTokens: Int = 256,
    val enableThinking: Boolean = true,
    val conversationId: Long? = null,
    val modelPath: String? = null,
    val history: List<ChatMessage> = emptyList(),
    val replyId: String? = null
)

interface InferenceRepository {
    val loadedModelPath: StateFlow<String?>
    fun isModelLoaded(): Boolean
    suspend fun loadModel(modelPath: String, config: InferenceConfig): AppResult<Boolean>
    fun streamResponse(prompt: String): Flow<String>
    fun streamResponse(request: InferenceRequest): Flow<String>
    fun stopGeneration()
    fun getTokensPerSecond(): Float
    fun getTimeToFirstTokenMs(): Long
    fun getSampledTokens(): Int
    suspend fun unloadModel()

    /** Measures a bounded inference run in a fresh model session. */
    suspend fun benchmarkModel(
        modelPath: String,
        config: InferenceConfig,
        prompt: String,
        maxSteps: Int
    ): AppResult<ModelBenchmarkMetrics>
}

interface ChatRepository {
    fun getAllConversations(): Flow<List<Conversation>>
    fun searchConversations(query: String): Flow<List<Conversation>>
    suspend fun getConversation(id: Long): Conversation?
    suspend fun createConversation(
        title: String,
        modelId: String,
        systemPrompt: String? = null,
        preferredResponseLength: ResponseLength? = null
    ): Long
    suspend fun updateConversationTitle(id: Long, title: String)
    suspend fun updatePreferredResponseLength(conversationId: Long, responseLength: ResponseLength?)
    suspend fun deleteConversation(id: Long)
    fun getMessages(conversationId: Long): Flow<List<ChatMessage>>
    suspend fun getRecentMessages(conversationId: Long, limit: Int): List<ChatMessage>
    suspend fun saveMessage(message: ChatMessage)
    suspend fun clearMessagesForConversation(conversationId: Long)
    suspend fun retrieveContextForQuery(
        conversationId: Long,
        query: String,
        recentMessageIds: Set<String>,
        maxBudgetChars: Int
    ): RetrievedContext
    fun observeMemoriesForConversation(conversationId: Long): Flow<List<ContextMemory>>
    suspend fun deleteMemory(memoryId: Long)
}

interface ModelRepository {
    fun getCuratedModels(): List<ModelInfo>
    fun getDownloadedModels(): Flow<List<ModelInfo>>
    fun downloadModel(model: ModelInfo, destinationDir: File): Flow<DownloadProgress>
    suspend fun deleteModel(modelId: String): Boolean
    suspend fun importLocalModel(displayName: String, destinationDir: File, openInput: () -> InputStream?): ModelInfo
}

interface VoiceRepository {
    val voicePackState: StateFlow<VoicePackState>
    val availableVoices: List<NeuralVoice>
    val packTotalBytes: Long

    fun refreshPackStatus()
    fun startDownloadVoicePack()
    fun cancelDownload()
    suspend fun deleteVoicePack(): Boolean
    fun getVoicePackDirectory(): File
    fun isVoicePackReady(): Boolean
    fun findVoiceById(speakerId: Int): NeuralVoice
}

interface SpeechController {
    val state: StateFlow<SpeechPlaybackState>

    fun warmUp()
    fun speak(messageId: String, rawMarkdownText: String)
    fun speakSample(speakerId: Int? = null, speedOverride: Float? = null)
    fun toggleSpeak(messageId: String, rawMarkdownText: String)
    fun cycleSpeed(): Float
    fun setSpeed(speed: Float)
    fun stop()
    fun clearError()
}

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

package io.locian.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.locian.core.common.AppResult
import io.locian.core.common.MessageContentParser
import io.locian.core.model.ChatMessage
import io.locian.core.model.ChatRole
import io.locian.core.model.InferenceConfig
import io.locian.core.model.ResponseLength
import io.locian.core.model.RetrievedContext
import io.locian.core.model.VoicePackState
import io.locian.data.datastore.ChatPreferences
import io.locian.domain.inference.repository.InferenceRequest
import io.locian.domain.inference.repository.SpeechController
import io.locian.domain.inference.repository.VoiceRepository
import io.locian.domain.inference.usecases.LoadModelUseCase
import io.locian.domain.inference.usecases.ManageConversationUseCase
import io.locian.domain.inference.usecases.StreamChatResponseUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

enum class ReplyStatus { IDLE, GENERATING, STOPPED, FAILED, UNSAVED }

data class ChatUiState(
    val conversationId: Long? = null,
    val conversationTitle: String = "New Chat",
    val messages: List<ChatMessage> = emptyList(),
    val isLoadingConversation: Boolean = false,
    val replyStatus: ReplyStatus = ReplyStatus.IDLE,
    val pendingUser: ChatMessage? = null,
    val unsavedReply: ChatMessage? = null,
    val selectedModelPath: String? = null,
    val streamingText: String = "",
    val activeModelName: String? = null,
    val isModelLoaded: Boolean = false,
    val isWarmingUpModel: Boolean = false,
    val showThinking: Boolean = true,
    val speakingMessageId: String? = null,
    val autoReadResponses: Boolean = false,
    val responseLength: ResponseLength = ResponseLength.BALANCED,
    val memoryCount: Int = 0,
    val usedRetrievedContext: Boolean = false,
    val latestSpeed: Float? = null,
    val latestTtft: Long? = null,
    val latestTokens: Int? = null,
    val errorMessage: String? = null
) {
    val pendingPrompt get() = pendingUser?.content
    val isGenerating get() = replyStatus == ReplyStatus.GENERATING
}

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val streamChatResponseUseCase: StreamChatResponseUseCase,
    private val loadModelUseCase: LoadModelUseCase,
    private val manageConversationUseCase: ManageConversationUseCase,
    private val appPreferences: ChatPreferences,
    private val speechController: SpeechController,
    private val voiceRepository: VoiceRepository
) : ViewModel() {

    companion object {
        private const val HISTORY_SYNC_LIMIT = 10
        private const val STREAM_UI_UPDATE_INTERVAL_MS = 32L
        private const val AUTO_WARMUP_MAX_BYTES = 2_300_000_000L

        private val FAST_GREETING_PHRASES = setOf(
            "hi", "hii", "hiii", "hello", "hey", "heyy", "yo", "sup",
            "good morning", "good afternoon", "good evening", "how are you",
            "how r u", "whats up", "what's up", "thanks", "thank you", "thx",
            "ok", "okay", "cool", "nice", "great", "awesome", "yes", "no", "bye"
        )
    }

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var sendJob: Job? = null
    private var activeResponse: StringBuilder? = null
    private var conversationJob: Job? = null
    private var warmupJob: Job? = null
    private var latestConfig: InferenceConfig = InferenceConfig()

    init {
        appPreferences.activeModelName.onEach { modelName ->
            _uiState.update { it.copy(activeModelName = modelName) }
        }.launchIn(viewModelScope)

        appPreferences.activeModelPath.distinctUntilChanged().onEach { path ->
            val previous = uiState.value.selectedModelPath
            if (previous != null && previous != path) stopGeneration()
            _uiState.update { it.copy(selectedModelPath = path) }
            warmUpModel(path)
        }.launchIn(viewModelScope)

        combine(appPreferences.activeModelPath, loadModelUseCase.loadedModelPath) { selected, loaded ->
            loaded != null && selected == loaded
        }.onEach { loaded ->
            _uiState.update { it.copy(isModelLoaded = loaded) }
        }.launchIn(viewModelScope)

        appPreferences.showThinking.onEach { show ->
            _uiState.update { it.copy(showThinking = show) }
        }.launchIn(viewModelScope)

        appPreferences.autoReadResponses.onEach { autoRead ->
            _uiState.update { it.copy(autoReadResponses = autoRead) }
        }.launchIn(viewModelScope)

        speechController.state.onEach { speech ->
            _uiState.update {
                it.copy(
                    speakingMessageId = speech.activeMessageId,
                    errorMessage = speech.errorMessage ?: it.errorMessage
                )
            }
            if (speech.errorMessage != null) {
                speechController.clearError()
            }
        }.launchIn(viewModelScope)

        voiceRepository.voicePackState.onEach { packState ->
            if (packState is VoicePackState.Installed) {
                speechController.warmUp()
            }
        }.launchIn(viewModelScope)

        appPreferences.inferenceConfig.onEach { conf ->
            latestConfig = conf
            if (_uiState.value.conversationId == null) {
                _uiState.update { it.copy(responseLength = conf.responseLength) }
            }
        }.launchIn(viewModelScope)
    }

    private fun warmUpModel(path: String?) {
        warmupJob?.cancel()
        _uiState.update { it.copy(isWarmingUpModel = false) }
        if (path.isNullOrEmpty() || loadModelUseCase.isModelLoaded() || uiState.value.isGenerating) return
        warmupJob = viewModelScope.launch {
            val eligible = withContext(Dispatchers.IO) { File(path).length() in 1L..AUTO_WARMUP_MAX_BYTES }
            if (!eligible || loadModelUseCase.isModelLoaded() || uiState.value.isGenerating) return@launch
            _uiState.update { it.copy(isWarmingUpModel = true) }
            try {
                val config = appPreferences.inferenceConfig.first()
                val prompt = buildEffectiveSystemPrompt(config.systemPrompt, null, config.responseLength)
                loadModelUseCase(path, config.copy(systemPrompt = prompt))
            } finally {
                if (isActive) _uiState.update { it.copy(isWarmingUpModel = false) }
            }
        }
    }

    fun setConversation(id: Long) = selectConversation(id)

    fun startNewConversation() = selectConversation(null)

    private fun selectConversation(id: Long?) {
        stopGeneration()
        speechController.stop()
        conversationJob?.cancel()
        _uiState.update {
            it.copy(
                conversationId = id,
                conversationTitle = if (id == null) "New Chat" else "Chat",
                isLoadingConversation = id != null,
                messages = emptyList(),
                streamingText = "",
                replyStatus = ReplyStatus.IDLE,
                pendingUser = null,
                unsavedReply = null,
                responseLength = latestConfig.responseLength,
                memoryCount = 0,
                usedRetrievedContext = false,
                errorMessage = null,
                latestSpeed = null,
                latestTtft = null,
                latestTokens = null
            )
        }
        if (id != null) observeConversation(id)
    }

    private fun observeConversation(id: Long) {
        conversationJob?.cancel()
        conversationJob = viewModelScope.launch {
            try {
                val conversation = checkNotNull(manageConversationUseCase.getConversation(id)) {
                    "This conversation is no longer available."
                }
                ensureActive()
                _uiState.update {
                    it.copy(
                        conversationTitle = conversation.title,
                        responseLength = conversation.preferredResponseLength ?: latestConfig.responseLength
                    )
                }
                coroutineScope {
                    launch {
                        manageConversationUseCase.observeMemories(id).collect { memories ->
                            ensureActive()
                            _uiState.update { it.copy(memoryCount = memories.size) }
                        }
                    }
                    manageConversationUseCase.getMessages(id).collect { messages ->
                        ensureActive()
                        _uiState.update { state ->
                            // Room can publish the turn before its optional indexing finishes.
                            val savedUser = state.pendingUser?.let { user -> messages.any { it.id == user.id } } == true
                            val savedReply = state.unsavedReply?.let { reply -> messages.any { it.id == reply.id } } == true
                            state.copy(
                                messages = messages,
                                isLoadingConversation = false,
                                pendingUser = if (savedUser) null else state.pendingUser,
                                unsavedReply = if (savedReply) null else state.unsavedReply,
                                streamingText = if (savedReply) "" else state.streamingText,
                                replyStatus = if (savedReply && !state.isGenerating) ReplyStatus.IDLE else state.replyStatus
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _uiState.update { it.copy(isLoadingConversation = false, errorMessage = e.localizedMessage) }
            }
        }
    }

    fun setResponseLength(length: ResponseLength) {
        val conversationId = uiState.value.conversationId
        _uiState.update { it.copy(responseLength = length) }
        viewModelScope.launch {
            appPreferences.setResponseLength(length)
            if (conversationId != null) {
                manageConversationUseCase.updatePreferredResponseLength(conversationId, length)
            }
        }
    }

    fun sendMessage(prompt: String): Boolean {
        val trimmed = prompt.trim()
        val start = uiState.value
        if (trimmed.isEmpty() || start.isGenerating || start.isLoadingConversation) return false

        speechController.stop()
        val draft = ChatMessage(role = ChatRole.USER, content = trimmed)
        _uiState.update {
            it.copy(
                replyStatus = ReplyStatus.GENERATING,
                streamingText = "",
                pendingUser = draft,
                unsavedReply = null,
                usedRetrievedContext = false,
                errorMessage = null
            )
        }
        launchRequest { generateReply(start, draft) }
        return true
    }

    // Register ownership before launching, including when Main.immediate runs synchronously.
    private fun launchRequest(block: suspend () -> Unit) {
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
                ensureActive()
                _uiState.update { it.copy(replyStatus = ReplyStatus.IDLE, streamingText = "") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                _uiState.update {
                    it.copy(
                        replyStatus = if (it.unsavedReply != null) ReplyStatus.UNSAVED else ReplyStatus.FAILED,
                        errorMessage = e.localizedMessage ?: "Could not complete the request."
                    )
                }
            } finally {
                if (sendJob === coroutineContext[Job]) {
                    sendJob = null
                    if (uiState.value.isGenerating) markStopped()
                }
            }
        }
        sendJob = job
        job.start()
    }

    private suspend fun generateReply(start: ChatUiState, draft: ChatMessage) {
        val prompt = draft.content
        val path = start.selectedModelPath ?: appPreferences.activeModelPath.first()
        check(!path.isNullOrBlank()) { "Please select a model in the Models tab first." }
        val config = appPreferences.inferenceConfig.first()
        val length = start.responseLength
        val existing = start.conversationId?.let {
            checkNotNull(manageConversationUseCase.getConversation(it)) { "Conversation no longer available." }
        }
        val systemPrompt = buildEffectiveSystemPrompt(config.systemPrompt, existing?.systemPrompt, length)
        warmupJob?.join()
        coroutineContext.ensureActive()
        // The engine reuses a loaded model only when its load-time settings still match.
        val loaded = loadModelUseCase(path, config.copy(systemPrompt = systemPrompt))
        coroutineContext.ensureActive()
        check(loaded is AppResult.Success && loaded.data) {
            "Failed to load active model: ${(loaded as? AppResult.Error)?.message ?: "Unknown error"}"
        }
        check(loadModelUseCase.loadedModelPath.value == path) { "Selected model changed." }

        val id = start.conversationId ?: run {
            val title = if (prompt.length > 30) prompt.take(30) + "..." else prompt
            val created = manageConversationUseCase.createConversation(
                title = title,
                modelId = start.activeModelName ?: "model",
                systemPrompt = config.systemPrompt,
                preferredResponseLength = length
            )
            coroutineContext.ensureActive()
            _uiState.update { it.copy(conversationId = created, conversationTitle = title) }
            observeConversation(created)
            created
        }
        val history = manageConversationUseCase.getRecentMessages(id, HISTORY_SYNC_LIMIT)
        val user = draft.copy(conversationId = id)
        coroutineContext.ensureActive()
        streamChatResponseUseCase.saveMessage(user)
        coroutineContext.ensureActive()
        _uiState.update { it.copy(pendingUser = null) }

        val simple = isFastDirectPrompt(prompt)
        val context = if (simple) RetrievedContext() else {
            streamChatResponseUseCase.retrieveContext(
                conversationId = id,
                query = prompt,
                recentMessageIds = history.map { it.id }.toSet() + user.id,
                maxBudgetChars = length.contextBudgetChars
            )
        }
        coroutineContext.ensureActive()
        _uiState.update { it.copy(usedRetrievedContext = context.hasContext) }
        val thinking = start.showThinking && length.enableThinking && !simple
        val replyId = UUID.randomUUID().toString()
        val request = InferenceRequest(
            prompt = prompt,
            contextBlock = context.formattedPromptBlock,
            systemPromptOverride = systemPrompt,
            maxNewTokens = if (simple && length == ResponseLength.BALANCED) 128 else length.maxResponseTokens,
            maxThinkingTokens = if (thinking) length.maxThinkingTokens else 0,
            enableThinking = thinking,
            conversationId = id,
            modelPath = path,
            history = history,
            replyId = replyId
        )

        val accumulated = StringBuilder()
        activeResponse = accumulated
        var lastUpdate = 0L
        try {
            streamChatResponseUseCase(request).collect { piece ->
                coroutineContext.ensureActive()
                accumulated.append(piece)
                val now = System.nanoTime()
                if (lastUpdate == 0L || now - lastUpdate >= STREAM_UI_UPDATE_INTERVAL_MS * 1_000_000) {
                    lastUpdate = now
                    _uiState.update { it.copy(streamingText = accumulated.toString()) }
                }
            }
        } finally {
            if (sendJob === coroutineContext[Job]) {
                activeResponse = null
                _uiState.update { it.copy(streamingText = accumulated.toString()) }
            }
        }

        coroutineContext.ensureActive()
        val fullResponse = accumulated.toString()
        val visible = MessageContentParser.stripThinkingBlocks(fullResponse)
        check(visible.isNotBlank()) { "The model stopped before producing an answer." }
        val (speed, ttft, tokens) = streamChatResponseUseCase.getTelemetry()
        val reply = ChatMessage(
            id = replyId,
            conversationId = id,
            role = ChatRole.ASSISTANT,
            content = fullResponse,
            tokensPerSecond = speed.takeIf { it > 0f },
            timeToFirstTokenMs = ttft.takeIf { it > 0 },
            totalTokens = tokens.takeIf { it > 0 }
        )
        _uiState.update { it.copy(unsavedReply = reply) }
        saveReply(reply)
        if (uiState.value.autoReadResponses) speechController.speak(reply.id, visible)
    }

    private suspend fun saveReply(reply: ChatMessage) {
        streamChatResponseUseCase.saveMessage(reply)
        coroutineContext.ensureActive()
        _uiState.update {
            it.copy(
                unsavedReply = null,
                latestSpeed = reply.tokensPerSecond,
                latestTtft = reply.timeToFirstTokenMs,
                latestTokens = reply.totalTokens
            )
        }
    }

    fun retrySave() {
        val state = uiState.value
        val reply = state.unsavedReply ?: return
        if (state.isGenerating || state.conversationId != reply.conversationId) return
        _uiState.update { it.copy(replyStatus = ReplyStatus.GENERATING, errorMessage = null) }
        launchRequest { saveReply(reply) }
    }

    fun stopGeneration() {
        val job = sendJob ?: return
        sendJob = null
        activeResponse?.let { buffer -> _uiState.update { it.copy(streamingText = buffer.toString()) } }
        activeResponse = null
        job.cancel()
        streamChatResponseUseCase.stopGeneration()
        markStopped()
    }

    private fun markStopped() {
        _uiState.update {
            it.copy(replyStatus = if (it.unsavedReply == null) ReplyStatus.STOPPED else ReplyStatus.UNSAVED)
        }
    }

    fun toggleSpeakMessage(message: ChatMessage) {
        speechController.toggleSpeak(message.id, message.content)
    }

    fun stopSpeaking() {
        speechController.stop()
    }

    override fun onCleared() {
        stopGeneration()
        if (speechController.state.value.activeMessageId != null &&
            speechController.state.value.activeMessageId != "__voice_sample__"
        ) {
            speechController.stop()
        }
        super.onCleared()
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun isFastDirectPrompt(prompt: String): Boolean {
        val normalized = prompt.trim().lowercase().trimEnd('.', '!', '?')
        return normalized in FAST_GREETING_PHRASES
    }

    private fun buildEffectiveSystemPrompt(
        baseSystemPrompt: String,
        conversationSystemPrompt: String?,
        responseLength: ResponseLength
    ): String {
        val base = conversationSystemPrompt?.takeIf { it.isNotBlank() } ?: baseSystemPrompt
        return buildString {
            append(base.trim())
            append("\n\nStick strictly to verified facts; if unsure or lacking information, state that clearly instead of guessing.")
            append("\n\n[Response Style: ")
            append(responseLength.label)
            append("]\n")
            append(responseLength.instructionHint)
        }
    }
}

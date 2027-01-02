// SPDX-License-Identifier: Apache-2.0
package io.locian.feature.chat

import androidx.lifecycle.viewModelScope
import io.locian.core.common.AppResult
import io.locian.core.model.*
import io.locian.data.datastore.ChatPreferences
import io.locian.domain.inference.repository.*
import io.locian.domain.inference.usecases.LoadModelUseCase
import io.locian.domain.inference.usecases.ManageConversationUseCase
import io.locian.domain.inference.usecases.StreamChatResponseUseCase
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val preferences = Preferences()
    private val inference = Inference()
    private val chats = Chats()
    private val speech = Speech()
    private lateinit var vm: ChatViewModel

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        vm = ChatViewModel(
            StreamChatResponseUseCase(inference, chats),
            LoadModelUseCase(inference),
            ManageConversationUseCase(chats),
            preferences, speech, Voices()
        )
        vm.setConversation(1)
    }

    @After fun tearDown() {
        vm.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test fun switchWhileLoadingCancelsSendAndRejectsDoubleTap() {
        val gate = CompletableDeferred<Unit>()
        inference.loading = gate
        assertTrue(vm.sendMessage("Only for chat one"))
        assertTrue(vm.uiState.value.isGenerating)
        assertFalse(vm.sendMessage("Second tap"))
        vm.setConversation(2)
        gate.complete(Unit)
        assertEquals(2L, vm.uiState.value.conversationId)
        assertFalse(vm.uiState.value.isGenerating)
        assertTrue(chats.saved.isEmpty())
        assertTrue(inference.requests.isEmpty())
    }

    @Test fun stopDuringRetrievalDoesNotAffectNextRequest() {
        val gate = CompletableDeferred<Unit>()
        chats.retrieval = gate
        vm.sendMessage("Look up older notes")
        assertEquals(1, chats.saved.size)
        vm.stopGeneration()
        assertEquals(ReplyStatus.STOPPED, vm.uiState.value.replyStatus)
        chats.retrieval = null
        vm.sendMessage("Try again")
        gate.complete(Unit)
        assertEquals("Try again", inference.requests.single().prompt)
        assertEquals("Look up older notes", inference.requests.single().history.single().content)
        assertEquals(ReplyStatus.IDLE, vm.uiState.value.replyStatus)
    }

    @Test fun delayedSelectionCannotReattachOldObservers() {
        val gate = CompletableDeferred<Unit>()
        chats.selection = gate
        vm.setConversation(2)
        assertFalse(vm.sendMessage("Do not lose this draft"))
        chats.selection = null
        vm.setConversation(3)
        gate.complete(Unit)
        assertEquals("Chat 3", vm.uiState.value.conversationTitle)
        vm.sendMessage("Hello")
        assertTrue(vm.uiState.value.messages.all { it.conversationId == 3L })
        assertEquals(3L, inference.requests.single().conversationId)
    }

    @Test fun stoppedStreamIsNeverSavedOrSpoken() {
        inference.output = flow { emit("<think>unfinished"); awaitCancellation() }
        vm.sendMessage("Question")
        vm.stopGeneration()
        assertEquals(ReplyStatus.STOPPED, vm.uiState.value.replyStatus)
        assertEquals(ChatRole.USER, chats.saved.single().role)
        assertTrue(speech.spoken.isEmpty())
    }

    @Test fun stopKeepsAllReceivedPiecesEvenBeforeNextUiRefresh() {
        inference.output = flow { emit("Part"); emit(" two"); awaitCancellation() }
        vm.sendMessage("Question")
        vm.stopGeneration()
        assertEquals("Part two", vm.uiState.value.streamingText)
        assertEquals(ChatRole.USER, chats.saved.single().role)
        assertTrue(speech.spoken.isEmpty())
    }

    @Test fun streamFailureDoesNotCompleteOrReadPartialAnswer() {
        inference.output = flow { emit("Partial"); error("Decode failed") }
        vm.sendMessage("Question")
        val state = vm.uiState.value
        assertEquals("Decode failed", state.errorMessage)
        assertEquals("Partial", state.streamingText)
        assertEquals(ReplyStatus.FAILED, state.replyStatus)
        assertEquals(ChatRole.USER, chats.saved.single().role)
        assertTrue(speech.spoken.isEmpty())
    }

    @Test fun unsavedUserPromptCanBeRetriedWithoutGeneratingAnOrphanReply() {
        chats.failRole = ChatRole.USER
        vm.sendMessage("Keep me")
        assertEquals("Keep me", vm.uiState.value.pendingPrompt)
        assertTrue(inference.requests.isEmpty())
        chats.failRole = null
        vm.sendMessage("Keep me")
        assertNull(vm.uiState.value.pendingPrompt)
        assertEquals(2, chats.saved.size)
    }

    @Test fun failedReplyWriteCanBeRetriedWithoutGeneratingAgain() {
        chats.failRole = ChatRole.ASSISTANT
        vm.sendMessage("Question")
        assertEquals(ReplyStatus.UNSAVED, vm.uiState.value.replyStatus)
        assertTrue(speech.spoken.isEmpty())
        chats.failRole = null
        vm.retrySave()
        assertEquals(1, inference.requests.size)
        assertEquals(2, chats.saved.size)
        assertEquals(ReplyStatus.IDLE, vm.uiState.value.replyStatus)
    }

    @Test fun sendUsesLatestSettingsAndNativeTokenCountAndSpeaksOnlyAnswer() {
        assertTrue(vm.uiState.value.isModelLoaded)
        inference.loadedModelPath.value = null
        assertFalse(vm.uiState.value.isModelLoaded)
        preferences.inferenceConfig.value = InferenceConfig(temperature = 0.42f)
        vm.startNewConversation()
        vm.sendMessage("Question")
        assertEquals(0.42f, inference.config?.temperature)
        assertEquals("model.gguf", inference.requests.single().modelPath)
        assertEquals(42L, inference.requests.single().conversationId)
        val reply = chats.saved.last()
        assertEquals(inference.requests.single().replyId, reply.id)
        assertEquals("<think>draft</think>Answer", reply.content)
        assertEquals(7, reply.totalTokens)
        assertEquals(listOf("Answer"), speech.spoken)
    }

    private class Preferences : ChatPreferences {
        override val activeModelPath = flowOf("model.gguf")
        override val activeModelName = flowOf("Model")
        override val inferenceConfig = MutableStateFlow(InferenceConfig())
        override val showThinking = flowOf(true)
        override val autoReadResponses = flowOf(true)
        override suspend fun setResponseLength(length: ResponseLength) = Unit
    }

    private class Inference : InferenceRepository {
        override val loadedModelPath = MutableStateFlow<String?>("model.gguf")
        var loading: CompletableDeferred<Unit>? = null
        var config: InferenceConfig? = null
        var output: Flow<String> = flowOf("<think>", "draft", "</think>", "Answer")
        val requests = mutableListOf<InferenceRequest>()
        override fun isModelLoaded() = loadedModelPath.value != null
        override suspend fun loadModel(modelPath: String, config: InferenceConfig): AppResult<Boolean> {
            loading?.await()
            this.config = config
            loadedModelPath.value = modelPath
            return AppResult.Success(true)
        }
        override fun streamResponse(request: InferenceRequest): Flow<String> {
            requests.add(request)
            return output
        }
        override fun streamResponse(prompt: String): Flow<String> = error("Unexpected raw prompt")
        override fun stopGeneration() = Unit
        override fun getTokensPerSecond() = 2f
        override fun getTimeToFirstTokenMs() = 50L
        override fun getSampledTokens() = 7
        override suspend fun unloadModel() = Unit
        override suspend fun benchmarkModel(modelPath: String, config: InferenceConfig, prompt: String, maxSteps: Int) =
            error("Unexpected benchmark")
    }

    private class Chats : ChatRepository {
        private val messages = MutableStateFlow(emptyList<ChatMessage>())
        val saved get() = messages.value
        var failRole: ChatRole? = null
        var selection: CompletableDeferred<Unit>? = null
        var retrieval: CompletableDeferred<Unit>? = null
        override suspend fun getConversation(id: Long): Conversation {
            selection?.await()
            return Conversation(id, "Chat $id")
        }
        override fun getMessages(conversationId: Long) = messages.map { items ->
            items.filter { it.conversationId == conversationId }
        }
        override suspend fun getRecentMessages(conversationId: Long, limit: Int) =
            getMessages(conversationId).first().takeLast(limit)
        override suspend fun saveMessage(message: ChatMessage) {
            check(message.role != failRole) { "Write failed" }
            messages.value += message
        }
        override suspend fun retrieveContextForQuery(
            conversationId: Long, query: String, recentMessageIds: Set<String>, maxBudgetChars: Int
        ): RetrievedContext {
            retrieval?.await()
            return RetrievedContext()
        }
        override suspend fun createConversation(
            title: String, modelId: String, systemPrompt: String?, preferredResponseLength: ResponseLength?
        ) = 42L
        override fun observeMemoriesForConversation(conversationId: Long) = flowOf(emptyList<ContextMemory>())
        override fun getAllConversations() = emptyFlow<List<Conversation>>()
        override fun searchConversations(query: String) = emptyFlow<List<Conversation>>()
        override suspend fun updateConversationTitle(id: Long, title: String) = Unit
        override suspend fun updatePreferredResponseLength(conversationId: Long, responseLength: ResponseLength?) = Unit
        override suspend fun deleteConversation(id: Long) = Unit
        override suspend fun clearMessagesForConversation(conversationId: Long) = Unit
        override suspend fun deleteMemory(memoryId: Long) = Unit
    }

    private class Speech : SpeechController {
        val spoken = mutableListOf<String>()
        override val state = MutableStateFlow(SpeechPlaybackState())
        override fun speak(messageId: String, rawMarkdownText: String) { spoken += rawMarkdownText }
        override fun speakSample(speakerId: Int?, speedOverride: Float?) = Unit
        override fun toggleSpeak(messageId: String, rawMarkdownText: String) = Unit
        override fun warmUp() = Unit
        override fun cycleSpeed() = 1f
        override fun setSpeed(speed: Float) = Unit
        override fun stop() = Unit
        override fun clearError() = Unit
    }

    private class Voices : VoiceRepository {
        override val voicePackState = MutableStateFlow<VoicePackState>(VoicePackState.NotInstalled)
        override val availableVoices = emptyList<NeuralVoice>()
        override val packTotalBytes = 0L
        override fun refreshPackStatus() = Unit
        override fun startDownloadVoicePack() = Unit
        override fun cancelDownload() = Unit
        override suspend fun deleteVoicePack() = false
        override fun getVoicePackDirectory(): File = error("Unexpected request")
        override fun isVoicePackReady() = false
        override fun findVoiceById(speakerId: Int): NeuralVoice = error("Unexpected request")
    }
}

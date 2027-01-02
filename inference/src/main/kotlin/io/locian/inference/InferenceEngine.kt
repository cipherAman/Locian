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

package io.locian.inference

import android.util.Log
import io.locian.core.common.MessageContentParser
import io.locian.core.model.ChatMessage
import io.locian.core.model.ChatRole
import io.locian.core.model.InferenceConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.FileNotFoundException
import kotlin.coroutines.coroutineContext

class InferenceEngine(private val nativeLibDir: String? = null) {

    companion object {
        private const val TAG = "InferenceEngine"
        @Volatile
        private var isNativeLibraryLoaded = false
        @Volatile
        private var isBackendsInitialized = false

        init {
            loadNativeLibraries()
        }

        @JvmStatic
        private external fun getCPUFeatures(): String

        private fun loadNativeLibraries() {
            if (isNativeLibraryLoaded) return
            try {
                System.loadLibrary("locian_cpu_features")
                val cpuFeatures = runCatching { getCPUFeatures() }.getOrDefault("")
                Log.i(TAG, "Detected CPU features: $cpuFeatures")
                System.loadLibrary("locian_inference")
                isNativeLibraryLoaded = true
                Log.i(TAG, "Successfully loaded native inference library")
            } catch (e: Throwable) {
                Log.e(TAG, "Fatal: unable to load native inference library", e)
            }
        }
    }

    init {
        ensureBackendsInitialized()
    }

    private fun ensureBackendsInitialized() {
        if (!isNativeLibraryLoaded || isBackendsInitialized) return
        synchronized(InferenceEngine::class.java) {
            if (!isBackendsInitialized) {
                runCatching {
                    initBackends(nativeLibDir)
                    isBackendsInitialized = true
                }.onFailure {
                    Log.w(TAG, "Failed to initialize GGML backends from $nativeLibDir", it)
                }
            }
        }
    }

    private val nativeLock = Any()
    @Volatile
    private var nativeHandle: Long = 0L
    private data class Session(val conversationId: Long?, val replyId: String?)
    private var session: Session? = null

    data class CompletionStats(val tokensPerSecond: Float, val timeToFirstTokenMs: Long, val sampledTokens: Int)
    @Volatile var lastCompletion = CompletionStats(0f, 0L, 0)
        private set

    // Decode holds nativeLock. Stop must remain callable during a long prefill, so the
    // interrupt handle is published and detached separately before freeing the model.
    private val stopLock = Any()
    @Volatile private var generation: Any? = null
    private val _loadedPath = MutableStateFlow<String?>(null)
    val loadedPath = _loadedPath.asStateFlow()
    private var loadedConfig: InferenceConfig? = null

    val isModelLoaded: Boolean
        get() = nativeHandle != 0L

    fun loadModel(modelPath: String, config: InferenceConfig = InferenceConfig()): Boolean {
        val file = File(modelPath)
        if (!file.exists()) {
            throw FileNotFoundException("Model file does not exist at $modelPath")
        }

        ensureBackendsInitialized()
        synchronized(nativeLock) {
            // System prompt and response style are supplied per request.
            val loadConfig = config.copy(systemPrompt = "", responseLength = io.locian.core.model.ResponseLength.BALANCED)
            if (_loadedPath.value == modelPath && loadedConfig == loadConfig) return true
            releaseLocked()
            nativeHandle = loadModel(
                modelPath = modelPath,
                minP = config.minP,
                temperature = config.temperature,
                topP = config.topP,
                repeatPenalty = config.repeatPenalty,
                repeatLastN = 64,
                storeChats = true,
                contextSize = config.contextLength.toLong(),
                chatTemplate = "",
                systemPrompt = config.systemPrompt,
                nThreads = config.nThreads,
                useMmap = config.useMmap,
                useMlock = config.useMlock
            )

            if (nativeHandle != 0L) {
                loadedConfig = loadConfig
                _loadedPath.value = modelPath
            }
            return nativeHandle != 0L
        }
    }

    // Hydrate under the same lock as startCompletion so a delayed selection cannot change
    // the active prompt. Only reuse KV state if its last reply actually reached the database.
    private fun prepareHistory(handle: Long, conversationId: Long?, history: List<ChatMessage>) {
        val previous = session
        val reusable = previous?.replyId != null && previous.conversationId == conversationId &&
            previous.replyId == history.lastOrNull()?.id
        session = Session(conversationId, null)
        if (reusable || (previous == null && history.isEmpty())) return

        clearMessages(handle)
        for (message in history) {
            val content = if (message.role == ChatRole.ASSISTANT) {
                MessageContentParser.stripThinkingBlocks(message.content)
            } else {
                message.content
            }
            if (content.isNotBlank()) addChatMessage(handle, content, message.role.name.lowercase())
        }
    }

    fun generate(
        prompt: String,
        contextBlock: String = "",
        systemPromptOverride: String? = null,
        maxNewTokens: Int = -1,
        maxThinkingTokens: Int = 256,
        enableThinking: Boolean = true,
        conversationId: Long? = null,
        modelPath: String? = null,
        history: List<ChatMessage> = emptyList(),
        replyId: String? = null
    ): Flow<String> = flow {
        val ticket = Any()
        val context = currentCoroutineContext()
        try {
            val handle = nativeStep {
                synchronized(nativeLock) {
                    context.ensureActive()
                    val handle = nativeHandle
                    check(handle != 0L) { "Model is not loaded" }
                    check(modelPath == null || modelPath == _loadedPath.value) { "Selected model changed" }
                    require(history.all { it.conversationId == conversationId }) { "Chat history changed" }
                    synchronized(stopLock) {
                        check(generation == null) { "Generation is already in progress" }
                        generation = ticket
                    }
                    prepareHistory(handle, conversationId, history)
                    context.ensureActive()
                    check(generation === ticket) { "Generation interrupted" }
                    startCompletionWithOptions(
                        handle, prompt, contextBlock.ifBlank { null }, systemPromptOverride,
                        maxNewTokens, maxThinkingTokens, enableThinking
                    )
                    handle
                }
            }
            emitCompletion {
                synchronized(nativeLock) {
                    check(generation === ticket) { "Generation interrupted" }
                    val piece = completionLoop(handle)
                    check(generation === ticket) { "Generation interrupted" }
                    if (piece == "[EOG]") {
                        lastCompletion = CompletionStats(
                            getResponseGenerationSpeed(handle),
                            (getTimeToFirstToken(handle) * 1000).toLong(),
                            getSampledTokens(handle)
                        )
                        session = Session(conversationId, replyId)
                    }
                    piece
                }
            }
        } finally {
            synchronized(stopLock) {
                if (generation === ticket) generation = null
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Runs a bounded generation on the dedicated benchmark engine that owns this native handle. */
    suspend fun runBenchmark(prompt: String, maxSteps: Int) {
        coroutineContext.ensureActive()
        startCompletion(nativeHandle, prompt)
        repeat(maxSteps) {
            coroutineContext.ensureActive()
            val piece = completionLoop(nativeHandle)
            if (piece == null || piece == "[EOG]") return
        }
    }

    fun stopGeneration() {
        synchronized(stopLock) {
            if (generation != null) {
                generation = null
                stopCompletion(nativeHandle)
            }
        }
    }

    fun getResponseGenerationSpeed(): Float = synchronized(nativeLock) {
        if (nativeHandle != 0L) getResponseGenerationSpeed(nativeHandle) else 0f
    }

    fun getTimeToFirstToken(): Float = synchronized(nativeLock) {
        if (nativeHandle != 0L) getTimeToFirstToken(nativeHandle) else 0f
    }

    fun close() {
        stopGeneration()
        synchronized(nativeLock) { releaseLocked() }
    }

    private fun releaseLocked() {
        val oldHandle = synchronized(stopLock) {
            generation = null
            session = null
            _loadedPath.value = null
            loadedConfig = null
            nativeHandle.also { nativeHandle = 0L }
        }
        if (oldHandle != 0L) close(oldHandle)
    }

    // Native methods
    private external fun initBackends(nativeLibDir: String?)

    private external fun loadModel(
        modelPath: String,
        minP: Float,
        temperature: Float,
        topP: Float,
        repeatPenalty: Float,
        repeatLastN: Int,
        storeChats: Boolean,
        contextSize: Long,
        chatTemplate: String,
        systemPrompt: String,
        nThreads: Int,
        useMmap: Boolean,
        useMlock: Boolean
    ): Long

    private external fun addChatMessage(modelPtr: Long, message: String, role: String)
    private external fun clearMessages(modelPtr: Long)
    private external fun startCompletion(modelPtr: Long, prompt: String): Boolean
    private external fun startCompletionWithOptions(
        modelPtr: Long,
        prompt: String,
        contextBlock: String?,
        systemPromptOverride: String?,
        maxNewTokens: Int,
        maxThinkingTokens: Int,
        enableThinking: Boolean
    ): Boolean
    private external fun completionLoop(modelPtr: Long): String?
    private external fun stopCompletion(modelPtr: Long)
    private external fun getResponseGenerationSpeed(modelPtr: Long): Float
    private external fun getTimeToFirstToken(modelPtr: Long): Float
    private external fun getSampledTokens(modelPtr: Long): Int
    private external fun close(modelPtr: Long)
}

// Stop can invalidate a ticket or abort JNI just as the producer is cancelled.
// An interrupted native call must not turn cancellation into a parent job failure.
private suspend inline fun <T> nativeStep(block: () -> T): T {
    val context = currentCoroutineContext()
    context.ensureActive()
    return try {
        block()
    } catch (e: Exception) {
        context.ensureActive()
        throw e
    }
}

// Always suspend outside nativeLock. A slow UI must never drop pieces from saved history.
internal suspend fun FlowCollector<String>.emitCompletion(next: () -> String?) {
    while (true) {
        val piece = nativeStep { next() ?: error("Native generation failed") }
        if (piece == "[EOG]") return
        if (piece.isNotEmpty()) emit(piece)
    }
}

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

package io.locian.data.repository

import io.locian.core.common.AppResult
import io.locian.core.model.InferenceConfig
import io.locian.core.model.ModelBenchmarkMetrics
import io.locian.domain.inference.repository.InferenceRepository
import io.locian.domain.inference.repository.InferenceRequest
import io.locian.inference.InferenceEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InferenceRepositoryImpl @Inject constructor(
    private val inferenceEngine: InferenceEngine
) : InferenceRepository {

    private val loadMutex = Mutex()

    override val loadedModelPath = inferenceEngine.loadedPath

    override fun isModelLoaded(): Boolean = inferenceEngine.isModelLoaded

    override suspend fun loadModel(modelPath: String, config: InferenceConfig): AppResult<Boolean> {
        return loadMutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val success = inferenceEngine.loadModel(modelPath, config)
                    if (success) {
                        AppResult.Success(true)
                    } else {
                        AppResult.Error(IllegalStateException("Failed to load model from $modelPath"))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    AppResult.Error(t)
                }
            }
        }
    }

    override fun streamResponse(prompt: String): Flow<String> {
        return inferenceEngine.generate(prompt)
    }

    override fun streamResponse(request: InferenceRequest): Flow<String> {
        return inferenceEngine.generate(
            prompt = request.prompt,
            contextBlock = request.contextBlock,
            systemPromptOverride = request.systemPromptOverride,
            maxNewTokens = request.maxNewTokens,
            maxThinkingTokens = request.maxThinkingTokens,
            enableThinking = request.enableThinking,
            conversationId = request.conversationId,
            modelPath = request.modelPath,
            history = request.history,
            replyId = request.replyId
        )
    }

    override fun stopGeneration() {
        inferenceEngine.stopGeneration()
    }

    override fun getTokensPerSecond() = inferenceEngine.lastCompletion.tokensPerSecond

    override fun getTimeToFirstTokenMs() = inferenceEngine.lastCompletion.timeToFirstTokenMs

    override fun getSampledTokens() = inferenceEngine.lastCompletion.sampledTokens

    override suspend fun benchmarkModel(
        modelPath: String,
        config: InferenceConfig,
        prompt: String,
        maxSteps: Int
    ): AppResult<ModelBenchmarkMetrics> = loadMutex.withLock {
        withContext(Dispatchers.IO) {
            if (inferenceEngine.isModelLoaded) {
                return@withContext AppResult.Error(
                    IllegalStateException("Use Unload RAM in Model Manager before running a benchmark.")
                )
            }

            val benchmarkEngine = InferenceEngine()
            try {
                ensureActive()
                check(benchmarkEngine.loadModel(modelPath, config)) { "Could not load the model." }
                benchmarkEngine.runBenchmark(prompt, maxSteps)

                val speed = benchmarkEngine.getResponseGenerationSpeed()
                val firstTokenSeconds = benchmarkEngine.getTimeToFirstToken()
                check(speed.isFinite() && speed > 0f && firstTokenSeconds.isFinite() && firstTokenSeconds > 0f) {
                    "The model finished before enough tokens were measured."
                }
                AppResult.Success(ModelBenchmarkMetrics(speed, firstTokenSeconds * 1000f))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppResult.Error(error)
            } catch (error: LinkageError) {
                AppResult.Error(error, "The native inference engine is unavailable on this device.")
            } finally {
                benchmarkEngine.close()
            }
        }
    }

    override suspend fun unloadModel() {
        loadMutex.withLock { withContext(Dispatchers.IO) { inferenceEngine.close() } }
    }
}

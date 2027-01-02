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

import io.locian.core.model.DownloadProgress
import io.locian.core.model.DownloadStatus
import io.locian.core.model.ModelInfo
import io.locian.data.database.dao.DownloadedModelDao
import io.locian.data.database.entities.DownloadedModelEntity
import io.locian.data.network.ModelCatalog
import io.locian.data.network.ModelDownloader
import io.locian.domain.inference.repository.ModelRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ModelRepositoryImpl @Inject constructor(
    private val downloadedModelDao: DownloadedModelDao,
    private val modelDownloader: ModelDownloader
) : ModelRepository {

    override fun getCuratedModels(): List<ModelInfo> {
        return ModelCatalog.curatedModels
    }

    override fun getDownloadedModels(): Flow<List<ModelInfo>> {
        return downloadedModelDao.getAllDownloadedModels().map { entities ->
            entities.map { entity ->
                val file = File(entity.localPath)
                ModelInfo(
                    id = entity.id,
                    name = entity.name,
                    description = "Downloaded local model",
                    repoId = "",
                    filename = file.name,
                    downloadUrl = "",
                    sizeBytes = entity.sizeBytes,
                    isDownloaded = true,
                    localPath = entity.localPath
                )
            }
        }
    }

    override fun downloadModel(model: ModelInfo, destinationDir: File): Flow<DownloadProgress> {
        val targetFile = File(destinationDir, model.filename)
        return modelDownloader.downloadModel(
            modelId = model.id,
            downloadUrl = model.downloadUrl,
            destinationFile = targetFile,
            expectedSha256 = model.sha256.orEmpty(),
            expectedBytes = model.sizeBytes
        ).onEach { progress ->
            if (progress.status == DownloadStatus.COMPLETED) {
                downloadedModelDao.insertDownloadedModel(
                    DownloadedModelEntity(
                        id = model.id,
                        name = model.name,
                        localPath = targetFile.absolutePath,
                        sizeBytes = model.sizeBytes
                    )
                )
            }
        }.flowOn(Dispatchers.IO)
    }

    override suspend fun deleteModel(modelId: String): Boolean = withContext(Dispatchers.IO) {
        val model = downloadedModelDao.getDownloadedModelById(modelId) ?: return@withContext false
        // Older imports could share a path with a catalog entry.
        val file = File(model.localPath)
        if (!downloadedModelDao.hasOtherOwner(model.localPath, modelId) && file.exists() && !file.delete()) {
            return@withContext false
        }
        downloadedModelDao.deleteDownloadedModelById(modelId)
        true
    }

    override suspend fun importLocalModel(
        displayName: String,
        destinationDir: File,
        openInput: () -> InputStream?
    ): ModelInfo = withContext(Dispatchers.IO) {
        val name = File(displayName).name
        require(name.endsWith(".gguf", ignoreCase = true)) { "Choose a .gguf model file." }
        destinationDir.mkdirs()
        // Only the database publishes an import. Never use a provider-supplied name as a path.
        val file = File.createTempFile("local-", ".gguf", destinationDir)
        var registered = false
        try {
            val stream = requireNotNull(openInput()) { "Could not open the selected file." }
            stream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            // Screen out non-models and truncated headers. llama.cpp validates the tensors at load.
            DataInputStream(file.inputStream().buffered()).use { header ->
                require(file.length() > 24 && header.readInt() == 0x47475546 &&
                    Integer.reverseBytes(header.readInt()) in 2..3 &&
                    java.lang.Long.reverseBytes(header.readLong()) > 0 &&
                    java.lang.Long.reverseBytes(header.readLong()) > 0
                ) { "Invalid or incomplete GGUF model." }
            }
            ensureActive()
            val model = ModelInfo(
                id = file.nameWithoutExtension,
                name = name.substringBeforeLast('.').replace("-", " ").replace("_", " "),
                description = "Custom imported GGUF model",
                repoId = "",
                filename = file.name,
                downloadUrl = "",
                sizeBytes = file.length(),
                isDownloaded = true,
                localPath = file.absolutePath
            )
            downloadedModelDao.insertDownloadedModel(
                DownloadedModelEntity(
                    id = model.id,
                    name = model.name,
                    localPath = file.absolutePath,
                    sizeBytes = model.sizeBytes
                )
            )
            registered = true
            model
        } finally {
            if (!registered) file.delete()
        }
    }
}

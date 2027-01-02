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

package io.locian.data.network

import io.locian.core.model.DownloadProgress
import io.locian.core.model.DownloadStatus
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class ModelDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
) {
    // Both the foreground service and the voice installer can be restarted during cancellation.
    private val writers = ConcurrentHashMap<File, Mutex>()

    fun downloadModel(
        modelId: String,
        downloadUrl: String,
        destinationFile: File,
        expectedSha256: String,
        expectedBytes: Long
    ): Flow<DownloadProgress> = flow {
        require(expectedBytes > 0 && expectedSha256.matches(Regex("[0-9a-fA-F]{64}"))) {
            "Missing or invalid download verification details."
        }
        destinationFile.parentFile?.mkdirs()
        writers.getOrPut(destinationFile) { Mutex() }.withLock {
            val temp = File(destinationFile.parentFile, "${destinationFile.name}.download")
            if (temp.length() > expectedBytes) discard(temp)

            // A cancelled verification leaves a complete temporary file. Verify it locally.
            val cached = if (temp.length() == expectedBytes) temp else destinationFile
            if (cached.length() == expectedBytes && verify(modelId, cached, expectedSha256)) {
                if (cached == temp) install(temp, destinationFile)
            } else {
                if (temp.length() == expectedBytes) discard(temp)
                if (!transfer(modelId, downloadUrl, temp, expectedBytes)) {
                    discard(temp)
                    check(transfer(modelId, downloadUrl, temp, expectedBytes)) { "Invalid response range" }
                }
                check(temp.length() == expectedBytes) { "Incomplete download. Retry to resume." }
                if (!verify(modelId, temp, expectedSha256)) {
                    discard(temp)
                    throw IOException("Checksum mismatch. Please retry the download.")
                }
                install(temp, destinationFile)
            }
            emit(DownloadProgress(modelId, expectedBytes, expectedBytes, 100, status = DownloadStatus.COMPLETED))
        }
    }.catch { error ->
        currentCoroutineContext().ensureActive()
        emit(DownloadProgress(modelId, status = DownloadStatus.FAILED, errorMessage = error.message ?: "Download failed"))
    }.flowOn(Dispatchers.IO)

    // Return false only if the partial file must be discarded before a single fresh request.
    private suspend fun FlowCollector<DownloadProgress>.transfer(
        id: String,
        url: String,
        temp: File,
        total: Long
    ): Boolean = coroutineScope {
        val offset = temp.length()
        emit(DownloadProgress(id, offset, total, (offset * 100 / total).toInt(), status = DownloadStatus.DOWNLOADING))
        val request = Request.Builder().url(url)
            .header("Accept-Encoding", "identity")
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }
            .build()
        val call = client.newCall(request)
        // Interrupt execute() and blocking reads as soon as cancellation begins.
        val transfer = coroutineContext
        val cancellation = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!transfer.isActive) call.cancel()
            }
        }
        try {
            call.execute().use { response ->
                val append = when (response.code) {
                    200 -> false
                    206 -> {
                        val expected = "bytes $offset-${total - 1}/$total"
                        if (!response.header("Content-Range").equals(expected, ignoreCase = true)) {
                            return@coroutineScope false
                        }
                        true
                    }
                    416 -> return@coroutineScope false
                    else -> throw IOException("Download failed (HTTP ${response.code})")
                }
                val body = response.body ?: throw IOException("Empty response body")
                var written = if (append) offset else 0L
                val length = body.contentLength()
                if (length >= 0 && length != total - written) {
                    if (append) return@coroutineScope false
                    throw IOException("Unexpected download size")
                }
                val input = body.byteStream()
                val buffer = ByteArray(64 * 1024)
                var lastUpdate = System.nanoTime()
                var previous = written
                ensureActive()
                java.io.FileOutputStream(temp, append).use { output ->
                    while (true) {
                        val count = input.read(buffer)
                        ensureActive()
                        if (count < 0) break
                        if (count > total - written) throw IOException("Download exceeds expected size")
                        output.write(buffer, 0, count)
                        written += count
                        val now = System.nanoTime()
                        if (now - lastUpdate >= 300_000_000L) {
                            val speed = ((written - previous) * 1e9 / (now - lastUpdate)).toLong()
                            emit(DownloadProgress(id, written, total, (written * 100 / total).toInt(), speed, DownloadStatus.DOWNLOADING))
                            lastUpdate = now
                            previous = written
                        }
                    }
                }
                true
            }
        } finally {
            cancellation.cancel()
        }
    }

    private suspend fun FlowCollector<DownloadProgress>.verify(id: String, file: File, hash: String): Boolean {
        emit(DownloadProgress(id, file.length(), file.length(), 100, status = DownloadStatus.VERIFYING))
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.equals(hash, ignoreCase = true)
    }

    private suspend fun install(temp: File, destination: File) {
        currentCoroutineContext().ensureActive()
        Files.move(temp.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private fun discard(file: File) {
        Files.deleteIfExists(file.toPath())
    }
}

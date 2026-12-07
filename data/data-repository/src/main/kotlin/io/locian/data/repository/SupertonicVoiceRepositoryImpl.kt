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

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.locian.core.model.DownloadStatus
import io.locian.core.model.NeuralVoice
import io.locian.core.model.VoiceGender
import io.locian.core.model.VoicePackState
import io.locian.data.network.ModelDownloader
import io.locian.domain.inference.repository.VoiceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Singleton
class SupertonicVoiceRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelDownloader: ModelDownloader
) : VoiceRepository {

    companion object {
        private const val SUPERTONIC_DIR_RELATIVE = "tts/supertonic-int8-2026-03-06"
        private const val LEGACY_KOKORO_DIR_RELATIVE = "tts/kokoro-int8-multi-lang-v1_0"
        private const val SUPERTONIC_READY_MARKER = ".supertonic_v1_ready"
        private const val SUPERTONIC_ARCHIVE_FILENAME = "sherpa-onnx-supertonic-tts-int8-2026-03-06.tar.bz2"
        private const val SUPERTONIC_ARCHIVE_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$SUPERTONIC_ARCHIVE_FILENAME"
        private const val SUPERTONIC_ARCHIVE_SIZE_BYTES = 84_692_981L
        private const val SUPERTONIC_ARCHIVE_SHA256 =
            "8c74359f63edd5045d47747f65331f0f6dbcbc91d7e898dd756d631295fe3259"

        const val SUPERTONIC_DURATION_PREDICTOR = "duration_predictor.int8.onnx"
        const val SUPERTONIC_TEXT_ENCODER = "text_encoder.int8.onnx"
        const val SUPERTONIC_VECTOR_ESTIMATOR = "vector_estimator.int8.onnx"
        const val SUPERTONIC_VOCODER = "vocoder.int8.onnx"
        const val SUPERTONIC_TTS_JSON = "tts.json"
        const val SUPERTONIC_UNICODE_INDEXER = "unicode_indexer.bin"
        const val SUPERTONIC_VOICE_STYLE = "voice.bin"

        private val SUPERTONIC_REQUIRED_FILES = mapOf(
            SUPERTONIC_DURATION_PREDICTOR to 1_521_526L,
            SUPERTONIC_TEXT_ENCODER to 27_431_318L,
            SUPERTONIC_VECTOR_ESTIMATOR to 40_686_657L,
            SUPERTONIC_VOCODER to 25_977_132L,
            SUPERTONIC_VOICE_STYLE to 517_168L,
            SUPERTONIC_UNICODE_INDEXER to 262_144L,
            SUPERTONIC_TTS_JSON to 8_699L
        )
        private val SUPERTONIC_INSTALLED_BYTES = SUPERTONIC_REQUIRED_FILES.values.sum()

        private val SUPERTONIC_VOICES = listOf(
            NeuralVoice(
                speakerId = 0,
                code = "F1",
                displayName = "Aria (F1)",
                gender = VoiceGender.FEMALE,
                description = "Warm, natural default voice"
            ),
            NeuralVoice(
                speakerId = 1,
                code = "F2",
                displayName = "Clara (F2)",
                gender = VoiceGender.FEMALE,
                description = "Bright, crisp articulation"
            ),
            NeuralVoice(
                speakerId = 2,
                code = "F3",
                displayName = "Elena (F3)",
                gender = VoiceGender.FEMALE,
                description = "Expressive reading voice"
            ),
            NeuralVoice(
                speakerId = 3,
                code = "F4",
                displayName = "Maya (F4)",
                gender = VoiceGender.FEMALE,
                description = "Calm, steady narration"
            ),
            NeuralVoice(
                speakerId = 4,
                code = "F5",
                displayName = "Sophia (F5)",
                gender = VoiceGender.FEMALE,
                description = "Rich studio timbre"
            ),
            NeuralVoice(
                speakerId = 5,
                code = "M1",
                displayName = "Liam (M1)",
                gender = VoiceGender.MALE,
                description = "Natural conversational voice"
            ),
            NeuralVoice(
                speakerId = 6,
                code = "M2",
                displayName = "Noah (M2)",
                gender = VoiceGender.MALE,
                description = "Deep, steady tone"
            ),
            NeuralVoice(
                speakerId = 7,
                code = "M3",
                displayName = "Ethan (M3)",
                gender = VoiceGender.MALE,
                description = "Clear upbeat delivery"
            ),
            NeuralVoice(
                speakerId = 8,
                code = "M4",
                displayName = "Lucas (M4)",
                gender = VoiceGender.MALE,
                description = "Assertive reading voice"
            ),
            NeuralVoice(
                speakerId = 9,
                code = "M5",
                displayName = "Oliver (M5)",
                gender = VoiceGender.MALE,
                description = "Smooth baritone voice"
            )
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    override val availableVoices: List<NeuralVoice> = SUPERTONIC_VOICES
    override val packTotalBytes: Long = SUPERTONIC_ARCHIVE_SIZE_BYTES

    private val _voicePackState = MutableStateFlow(computePackState())
    override val voicePackState: StateFlow<VoicePackState> = _voicePackState.asStateFlow()

    init {
        scope.launch {
            val legacyDir = File(context.filesDir, LEGACY_KOKORO_DIR_RELATIVE)
            if (legacyDir.exists()) {
                legacyDir.deleteRecursively()
            }
        }
    }

    override fun getVoicePackDirectory(): File = File(context.filesDir, SUPERTONIC_DIR_RELATIVE)

    override fun isVoicePackReady(): Boolean {
        val dir = getVoicePackDirectory()
        val marker = File(dir, SUPERTONIC_READY_MARKER)
        if (!marker.exists()) return false
        return SUPERTONIC_REQUIRED_FILES.all { (filename, expectedBytes) ->
            val f = File(dir, filename)
            f.exists() && f.length() == expectedBytes
        }
    }

    override fun refreshPackStatus() {
        if (downloadJob?.isActive != true) {
            _voicePackState.value = computePackState()
        }
    }

    override fun findVoiceById(speakerId: Int): NeuralVoice {
        return SUPERTONIC_VOICES.firstOrNull { it.speakerId == speakerId } ?: SUPERTONIC_VOICES.first()
    }

    override fun startDownloadVoicePack() {
        if (downloadJob?.isActive == true) return
        if (isVoicePackReady()) {
            _voicePackState.value = computePackState()
            return
        }
        downloadJob = launchSupertonicDownload()
    }

    override fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        File(getVoicePackDirectory(), SUPERTONIC_READY_MARKER).delete()
        _voicePackState.value = computePackState()
    }

    override suspend fun deleteVoicePack(): Boolean = withContext(Dispatchers.IO) {
        downloadJob?.cancel()
        downloadJob = null
        val dir = getVoicePackDirectory()
        val deleted = if (dir.exists()) dir.deleteRecursively() else true
        _voicePackState.value = VoicePackState.NotInstalled
        deleted
    }

    private fun launchSupertonicDownload(): Job = scope.launch {
        val dir = getVoicePackDirectory()
        dir.mkdirs()
        File(dir, SUPERTONIC_READY_MARKER).delete()

        val archiveFile = File(dir, SUPERTONIC_ARCHIVE_FILENAME)
        _voicePackState.value = VoicePackState.Downloading(
            progressPercent = 0,
            downloadedBytes = 0L,
            totalBytes = SUPERTONIC_ARCHIVE_SIZE_BYTES,
            currentFileLabel = "Preparing Supertonic voice pack..."
        )

        try {
            if (!isFileVerified(archiveFile, SUPERTONIC_ARCHIVE_SIZE_BYTES, SUPERTONIC_ARCHIVE_SHA256)) {
                if (archiveFile.exists()) {
                    archiveFile.delete()
                }
                var succeeded = false
                var failureMessage: String? = null

                modelDownloader.downloadModel(
                    modelId = "supertonic-fast-int8",
                    downloadUrl = SUPERTONIC_ARCHIVE_URL,
                    destinationFile = archiveFile,
                    expectedSha256 = SUPERTONIC_ARCHIVE_SHA256
                ).collect { progress ->
                    when (progress.status) {
                        DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED, DownloadStatus.IDLE -> {
                            val pct = ((progress.downloadedBytes * 85) / SUPERTONIC_ARCHIVE_SIZE_BYTES)
                                .toInt()
                                .coerceIn(0, 85)
                            _voicePackState.value = VoicePackState.Downloading(
                                progressPercent = pct,
                                downloadedBytes = progress.downloadedBytes.coerceAtMost(SUPERTONIC_ARCHIVE_SIZE_BYTES),
                                totalBytes = SUPERTONIC_ARCHIVE_SIZE_BYTES,
                                currentFileLabel = "Downloading Supertonic Voice (80.8 MB)..."
                            )
                        }

                        DownloadStatus.VERIFYING -> {
                            _voicePackState.value = VoicePackState.Downloading(
                                progressPercent = 87,
                                downloadedBytes = SUPERTONIC_ARCHIVE_SIZE_BYTES,
                                totalBytes = SUPERTONIC_ARCHIVE_SIZE_BYTES,
                                currentFileLabel = "Verifying Supertonic checksum..."
                            )
                        }

                        DownloadStatus.COMPLETED -> succeeded = true
                        DownloadStatus.FAILED -> failureMessage = progress.errorMessage ?: "Supertonic download failed"
                        DownloadStatus.CANCELLED -> throw CancellationException("Supertonic download cancelled")
                    }
                }

                if (!succeeded || !archiveFile.exists() || archiveFile.length() != SUPERTONIC_ARCHIVE_SIZE_BYTES) {
                    archiveFile.delete()
                    throw IllegalStateException(failureMessage ?: "Supertonic archive verification failed")
                }
            }

            _voicePackState.value = VoicePackState.Downloading(
                progressPercent = 90,
                downloadedBytes = SUPERTONIC_ARCHIVE_SIZE_BYTES,
                totalBytes = SUPERTONIC_ARCHIVE_SIZE_BYTES,
                currentFileLabel = "Unpacking Supertonic voice..."
            )

            unpackSupertonicArchive(archiveFile, dir)
            archiveFile.delete()
            File(dir, SUPERTONIC_READY_MARKER).writeText("1")
            _voicePackState.value = VoicePackState.Installed(SUPERTONIC_INSTALLED_BYTES)
        } catch (_: CancellationException) {
            File(dir, SUPERTONIC_READY_MARKER).delete()
            _voicePackState.value = computePackState()
        } catch (e: Exception) {
            File(dir, SUPERTONIC_READY_MARKER).delete()
            _voicePackState.value = VoicePackState.Failed(e.message ?: "Supertonic voice setup failed")
        } finally {
            downloadJob = null
        }
    }

    private suspend fun unpackSupertonicArchive(archiveFile: File, destDir: File) {
        val stagingDir = File(destDir, ".staging")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        stagingDir.mkdirs()

        val canonicalStaging = stagingDir.canonicalPath
        val buffer = ByteArray(64 * 1024)

        try {
            TarArchiveInputStream(
                BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archiveFile)))
            ).use { tarIn ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = tarIn.nextEntry ?: break
                    if (entry.isDirectory) continue

                    val relativeName = entry.name.substringAfter('/').trimStart('/')
                    if (relativeName !in SUPERTONIC_REQUIRED_FILES) continue

                    val outFile = File(stagingDir, relativeName)
                    val canonicalOut = outFile.canonicalPath
                    if (!canonicalOut.startsWith(canonicalStaging + File.separator)) {
                        throw SecurityException("Invalid archive entry path: ${entry.name}")
                    }

                    FileOutputStream(outFile).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = tarIn.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }

            SUPERTONIC_REQUIRED_FILES.forEach { (filename, expectedBytes) ->
                val staged = File(stagingDir, filename)
                if (!staged.exists() || staged.length() != expectedBytes) {
                    throw IllegalStateException("Missing or corrupt Supertonic file: $filename")
                }
                val finalTarget = File(destDir, filename)
                if (finalTarget.exists()) finalTarget.delete()
                if (!staged.renameTo(finalTarget)) {
                    throw IllegalStateException("Failed to install Supertonic file: $filename")
                }
            }
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private fun computePackState(): VoicePackState {
        return if (isVoicePackReady()) {
            VoicePackState.Installed(SUPERTONIC_INSTALLED_BYTES)
        } else {
            VoicePackState.NotInstalled
        }
    }

    private fun isFileVerified(file: File, expectedSize: Long, expectedSha256: String): Boolean {
        if (!file.exists() || file.length() != expectedSize) return false
        return computeSha256(file).equals(expectedSha256, ignoreCase = true)
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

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

import android.app.ActivityManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.getOfflineTtsConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import io.locian.core.common.MessageContentParser
import io.locian.core.model.SpeechEngineKind
import io.locian.core.model.SpeechPlaybackState
import io.locian.core.model.VoicePackState
import io.locian.data.datastore.AppPreferences
import io.locian.domain.inference.repository.SpeechController
import io.locian.domain.inference.repository.VoiceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

@Singleton
class SupertonicSpeechControllerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val voiceRepository: VoiceRepository,
    private val appPreferences: AppPreferences
) : SpeechController {

    companion object {
        const val SAMPLE_MESSAGE_ID = "__voice_sample__"
        private val SPEED_STEPS = listOf(0.85f, 1.0f, 1.15f, 1.25f, 1.50f)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ttsMutex = Mutex()
    private val playbackEpoch = AtomicLong(0L)

    private var playbackJob: Job? = null
    private var warmupJob: Job? = null
    private var supertonicTts: OfflineTts? = null

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    @Volatile
    private var activePcmChannel: Channel<FloatArray>? = null

    @Volatile
    private var currentSpeed: Float = 1.0f

    @Volatile
    private var currentSpeakerId: Int = AppPreferences.DEFAULT_SUPERTONIC_SPEAKER_ID

    private var systemTts: TextToSpeech? = null
    private var systemTtsInitDeferred: CompletableDeferred<Boolean>? = null
    private var activeSystemUtteranceDeferred: CompletableDeferred<Unit>? = null

    private val _state = MutableStateFlow(SpeechPlaybackState())
    override val state: StateFlow<SpeechPlaybackState> = _state.asStateFlow()

    init {
        scope.launch {
            appPreferences.speechSpeed.distinctUntilChanged().collect { speed ->
                currentSpeed = speed
                _state.update { it.copy(speechSpeed = speed) }
            }
        }
        scope.launch {
            appPreferences.supertonicSpeakerId.distinctUntilChanged().collect { speakerId ->
                currentSpeakerId = speakerId
            }
        }
        scope.launch {
            voiceRepository.voicePackState.collect { packState ->
                if (packState !is VoicePackState.Installed && supertonicTts != null) {
                    if (_state.value.engineKind == SpeechEngineKind.SUPERTONIC_NEURAL) {
                        stop()
                    }
                    releaseEngineSafely()
                }
            }
        }
    }

    override fun warmUp() {
        if (!voiceRepository.isVoicePackReady()) return
        if (supertonicTts != null || warmupJob?.isActive == true) return
        warmupJob = scope.launch(Dispatchers.IO) {
            if (!hasSufficientRamForWarmup()) return@launch
            runCatching {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                ttsMutex.withLock {
                    if (voiceRepository.isVoicePackReady()) {
                        ensureSupertonicEngineLocked()
                    }
                }
            }
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT) }
        }
    }

    override fun speak(messageId: String, rawMarkdownText: String) {
        startPlayback(
            messageId = messageId,
            rawText = rawMarkdownText,
            speakerOverride = null,
            speedOverride = null
        )
    }

    override fun speakSample(speakerId: Int?, speedOverride: Float?) {
        val targetSpeakerId = speakerId ?: currentSpeakerId
        val sampleText = if (voiceRepository.isVoicePackReady()) {
            val voiceName = voiceRepository.findVoiceById(targetSpeakerId).displayName.substringBefore(" (")
            "Hi! I'm $voiceName. Locian speaks 100% offline with natural neural speech."
        } else {
            "Device voice preview. Download the Supertonic Neural Voice pack above for offline neural speech."
        }
        startPlayback(
            messageId = SAMPLE_MESSAGE_ID,
            rawText = sampleText,
            speakerOverride = targetSpeakerId,
            speedOverride = speedOverride
        )
    }

    override fun toggleSpeak(messageId: String, rawMarkdownText: String) {
        val current = _state.value
        if (current.activeMessageId == messageId && (current.isSpeaking || current.isPreparing)) {
            stop()
        } else {
            speak(messageId, rawMarkdownText)
        }
    }

    override fun cycleSpeed(): Float {
        val cur = currentSpeed
        val idx = SPEED_STEPS.indexOfFirst { abs(it - cur) < 0.05f }
        val next = if (idx < 0) 1.0f else SPEED_STEPS[(idx + 1) % SPEED_STEPS.size]
        setSpeed(next)
        return next
    }

    override fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.75f, 1.50f)
        currentSpeed = clamped
        _state.update { it.copy(speechSpeed = clamped) }
        scope.launch {
            appPreferences.setSpeechSpeed(clamped)
        }
    }

    override fun stop() {
        playbackEpoch.incrementAndGet()
        interruptActiveAudio()
        playbackJob?.cancel()
        playbackJob = null
        _state.update {
            it.copy(
                activeMessageId = null,
                isPreparing = false,
                isSpeaking = false,
                engineKind = SpeechEngineKind.NONE,
                activeVoiceLabel = "",
                previewText = "",
                errorMessage = null
            )
        }
    }

    override fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    private fun startPlayback(
        messageId: String,
        rawText: String,
        speakerOverride: Int?,
        speedOverride: Float?
    ) {
        val speakablePlain = MessageContentParser.toSpeakableText(rawText)
        if (speakablePlain.isBlank()) {
            _state.update {
                it.copy(errorMessage = "Nothing readable in this response yet.")
            }
            return
        }

        val epoch = playbackEpoch.incrementAndGet()
        val previousJob = playbackJob
        interruptActiveAudio()
        previousJob?.cancel()

        val useSupertonic = voiceRepository.isVoicePackReady()
        val targetSpeakerId = speakerOverride ?: currentSpeakerId
        val targetVoiceLabel = if (useSupertonic) {
            "Supertonic · ${voiceRepository.findVoiceById(targetSpeakerId).displayName.substringBefore(" (")}"
        } else {
            "Device Voice"
        }
        val engineKind = if (useSupertonic) SpeechEngineKind.SUPERTONIC_NEURAL else SpeechEngineKind.SYSTEM_TTS
        val preview = speakablePlain.replace(Regex("\\s+"), " ").trim().take(72)

        _state.value = SpeechPlaybackState(
            activeMessageId = messageId,
            isPreparing = true,
            isSpeaking = false,
            engineKind = engineKind,
            activeVoiceLabel = targetVoiceLabel,
            speechSpeed = speedOverride ?: currentSpeed,
            previewText = preview,
            errorMessage = null
        )

        playbackJob = scope.launch {
            // Wait for any previous C++ generation callback to unwind before locking the engine again.
            previousJob?.let { prev ->
                runCatching { prev.join() }
            }
            if (epoch != playbackEpoch.get() || !isActive) return@launch

            var neuralPlayed = false
            if (useSupertonic) {
                neuralPlayed = try {
                    playWithSupertonic(
                        epoch = epoch,
                        rawMarkdownText = rawText,
                        speakerId = targetSpeakerId,
                        speedOverride = speedOverride
                    )
                    true
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    releaseEngineSafely()
                    voiceRepository.refreshPackStatus()
                    false
                }
            }

            if (!neuralPlayed && epoch == playbackEpoch.get() && isActive) {
                _state.update {
                    if (epoch == playbackEpoch.get()) {
                        it.copy(
                            engineKind = SpeechEngineKind.SYSTEM_TTS,
                            activeVoiceLabel = "Device Voice",
                            isPreparing = true,
                            isSpeaking = false
                        )
                    } else {
                        it
                    }
                }
                playWithSystemTts(
                    epoch = epoch,
                    speakablePlain = speakablePlain,
                    speedOverride = speedOverride
                )
            }

            if (epoch == playbackEpoch.get()) {
                _state.update {
                    if (epoch == playbackEpoch.get()) {
                        it.copy(
                            activeMessageId = null,
                            isPreparing = false,
                            isSpeaking = false,
                            engineKind = SpeechEngineKind.NONE,
                            activeVoiceLabel = "",
                            previewText = ""
                        )
                    } else {
                        it
                    }
                }
            }
        }
    }

    private suspend fun playWithSupertonic(
        epoch: Long,
        rawMarkdownText: String,
        speakerId: Int,
        speedOverride: Float?
    ) = withContext(Dispatchers.IO) {
        val speakable = MessageContentParser.toSpeakableText(rawMarkdownText)
            .replace(Regex("\\b[Ll]ocian\\b"), "Lo-shun")
        val chunks = MessageContentParser.chunkForFastStreaming(
            text = speakable,
            firstChunkMaxChars = 75,
            nextChunkMaxChars = 240
        )
        if (chunks.isEmpty()) return@withContext

        ttsMutex.withLock {
            if (epoch != playbackEpoch.get() || !coroutineContext.isActive) return@withLock
            val startAt = SystemClock.elapsedRealtime()
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
            try {
                val tts = ensureSupertonicEngineLocked()
                val afterLoadAt = SystemClock.elapsedRealtime()
                val sampleRate = tts.sampleRate()

                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val speechAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(speechAttributes)
                    .build()
                audioManager.requestAudioFocus(focusRequest)

                val track = createAudioTrack(sampleRate)
                if (track == null) {
                    audioManager.abandonAudioFocusRequest(focusRequest)
                    throw IllegalStateException("AudioTrack failed to initialize for sample rate $sampleRate")
                }
                activeAudioTrack = track

                val pcmChannel = Channel<FloatArray>(capacity = 24)
                activePcmChannel = pcmChannel

                val loopJob = coroutineContext[Job]
                val consumerJob = launch(Dispatchers.IO) {
                    runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
                    var hasStartedPlaying = false
                    var playStartAt = 0L
                    var realSpeechFrames = 0L
                    try {
                        for (pcmChunk in pcmChannel) {
                            if (epoch != playbackEpoch.get() || !isActive) break
                            if (pcmChunk.isEmpty()) continue
                            if (!hasStartedPlaying) {
                                hasStartedPlaying = true
                                playStartAt = SystemClock.elapsedRealtime()
                                Log.i(
                                    "LocianTTS",
                                    "[supertonic] first audio in ${playStartAt - startAt}ms (engineLoad=${afterLoadAt - startAt}ms)"
                                )
                                track.play()
                                _state.update { current ->
                                    if (epoch == playbackEpoch.get()) {
                                        current.copy(isPreparing = false, isSpeaking = true)
                                    } else {
                                        current
                                    }
                                }
                            }

                            var offset = 0
                            while (offset < pcmChunk.size) {
                                if (epoch != playbackEpoch.get() || !isActive) break
                                val written = track.write(
                                    pcmChunk,
                                    offset,
                                    pcmChunk.size - offset,
                                    AudioTrack.WRITE_BLOCKING
                                )
                                if (written <= 0) break
                                offset += written
                                realSpeechFrames += written.toLong()
                            }
                        }

                        // Keep track in PLAYSTATE_PLAYING while draining! Calling track.stop()
                        // resets AudioTrack.playbackHeadPosition to 0 on Android, cutting off buffered tail audio.
                        if (hasStartedPlaying && epoch == playbackEpoch.get() && isActive) {
                            val totalSpeechMs = (realSpeechFrames * 1000L) / sampleRate
                            val headBeforeDrain = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                            val tailSilence = FloatArray(sampleRate) // 1.0s silence pad covers speaker & BT HAL latency
                            var padOffset = 0
                            while (padOffset < tailSilence.size && epoch == playbackEpoch.get() && isActive) {
                                val written = track.write(
                                    tailSilence,
                                    padOffset,
                                    tailSilence.size - padOffset,
                                    AudioTrack.WRITE_BLOCKING
                                )
                                if (written <= 0) break
                                padOffset += written
                            }

                            val drainTargetHeadFrames = realSpeechFrames + (sampleRate / 2)
                            val drainTargetDacFrames = realSpeechFrames + (sampleRate / 10)
                            val timestamp = AudioTimestamp()
                            var waitedMs = 0L
                            var lastHead = -1L
                            var lastDac = -1L
                            var stalledPolls = 0
                            while (epoch == playbackEpoch.get() && isActive && waitedMs < 4500L) {
                                val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                                val hasTs = track.getTimestamp(timestamp)
                                val dacPos = if (hasTs && timestamp.framePosition > 0L) timestamp.framePosition else -1L
                                if (dacPos >= drainTargetDacFrames || (dacPos <= 0L && head >= drainTargetHeadFrames)) {
                                    break
                                }

                                val elapsedSincePlay = SystemClock.elapsedRealtime() - playStartAt
                                if (head == lastHead && dacPos == lastDac) {
                                    stalledPolls++
                                    if (head == 0L && dacPos <= 0L && elapsedSincePlay >= totalSpeechMs + 500L) {
                                        break
                                    }
                                    if ((head > 0L || dacPos > 0L) && waitedMs >= 400L && stalledPolls >= 30) {
                                        break
                                    }
                                } else {
                                    lastHead = head
                                    lastDac = dacPos
                                    stalledPolls = 0
                                }
                                delay(30L)
                                waitedMs += 30L
                            }

                            val finalHead = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                            val finalElapsed = SystemClock.elapsedRealtime() - playStartAt
                            Log.i(
                                "LocianTTS",
                                "[supertonic] drained head=$headBeforeDrain->$finalHead/$realSpeechFrames elapsed=${finalElapsed}ms/speech=${totalSpeechMs}ms wait=${waitedMs}ms"
                            )
                            runCatching { track.stop() }
                        }
                    } finally {
                        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT) }
                    }
                }

                try {
                    for ((chunkIdx, chunk) in chunks.withIndex()) {
                        if (epoch != playbackEpoch.get() || loopJob?.isActive == false) break
                        val effectiveSpeed = (speedOverride ?: currentSpeed).coerceIn(0.75f, 1.50f)
                        val chunkStart = SystemClock.elapsedRealtime()

                        val callback = SupertonicAudioCallback { samples ->
                            if (epoch != playbackEpoch.get() || loopJob?.isActive == false) {
                                return@SupertonicAudioCallback 0
                            }
                            if (samples.isEmpty()) {
                                return@SupertonicAudioCallback 1
                            }
                            val copy = samples.copyOf()
                            val sentImmediate = pcmChannel.trySend(copy)
                            if (sentImmediate.isSuccess) {
                                return@SupertonicAudioCallback 1
                            }
                            if (sentImmediate.isClosed) {
                                return@SupertonicAudioCallback 0
                            }
                            val queued = runCatching {
                                runBlocking {
                                    if (epoch != playbackEpoch.get()) {
                                        false
                                    } else {
                                        pcmChannel.send(copy)
                                        true
                                    }
                                }
                            }.getOrDefault(false)
                            if (queued) 1 else 0
                        }

                        val genConfig = GenerationConfig(
                            silenceScale = 0.2f,
                            speed = effectiveSpeed,
                            sid = speakerId,
                            numSteps = 4,
                            extra = mapOf("lang" to "en")
                        )
                        tts.generateWithConfigAndCallback(
                            text = chunk,
                            config = genConfig,
                            callback = callback
                        )
                        Log.i(
                            "LocianTTS",
                            "[supertonic] chunk[$chunkIdx] (${chunk.length} chars) in ${SystemClock.elapsedRealtime() - chunkStart}ms"
                        )
                    }

                    pcmChannel.close()
                    consumerJob.join()
                } finally {
                    pcmChannel.close()
                    if (activePcmChannel === pcmChannel) {
                        activePcmChannel = null
                    }
                    val interrupted = epoch != playbackEpoch.get() || loopJob?.isActive == false
                    if (interrupted) {
                        consumerJob.cancel()
                    }
                    runCatching { consumerJob.join() }
                    activeAudioTrack = null
                    runCatching {
                        if (interrupted && track.playState != AudioTrack.PLAYSTATE_STOPPED) {
                            track.pause()
                            track.flush()
                        }
                        track.release()
                    }
                    audioManager.abandonAudioFocusRequest(focusRequest)
                }
            } finally {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT) }
            }
        }
    }

    private fun ensureSupertonicEngineLocked(): OfflineTts {
        supertonicTts?.let { return it }

        val t0 = SystemClock.elapsedRealtime()
        val modelDir = voiceRepository.getVoicePackDirectory()
        val config = getOfflineTtsConfig(
            modelDir = modelDir.absolutePath,
            isSupertonic = true,
            durationPredictor = SupertonicVoiceRepositoryImpl.SUPERTONIC_DURATION_PREDICTOR,
            textEncoder = SupertonicVoiceRepositoryImpl.SUPERTONIC_TEXT_ENCODER,
            vectorEstimator = SupertonicVoiceRepositoryImpl.SUPERTONIC_VECTOR_ESTIMATOR,
            supertonicVocoder = SupertonicVoiceRepositoryImpl.SUPERTONIC_VOCODER,
            ttsJson = SupertonicVoiceRepositoryImpl.SUPERTONIC_TTS_JSON,
            unicodeIndexer = SupertonicVoiceRepositoryImpl.SUPERTONIC_UNICODE_INDEXER,
            voiceStyle = SupertonicVoiceRepositoryImpl.SUPERTONIC_VOICE_STYLE,
            numThreads = 3
        )
        val tts = OfflineTts(assetManager = null, config = config)
        Log.i("LocianTTS", "Loaded supertonic in ${SystemClock.elapsedRealtime() - t0}ms")
        supertonicTts = tts
        return tts
    }

    private fun hasSufficientRamForWarmup(): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return !info.lowMemory && info.availMem >= 1_500_000_000L
    }

    private fun releaseEngineSafely() {
        scope.launch(Dispatchers.IO) {
            ttsMutex.withLock {
                runCatching { supertonicTts?.free() }
                supertonicTts = null
            }
        }
    }

    private suspend fun playWithSystemTts(
        epoch: Long,
        speakablePlain: String,
        speedOverride: Float?
    ) {
        val ready = ensureSystemTtsInitialized()
        if (!ready || epoch != playbackEpoch.get() || !coroutineContext.isActive) {
            if (epoch == playbackEpoch.get()) {
                _state.update {
                    it.copy(errorMessage = "Text-to-speech engine is unavailable on this device.")
                }
            }
            return
        }

        val engine = systemTts ?: return
        val voice = selectOfflineVoice(engine)
        if (voice == null) {
            _state.update {
                it.copy(errorMessage = "No compatible offline voice is available. Install Supertonic or an offline device voice.")
            }
            return
        }
        val chunks = MessageContentParser.splitTextForSpeech(speakablePlain, maxChunkLength = 2500)
        if (chunks.isEmpty()) return

        val completion = CompletableDeferred<Unit>()
        activeSystemUtteranceDeferred = completion
        val lastUtteranceId = "locian_${epoch}_${chunks.lastIndex}"

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (epoch != playbackEpoch.get()) return
                _state.update { current ->
                    if (epoch == playbackEpoch.get()) {
                        current.copy(isPreparing = false, isSpeaking = true)
                    } else {
                        current
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                if (epoch == playbackEpoch.get() && utteranceId == lastUtteranceId) {
                    completion.complete(Unit)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (epoch == playbackEpoch.get()) {
                    _state.update { it.copy(errorMessage = "Device speech synthesis failed.") }
                    completion.complete(Unit)
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (epoch == playbackEpoch.get()) {
                    _state.update { it.copy(errorMessage = "Device speech synthesis failed.") }
                    completion.complete(Unit)
                }
            }
        })

        engine.setSpeechRate((speedOverride ?: currentSpeed).coerceIn(0.75f, 1.50f))
        chunks.forEachIndexed { index, chunk ->
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val queued = runCatching {
                engine.voice?.let { it.name == voice.name && it.isAvailableOffline() } == true &&
                    engine.speak(chunk, mode, null, "locian_${epoch}_$index") == TextToSpeech.SUCCESS
            }.getOrDefault(false)
            if (!queued) {
                // If even the last chunk fails, no onDone callback will arrive for it.
                runCatching { engine.stop() }
                if (epoch == playbackEpoch.get()) {
                    _state.update { it.copy(errorMessage = "Offline device speech could not continue.") }
                }
                if (activeSystemUtteranceDeferred === completion) activeSystemUtteranceDeferred = null
                return
            }
        }

        try {
            completion.await()
        } finally {
            if (activeSystemUtteranceDeferred === completion) {
                activeSystemUtteranceDeferred = null
            }
        }
    }

    private suspend fun ensureSystemTtsInitialized(): Boolean {
        if (systemTts != null && systemTtsInitDeferred?.isCompleted == true) {
            return runCatching { systemTtsInitDeferred?.await() ?: false }.getOrDefault(false)
        }

        val deferred = systemTtsInitDeferred ?: CompletableDeferred<Boolean>().also { created ->
            systemTtsInitDeferred = created
            systemTts = TextToSpeech(context) { status ->
                val ok = status == TextToSpeech.SUCCESS
                if (!ok) {
                    systemTts = null
                    systemTtsInitDeferred = null
                }
                created.complete(ok)
            }
        }
        return runCatching { deferred.await() }.getOrDefault(false)
    }

    private fun Voice.isAvailableOffline(): Boolean =
        !isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()

    private fun selectOfflineVoice(engine: TextToSpeech): Voice? = runCatching {
        val voices = engine.voices.orEmpty()
        val selected = chooseOfflineVoice(
            voices, Locale.getDefault(), { it.locale }, { it.isAvailableOffline() }
        ) { voice ->
            engine.setVoice(voice) == TextToSpeech.SUCCESS &&
                engine.voice?.let { it.name == voice.name && it.isAvailableOffline() } == true
        } ?: return@runCatching null
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        selected
    }.getOrNull()

    private fun interruptActiveAudio() {
        activePcmChannel?.close()
        activeAudioTrack?.let { track ->
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                }
            }
        }
        runCatching { systemTts?.stop() }
        activeSystemUtteranceDeferred?.complete(Unit)
    }

    private fun createAudioTrack(sampleRate: Int): AudioTrack? {
        val minBufBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(sampleRate * 4 / 10)
        // 1-second internal hardware mix buffer keeps synthesis >5x ahead of playback while bounding drain tail
        val bufferBytes = maxOf(minBufBytes * 2, sampleRate * 4)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        return if (track.state == AudioTrack.STATE_INITIALIZED) {
            track
        } else {
            runCatching { track.release() }
            null
        }
    }

    /**
     * Explicit concrete Function1 implementation (not an invokedynamic Kotlin 2.0 lambda)
     * so sherpa-onnx's JNI GetMethodID("invoke", "([F)Ljava/lang/Integer;") finds the exact method.
     */
    private class SupertonicAudioCallback(
        private val onSamples: (FloatArray) -> Int
    ) : (FloatArray) -> Int {
        override fun invoke(samples: FloatArray): Int = onSamples(samples)
    }
}

internal fun <T> chooseOfflineVoice(
    voices: Collection<T>,
    preferred: Locale,
    locale: (T) -> Locale,
    availableOffline: (T) -> Boolean,
    activate: (T) -> Boolean
): T? = voices.asSequence()
    .filter(availableOffline)
    .filter { locale(it).language == preferred.language || locale(it).language == Locale.ENGLISH.language }
    .sortedBy {
        when {
            locale(it) == preferred -> 0
            locale(it).language == preferred.language -> 1
            locale(it) == Locale.US -> 2
            else -> 3
        }
    }
    .firstOrNull(activate)

# Changelog

All notable changes to Locian will be documented in this file.

Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)
Versioning: [Semantic Versioning](https://semver.org/)

---

## [Unreleased]

### Planned
- Vulkan GPU compute backend for GPU-accelerated inference
- Multi-modal GGUF support (LLaVA vision architecture)
- Background inference Android Service (keep model hot between sessions)
- Voice input via Whisper.cpp integration

---

## [1.2.0] — 2026-12-08

> Offline neural voice read-aloud, on-device model benchmarking, and download notification fixes.

### Added
- **Offline Neural Read-Aloud (Supertonic TTS)**: Added 100% on-device 44.1 kHz neural text-to-speech powered by `sherpa-onnx` (`2.0.3`, Apache 2.0) and `sherpa-onnx-supertonic-tts-int8` (MIT) with 10 selectable voices (`Aria (F1)`–`Oliver (M5)`), low-latency chunked streaming (`chunkForFastStreaming`), and automatic Android `TextToSpeech` fallback
- **Chat Listen Controls & Voice Settings**: Added an inline **Listen / Stop** button on assistant responses, **Auto-Read AI Responses** toggle, speech speed control (`0.75x`–`1.50x`), one-tap voice pack installer (`80.8 MB` with SHA-256 verification and `tar.bz2` extraction), and **Test Selected Voice** preview in Settings
- **On-Device Model Benchmarks**: Added side-by-side comparison of generation speed and first-token latency for two installed models (`BenchmarkScreen`)
- **Website Legal & SEO Pages**: Added `privacy.html`, `terms.html`, `robots.txt`, `sitemap.xml`, and updated landing/guide pages under `docs/`

### Fixed
- **Download Notifications & Cancellation**: Requested runtime `POST_NOTIFICATIONS` permission on Android 13+, stabilized foreground download notification progress updates, and ensured HTTP calls and temp files cancel cleanly in `ModelDownloader` and `ModelDownloadService`
- **TTS Playback Tail Completion**: Fixed `AudioTrack` (`MODE_STREAM`) draining before `stop()` using `AudioTimestamp` + `playbackHeadPosition` with silent tail padding so ending words are never clipped

### Changed
- **Permissive TTS Dependencies & R8 Rules**: Added `sherpa-onnx` (`2.0.3`, Apache 2.0) and Apache Commons Compress (`1.27.1`, Apache 2.0) to `LICENSE-DEPENDENCIES.md` alongside keep rules in `app/proguard-rules.pro` for native JNI voice callbacks

---

## [1.1.0] — 2026-12-05

> Major inference speed, memory intelligence, and accuracy release.

### Added
- **O(1) Multi-Turn KV Cache Reuse**: Incremental prompt delta decoding + system prefix prewarming on model load to eliminate quadratic multi-turn re-prefill latency
- **Dynamic ARM CPU Feature Backends**: Enabled `GGML_BACKEND_DL` and `GGML_CPU_ALL_VARIANTS` with hardware runtime dispatch (`dotprod`, `fp16`, `i8mm`, baseline)
- **Short / Balanced / Long Response Modes**: Quick selector pills in chat input bar tuning max output tokens, thinking budget, and retrieved memory budget, plus greeting fast-path
- **Context-Aware Memory Database (Room v2 + FTS4)**: Added `context_memories`, SQLite FTS4 virtual message search, rolling conversation summaries, WAL mode, and composite query indices

### Fixed
- **Hallucination & Grounding Fixes**:
  - Eliminated duplicate BOS token insertion when Jinja chat templates already emit `bos_token`
  - Fixed forced `</think>` thinking-budget closure to tokenize with `parse_special = true`, wait for UTF-8/sentence boundaries, and honor model-specific thinking tags (`<think>`, `<thought>`, `<|channel>thought`)
  - Added model-specific `additional_stops` and turn-delimiter stop guards, vocab `suppress_tokens` logit bias, and SWA partial-KV trim safety
  - Removed stacked frequency/presence repetition penalties, kept Value KV cache in `F16` (`>= 4096` ctx), and tuned anti-hallucination sampling defaults (`temperature = 0.55`, `minP = 0.08`, `repeatPenalty = 1.05`, `top_k = 40`)
  - Prevented user questions from being saved as `TOPIC` memories, tightened cross-conversation memory/FTS overlap thresholds, and grounded system & memory prompts
- **Chat Auto-Scroll**: Fixed `LazyColumn` scroll-to-bottom anchor so reading the top of a streaming reply isn't overridden while generating

---

## [1.0.0] — 2026-11-28

> Initial open source release.

### Added
- 100% offline on-device LLM inference via llama.cpp NDK JNI bridge
- Dynamic CPU feature dispatcher:
  - ARMv8.4 with Dot-Product + Int8 MatMul (i8mm) — highest performance
  - ARMv8.4 with Dot-Product + FP16
  - ARMv8.2 with Dot-Product
  - ARMv8.2 with FP16
  - ARMv8 baseline
  - Universal fallback + x86_64 emulator support
- Adaptive RAM profiling — auto-adjusts context window, KV cache, and thread count
- Streaming chat UI with real-time token output
- Live telemetry pill (tok/s, TTFT ms, total tokens)
- Curated model catalog: Qwen 2.5, Llama 3.2, SmolLM2, Gemma 2, Gemma 4
- Resumable downloads with HTTP Range + SHA-256 integrity verification
- Custom GGUF file importer (internal storage + SD card)
- Persistent chat history via Room (SQLite)
- Multi-conversation management: create, rename, delete
- Inference settings: temperature, Top-P, Min-P, context size, threads, mmap, system prompt
- Material 3 dark/light theming with dynamic colors
- Markdown code block rendering with syntax highlighting (Markwon)
- One-tap code copying from chat bubbles
- Thinking / reasoning disclosure card for chain-of-thought models
- Infinite reasoning loop prevention (token budget enforcement)

### Architecture
- Multi-module Clean Architecture (12 Gradle modules)
- Hilt dependency injection throughout
- Jetpack Compose UI with state hoisting
- Kotlin Coroutines + Flow for streaming inference
- Apache 2.0 (Kotlin) + MIT (native C++) dual open-source license

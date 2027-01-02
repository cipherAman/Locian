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

import io.locian.core.model.ModelInfo

object ModelCatalog {

    val curatedModels = listOf(

        // ── Ultra-compact  (<500 MB, 2 GB RAM) ─────────────────────────────────

        ModelInfo(
            id = "smollm2-135m",
            name = "SmolLM2 135M Instruct",
            description = "101 MB on-device model by HuggingFace. Fastest cold-start and lowest memory footprint in the catalog. Suited for simple Q&A and autocomplete on heavily constrained devices.",
            repoId = "bartowski/SmolLM2-135M-Instruct-GGUF",
            filename = "SmolLM2-135M-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF/resolve/09816acd5d99df7be770d85ea30822623dab342c/SmolLM2-135M-Instruct-Q4_K_M.gguf",
            sizeBytes = 105454432L,
            sha256 = "2e8040ceae7815abe0dcb3540b9995eaa1fa0d2ca9e797d0a635ae4433c68c2d",
            quantization = "Q4_K_M",
            parameterCount = "135M",
            minRamGb = 2
        ),

        ModelInfo(
            id = "smollm2-360m",
            name = "SmolLM2 360M Instruct",
            description = "258 MB model from HuggingFace. Better instruction-following than the 135M variant with minimal memory overhead. Good entry-level option for 2 GB devices.",
            repoId = "bartowski/SmolLM2-360M-Instruct-GGUF",
            filename = "SmolLM2-360M-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/SmolLM2-360M-Instruct-GGUF/resolve/7be6f65f1db715fe5dc5a4634c0d459b4eed42ec/SmolLM2-360M-Instruct-Q4_K_M.gguf",
            sizeBytes = 270590880L,
            sha256 = "2fa3f013dcdd7b99f9b237717fa0b12d75bbb89984cc1274be1471a465bac9c2",
            quantization = "Q4_K_M",
            parameterCount = "360M",
            minRamGb = 2
        ),

        ModelInfo(
            id = "qwen3.5-0.8b",
            name = "Qwen3.5 0.8B Instruct",
            description = "508 MB model from Alibaba's 2026 Qwen3.5 generation. Next-gen hybrid architecture with state-of-the-art efficiency, low memory footprint, and enhanced multilingual reasoning for 2 GB devices.",
            repoId = "unsloth/Qwen3.5-0.8B-GGUF",
            filename = "Qwen3.5-0.8B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/6ab461498e2023f6e3c1baea90a8f0fe38ab64d0/Qwen3.5-0.8B-Q4_K_M.gguf",
            sizeBytes = 532517120L,
            sha256 = "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
            quantization = "Q4_K_M",
            parameterCount = "0.8B",
            minRamGb = 2
        ),

        ModelInfo(
            id = "qwen3-0.6b",
            name = "Qwen3 0.6B Instruct",
            description = "462 MB model from Alibaba's Qwen3 generation. Supports hybrid thinking/non-thinking mode. Best reasoning quality in the sub-500 MB class with multilingual capability.",
            repoId = "bartowski/Qwen_Qwen3-0.6B-GGUF",
            filename = "Qwen_Qwen3-0.6B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen_Qwen3-0.6B-GGUF/resolve/60b85c0e3d8fe0f6474f406922a26d12aca4550d/Qwen_Qwen3-0.6B-Q4_K_M.gguf",
            sizeBytes = 484220320L,
            sha256 = "9acfc1e001311f34b4252001b626f2e466d592a42065f66571bff3790d4e1b14",
            quantization = "Q4_K_M",
            parameterCount = "0.6B",
            minRamGb = 2
        ),

        ModelInfo(
            id = "qwen2.5-0.5b",
            name = "Qwen 2.5 0.5B Instruct",
            description = "469 MB model from Alibaba. Strong benchmark scores for its size. Multilingual support with good instruction adherence. Fallback choice for 2 GB devices.",
            repoId = "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            filename = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            sizeBytes = 491400032L,
            sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
            quantization = "Q4_K_M",
            parameterCount = "0.5B",
            minRamGb = 2
        ),

        // ── Compact  (1–1.2B, 3 GB RAM) ─────────────────────────────────────────

        ModelInfo(
            id = "gemma-3-1b",
            name = "Gemma 3 1B IT",
            description = "769 MB instruction-tuned model from Google DeepMind's 2026 Gemma 3 family. Compact, highly capable on-device model with industry-leading safety and instruction adherence.",
            repoId = "ggml-org/gemma-3-1b-it-GGUF",
            filename = "gemma-3-1b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/ggml-org/gemma-3-1b-it-GGUF/resolve/f9c28bcd85737ffc5aef028638d3341d49869c27/gemma-3-1b-it-Q4_K_M.gguf",
            sizeBytes = 806058240L,
            sha256 = "8ccc5cd1f1b3602548715ae25a66ed73fd5dc68a210412eea643eb20eb75a135",
            quantization = "Q4_K_M",
            parameterCount = "1.0B",
            minRamGb = 3
        ),

        ModelInfo(
            id = "llama-3.2-1b",
            name = "Llama 3.2 1B Instruct",
            description = "770 MB model from Meta. Well-balanced instruction model with consistent dialogue quality. Runs on 3 GB devices across reasoning and chat tasks.",
            repoId = "bartowski/Llama-3.2-1B-Instruct-GGUF",
            filename = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/067b946cf014b7c697f3654f621d577a3e3afd1c/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sizeBytes = 807694464L,
            sha256 = "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83",
            quantization = "Q4_K_M",
            parameterCount = "1.2B",
            minRamGb = 3
        ),

        // ── Mid-range  (1.5–2B, 4 GB RAM) ───────────────────────────────────────
        // High-efficiency mobile architectures & latest 2026 releases

        ModelInfo(
            id = "qwen3.5-2b",
            name = "Qwen3.5 2B Instruct",
            description = "1.19 GB model from Alibaba's 2026 Qwen3.5 generation. Powerful reasoning, logic, and coding capabilities in a lite mobile package. Excellent performance-per-watt on 4 GB devices.",
            repoId = "unsloth/Qwen3.5-2B-GGUF",
            filename = "Qwen3.5-2B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/f6d5376be1edb4d416d56da11e5397a961aca8ae/Qwen3.5-2B-Q4_K_M.gguf",
            sizeBytes = 1280835840L,
            sha256 = "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223",
            quantization = "Q4_K_M",
            parameterCount = "2.0B",
            minRamGb = 4
        ),

        ModelInfo(
            id = "lfm3-1.7b",
            name = "LFM3 1.7B Instruct",
            description = "1.02 GB Liquid Foundation Model from Liquid AI. Combines neural state-space and transformer dynamics for ultra-low latency and minimal memory bandwidth on mobile devices.",
            repoId = "LiquidAI/LFM3-1.7B-GGUF",
            filename = "LFM3-1.7B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/LiquidAI/LFM3-1.7B-GGUF/resolve/cd0c74c575b5c416f3011b5b4c298077f26ca8c2/LFM3-1.7B-Q4_K_M.gguf",
            sizeBytes = 1099627808L,
            sha256 = "3793e1e6e2266919d6e015287221b41100175a98eddaba92e111aed3b05c93c4",
            quantization = "Q4_K_M",
            parameterCount = "1.7B",
            minRamGb = 4
        ),

        ModelInfo(
            id = "bonsai-8b",
            name = "Bonsai 8B (1-Bit)",
            description = "1.08 GB extreme-efficiency model by Prism ML. Uses 1-bit / ternary weight compression to deliver 8B-scale reasoning and knowledge on standard 4 GB mobile hardware.",
            repoId = "prism-ml/Bonsai-8B-gguf",
            filename = "Bonsai-8B.gguf",
            downloadUrl = "https://huggingface.co/prism-ml/Bonsai-8B-gguf/resolve/48516770dd04643643e9f9019a2a349cf26c5dbd/Bonsai-8B.gguf",
            sizeBytes = 1158654496L,
            sha256 = "284a335aa3fb2ced3b1b01fcb40b08aa783e3b70832767f0dd2e3fdfa134bd54",
            quantization = "1-Bit Ternary",
            parameterCount = "8.0B",
            minRamGb = 4
        ),

        ModelInfo(
            id = "bonsai-2-4b",
            name = "Bonsai 2 Ternary 4B",
            description = "1.13 GB ternary-quantized model from Prism ML based on Qwen 3.5. Combines hybrid attention with extreme weight efficiency for mobile edge devices.",
            repoId = "prism-ml/Ternary-Bonsai-2-4B-gguf",
            filename = "Ternary-Bonsai-2-4B-Q2_0.gguf",
            downloadUrl = "https://huggingface.co/prism-ml/Ternary-Bonsai-2-4B-gguf/resolve/50ebba61be85e5be07e8083db468ace0fc1bac43/Ternary-Bonsai-2-4B-Q2_0.gguf",
            sizeBytes = 1212103520L,
            sha256 = "64a5183b44921bdb5ac4a6f5f92007821d6ebe5c66997d3c147fd214ab9433d4",
            quantization = "Q2_0 Ternary",
            parameterCount = "4.0B",
            minRamGb = 4
        ),

        ModelInfo(
            id = "smollm2-1.7b",
            name = "SmolLM2 1.7B Instruct",
            description = "1007 MB model from HuggingFace, trained on curated synthetic datasets. Competitive reasoning quality for its size with low inference latency on mid-range devices.",
            repoId = "HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF",
            filename = "smollm2-1.7b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF/resolve/2d4a76a30b4af41ecd395c35725ac11688d4cfe4/smollm2-1.7b-instruct-q4_k_m.gguf",
            sizeBytes = 1055609536L,
            sha256 = "decd2598bc2c8ed08c19adc3c8fdd461ee19ed5708679d1c54ef54a5a30d4f33",
            quantization = "Q4_K_M",
            parameterCount = "1.7B",
            minRamGb = 4
        ),

        ModelInfo(
            id = "qwen3-1.7b",
            name = "Qwen3 1.7B Instruct",
            description = "1.19 GB model from Alibaba's Qwen3 generation. Improved reasoning and instruction-following over Qwen2.5 at the same size class. Good all-round choice for 4 GB devices.",
            repoId = "bartowski/Qwen_Qwen3-1.7B-GGUF",
            filename = "Qwen_Qwen3-1.7B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen_Qwen3-1.7B-GGUF/resolve/dcb19155b962dbb6389f4691a982043a8e651022/Qwen_Qwen3-1.7B-Q4_K_M.gguf",
            sizeBytes = 1282439584L,
            sha256 = "72c5c3cb38fa32d5256e2fe30d03e7a64c6c79e668ad84057e3bd66e250b24fb",
            quantization = "Q4_K_M",
            parameterCount = "1.7B",
            minRamGb = 4
        ),

        ModelInfo(
            id = "qwen2.5-1.5b",
            name = "Qwen 2.5 1.5B Instruct",
            description = "1.04 GB multilingual general assistant. Top-scoring 1.5B model across math, coding, and instruction benchmarks. Strong choice for everyday tasks on 4 GB devices.",
            repoId = "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            filename = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            sizeBytes = 1117320736L,
            sha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
            quantization = "Q4_K_M",
            parameterCount = "1.5B",
            minRamGb = 4
        ),

        ModelInfo(
            id = "qwen2.5-coder-1.5b",
            name = "Qwen 2.5 Coder 1.5B Instruct",
            description = "1.04 GB coding-specialist from Alibaba. Trained on code-heavy datasets for Python, Kotlin, shell, and SQL. Best-in-class code quality at the 1.5B scale.",
            repoId = "Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF",
            filename = "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/f86cb2c1fa58255f8052cc32aeede1b7482d4361/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            sizeBytes = 1117320768L,
            sha256 = "cc324af070c2ecbfd324a30884d2f951a7ff756aba85cb811a6ec436933bb046",
            quantization = "Q4_K_M",
            parameterCount = "1.5B",
            minRamGb = 4
        ),

        ModelInfo(
            id = "deepseek-r1-distill-qwen-1.5b",
            name = "DeepSeek R1 Distill 1.5B",
            description = "1.04 GB reasoning model distilled from DeepSeek R1. Uses chain-of-thought (<think>) style inference for math, logic, and step-by-step problem solving on 4 GB devices.",
            repoId = "unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
            filename = "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/3cb4d15544a2a5e07439592b9a0965b6445fbd34/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            sizeBytes = 1117321312L,
            sha256 = "f3bdf9cf31dee4b57ae4e455a1cb0d01b5c2c1b50d72d3112141c195506c2840",
            quantization = "Q4_K_M",
            parameterCount = "1.5B",
            minRamGb = 4
        ),

        ModelInfo(
            id = "gemma-2-2b",
            name = "Gemma 2 2B IT",
            description = "1.59 GB model from Google DeepMind. Uses sliding-window grouped-query attention for high throughput at low memory. Strong instruction adherence and multilingual capability.",
            repoId = "bartowski/gemma-2-2b-it-GGUF",
            filename = "gemma-2-2b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/gemma-2-2b-it-GGUF/resolve/855f67caed130e1befc571b52bd181be2e858883/gemma-2-2b-it-Q4_K_M.gguf",
            sizeBytes = 1708582752L,
            sha256 = "e0aee85060f168f0f2d8473d7ea41ce2f3230c1bc1374847505ea599288a7787",
            quantization = "Q4_K_M",
            parameterCount = "2.6B",
            minRamGb = 4
        ),

        // ── Upper-mid  (3B+, 6 GB RAM) ───────────────────────────────────────────
        // Latest 2025/2026 releases shown first

        ModelInfo(
            id = "gemma-3-4b",
            name = "Gemma 3 4B IT",
            description = "2.32 GB instruction-tuned model from Google DeepMind's 2026 Gemma 3 generation. Delivers near-7B benchmark performance with high reasoning density on 6 GB devices.",
            repoId = "ggml-org/gemma-3-4b-it-GGUF",
            filename = "gemma-3-4b-it-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/ggml-org/gemma-3-4b-it-GGUF/resolve/d0976223747697cb51e056d85c532013931fe52e/gemma-3-4b-it-Q4_K_M.gguf",
            sizeBytes = 2489757856L,
            sha256 = "882e8d2db44dc554fb0ea5077cb7e4bc49e7342a1f0da57901c0802ea21a0863",
            quantization = "Q4_K_M",
            parameterCount = "4.0B",
            minRamGb = 6
        ),

        ModelInfo(
            id = "smollm3-3b",
            name = "SmolLM3 3B Instruct",
            description = "1.78 GB model by HuggingFace — the latest generation of the SmolLM series. Trained with long-context alignment and improved reasoning. Best-in-class quality for a 3B model at this file size.",
            repoId = "bartowski/HuggingFaceTB_SmolLM3-3B-GGUF",
            filename = "HuggingFaceTB_SmolLM3-3B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/HuggingFaceTB_SmolLM3-3B-GGUF/resolve/86b3536ed1ca0dcb4716745642db4e6804bf3d32/HuggingFaceTB_SmolLM3-3B-Q4_K_M.gguf",
            sizeBytes = 1915305792L,
            sha256 = "519732558d5fa7420ab058e1b776dcfe73da78013c2fe59c7ca43c325ef89132",
            quantization = "Q4_K_M",
            parameterCount = "3.0B",
            minRamGb = 6
        ),

        ModelInfo(
            id = "qwen3-4b",
            name = "Qwen3 4B Instruct",
            description = "2.33 GB model from Alibaba's Qwen3 generation. Hybrid thinking/non-thinking mode. Top reasoning accuracy in the 4B class, outperforming many 7B models on benchmarks. Requires 6 GB device RAM.",
            repoId = "bartowski/Qwen_Qwen3-4B-GGUF",
            filename = "Qwen_Qwen3-4B-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Qwen_Qwen3-4B-GGUF/resolve/cb76885dc66d50759b207c5a48c4e78dfa00c638/Qwen_Qwen3-4B-Q4_K_M.gguf",
            sizeBytes = 2497280960L,
            sha256 = "fbe1d5edd4ce802ae3ae7c7e4ab7d09789d697fdac1fc7929f8df4ca3c41bae3",
            quantization = "Q4_K_M",
            parameterCount = "4.0B",
            minRamGb = 6
        ),

        ModelInfo(
            id = "qwen2.5-3b",
            name = "Qwen 2.5 3B Instruct",
            description = "1.96 GB general-purpose model. Highest reasoning accuracy in the 3B class with long-context support and multilingual output. Requires 6 GB device RAM.",
            repoId = "Qwen/Qwen2.5-3B-Instruct-GGUF",
            filename = "qwen2.5-3b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/7dabda4d13d513e3e842b20f0d435c732f172cbe/qwen2.5-3b-instruct-q4_k_m.gguf",
            sizeBytes = 2104932768L,
            sha256 = "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d",
            quantization = "Q4_K_M",
            parameterCount = "3.0B",
            minRamGb = 6
        ),

        ModelInfo(
            id = "qwen2.5-coder-3b",
            name = "Qwen 2.5 Coder 3B Instruct",
            description = "1.96 GB coding model. Handles multi-function code generation, refactoring, and debugging with high accuracy. Requires 6 GB device RAM.",
            repoId = "Qwen/Qwen2.5-Coder-3B-Instruct-GGUF",
            filename = "qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF/resolve/f74adce6aa16316c625447af059dbebe4983757c/qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            sizeBytes = 2104932800L,
            sha256 = "724fb256bec1ff062b2f65e4569e871ad2e95ab2a3989723d1769c54294730b7",
            quantization = "Q4_K_M",
            parameterCount = "3.0B",
            minRamGb = 6
        ),

        ModelInfo(
            id = "llama-3.2-3b",
            name = "Llama 3.2 3B Instruct",
            description = "1.88 GB model from Meta. Best dialogue coherence in the Llama 3 mobile lineup. Recommended for high-quality conversational use on 6 GB devices.",
            repoId = "bartowski/Llama-3.2-3B-Instruct-GGUF",
            filename = "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/5ab33fa94d1d04e903623ae72c95d1696f09f9e8/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            sizeBytes = 2019377696L,
            sha256 = "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff",
            quantization = "Q4_K_M",
            parameterCount = "3.2B",
            minRamGb = 6
        ),

        ModelInfo(
            id = "phi-4-mini",
            name = "Phi-4 Mini Instruct",
            description = "2.32 GB reasoning model from Microsoft. Architecture optimised for STEM, logical deduction, and structured output. Outperforms larger models on reasoning benchmarks. Requires 6 GB device RAM.",
            repoId = "bartowski/microsoft_Phi-4-mini-instruct-GGUF",
            filename = "microsoft_Phi-4-mini-instruct-Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/bartowski/microsoft_Phi-4-mini-instruct-GGUF/resolve/7ff82c2aaa4dde30121698a973765f39be5288c0/microsoft_Phi-4-mini-instruct-Q4_K_M.gguf",
            sizeBytes = 2491874688L,
            sha256 = "01999f17c39cc3074afae5e9c539bc82d45f2dd7faa3917c66cbef76fce8c0c2",
            quantization = "Q4_K_M",
            parameterCount = "3.8B",
            minRamGb = 6
        ),

        ModelInfo(
            id = "gemma-4-e2b",
            name = "Gemma 4 E2B IT",
            description = "3.19 GB model from Google DeepMind. Efficient 2B-equivalent architecture with next-gen attention design. High reasoning density for its size. Requires 6 GB device RAM.",
            repoId = "prithivMLmods/gemma-4-E2B-it-GGUF",
            filename = "gemma-4-E2B-it.Q4_K_M.gguf",
            downloadUrl = "https://huggingface.co/prithivMLmods/gemma-4-E2B-it-GGUF/resolve/a30db4f936a86a5147ba1e1cf84af8a80fc56aae/gemma-4-E2B-it.Q4_K_M.gguf",
            sizeBytes = 3427879136L,
            sha256 = "8cc0b5fa4b71f0b93b691da2516253c630a6c09527b04b53a7620d28bd002a42",
            quantization = "Q4_K_M",
            parameterCount = "E2B",
            minRamGb = 6
        )
    )
}

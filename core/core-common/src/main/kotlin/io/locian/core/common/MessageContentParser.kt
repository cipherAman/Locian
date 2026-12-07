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

package io.locian.core.common

/**
 * Represents parsed content of a chat message that may contain
 * internal reasoning/thought blocks (<think>...</think> or <thought>...</thought>).
 */
data class ParsedMessage(
    val thinking: String? = null,
    val response: String = "",
    val isStillThinking: Boolean = false
)

object MessageContentParser {

    private data class TagPair(val open: String, val close: String)

    private val THINK_TAG_PAIRS = listOf(
        TagPair("<think>", "</think>"),
        TagPair("<thought>", "</thought>"),
        TagPair("<|channel>thought", "<channel|>")
    )

    /**
     * Parses message content into reasoning thinking block and clean response text.
     * Handles standard `<think>...</think>`, `<thought>...</thought>`, Gemma `<|channel>thought...<channel|>`,
     * prefilled opening tags (only closing tag emitted), and unclosed streaming reasoning blocks.
     */
    fun parse(content: String, isStreaming: Boolean = false): ParsedMessage {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            return ParsedMessage(thinking = null, response = "", isStillThinking = isStreaming)
        }

        for (pair in THINK_TAG_PAIRS) {
            val openIdx = content.indexOf(pair.open)
            val closeIdx = content.indexOf(pair.close)

            if (openIdx >= 0) {
                val thinkStart = openIdx + pair.open.length
                return if (closeIdx > openIdx) {
                    val thinking = content.substring(thinkStart, closeIdx).trim()
                    val response = content.substring(closeIdx + pair.close.length).trimStart()
                    ParsedMessage(
                        thinking = thinking.ifEmpty { null },
                        response = response,
                        isStillThinking = false
                    )
                } else {
                    val thinking = content.substring(thinkStart).trimStart()
                    ParsedMessage(
                        thinking = thinking,
                        response = if (!isStreaming && thinking.isNotBlank()) thinking else "",
                        isStillThinking = isStreaming
                    )
                }
            }

            if (closeIdx >= 0) {
                val thinking = content.substring(0, closeIdx).trim()
                val response = content.substring(closeIdx + pair.close.length).trimStart()
                return ParsedMessage(
                    thinking = thinking.ifEmpty { null },
                    response = response,
                    isStillThinking = false
                )
            }
        }

        return ParsedMessage(
            thinking = null,
            response = content,
            isStillThinking = false
        )
    }

    /**
     * Extracts clean visible response text with internal reasoning blocks removed.
     * Used when hydrating LLM conversation history or indexing messages for context retrieval.
     */
    fun stripThinkingBlocks(content: String): String {
        if (content.isBlank()) return ""
        val parsed = parse(content, isStreaming = false)
        if (parsed.thinking != null) {
            return parsed.response.trim()
        }
        return parsed.response.ifBlank { content }.trim()
    }

    private val FENCE_LINE_REGEX = Regex("(?m)^\\s*```[a-zA-Z0-9_+-]*\\s*$")
    private val IMAGE_REGEX = Regex("!\\[([^\\]]*)\\]\\([^)]+\\)")
    private val LINK_REGEX = Regex("\\[([^\\]]+)\\]\\([^)]+\\)")
    private val HEADING_REGEX = Regex("(?m)^\\s{0,3}#{1,6}\\s+")
    private val BLOCKQUOTE_REGEX = Regex("(?m)^\\s{0,3}>\\s?")
    private val HR_REGEX = Regex("(?m)^\\s*(?:---|\\*\\*\\*|___)\\s*$")
    private val LIST_BULLET_REGEX = Regex("(?m)^\\s*[-*+]\\s+")
    private val TABLE_SEP_REGEX = Regex("(?m)^\\s*\\|?(?:\\s*:?-+:?\\s*\\|)+\\s*:?-+:?\\s*\\|?\\s*$")
    private val INLINE_CODE_REGEX = Regex("`([^`\n]+)`")
    private val STRIKE_REGEX = Regex("~~([^~\n]+)~~")
    private val BOLD_ASTERISK_REGEX = Regex("\\*\\*([^*\\n]+)\\*\\*")
    private val BOLD_UNDERSCORE_REGEX = Regex("(?<!\\w)__([^_\\n]+)__(?!\\w)")
    private val ITALIC_ASTERISK_REGEX = Regex("(?<!\\*)\\*([^*\\n]+)\\*(?!\\*)")
    private val ITALIC_UNDERSCORE_REGEX = Regex("(?<!\\w)_([^_\\n]+)_(?!\\w)")
    private val MULTI_NEWLINE_REGEX = Regex("\\n{3,}")

    /**
     * Converts raw model output (including optional thinking tags and Markdown formatting)
     * into clean plain text suitable for Android Text-to-Speech.
     */
    fun toSpeakableText(content: String): String {
        val visible = stripThinkingBlocks(content)
        if (visible.isBlank()) return ""

        return visible
            .replace(FENCE_LINE_REGEX, "")
            .replace(IMAGE_REGEX, "$1")
            .replace(LINK_REGEX, "$1")
            .replace(TABLE_SEP_REGEX, "")
            .replace(HR_REGEX, "")
            .replace(HEADING_REGEX, "")
            .replace(BLOCKQUOTE_REGEX, "")
            .replace(LIST_BULLET_REGEX, "")
            .replace(INLINE_CODE_REGEX, "$1")
            .replace(STRIKE_REGEX, "$1")
            .replace(BOLD_ASTERISK_REGEX, "$1")
            .replace(BOLD_UNDERSCORE_REGEX, "$1")
            .replace(ITALIC_ASTERISK_REGEX, "$1")
            .replace(ITALIC_UNDERSCORE_REGEX, "$1")
            .replace("|", ", ")
            .replace(MULTI_NEWLINE_REGEX, "\n\n")
            .lines()
            .joinToString("\n") { it.trim() }
            .trim()
    }

    /**
     * Splits text into chunks below Android TextToSpeech's 4000-character input limit,
     * preferring sentence and word boundaries.
     */
    fun splitTextForSpeech(text: String, maxChunkLength: Int = 3500): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.length <= maxChunkLength || maxChunkLength <= 0) return listOf(trimmed)

        val chunks = mutableListOf<String>()
        var start = 0
        while (start < trimmed.length) {
            val remaining = trimmed.length - start
            if (remaining <= maxChunkLength) {
                val tail = trimmed.substring(start).trim()
                if (tail.isNotEmpty()) chunks.add(tail)
                break
            }

            val windowEnd = start + maxChunkLength
            val splitAt = findSpeechSplitIndex(trimmed, start, windowEnd)
            val piece = trimmed.substring(start, splitAt).trim()
            if (piece.isNotEmpty()) chunks.add(piece)
            start = splitAt
            while (start < trimmed.length && trimmed[start].isWhitespace()) {
                start++
            }
        }
        return chunks
    }

    /**
     * Splits text for low-latency neural TTS playback: a tight opening clause starts speaking
     * quickly while larger follow-up chunks stream smoothly without unnatural pauses.
     */
    fun chunkForFastStreaming(
        text: String,
        firstChunkMaxChars: Int = 75,
        nextChunkMaxChars: Int = 240
    ): List<String> {
        val trimmed = text.replace(Regex("\\s+"), " ").trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.length <= firstChunkMaxChars) return listOf(trimmed)

        val chunks = mutableListOf<String>()
        var cursor = 0
        var isFirst = true

        while (cursor < trimmed.length) {
            val limit = if (isFirst) firstChunkMaxChars else nextChunkMaxChars
            if (trimmed.length - cursor <= limit) {
                chunks.add(trimmed.substring(cursor).trim())
                break
            }
            val splitAt = findSpeechSplitIndex(trimmed, cursor, cursor + limit)
            val piece = trimmed.substring(cursor, splitAt).trim()
            if (piece.isNotEmpty()) {
                chunks.add(piece)
                isFirst = false
            }
            cursor = splitAt
            while (cursor < trimmed.length && trimmed[cursor].isWhitespace()) {
                cursor++
            }
        }
        return chunks
    }

    private fun findSpeechSplitIndex(text: String, start: Int, maxEnd: Int): Int {
        val minBoundary = start + ((maxEnd - start) / 2)
        for (i in (maxEnd - 1) downTo minBoundary) {
            val ch = text[i]
            if ((ch == '.' || ch == '!' || ch == '?') && i + 1 < text.length && text[i + 1].isWhitespace()) {
                return i + 1
            }
        }
        val newlineIdx = text.lastIndexOf('\n', maxEnd - 1)
        if (newlineIdx >= minBoundary) return newlineIdx + 1
        val spaceIdx = text.lastIndexOf(' ', maxEnd - 1)
        if (spaceIdx > start) return spaceIdx
        return maxEnd
    }
}

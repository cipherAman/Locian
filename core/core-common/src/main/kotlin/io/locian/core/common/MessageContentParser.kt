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

    private val tags = mapOf(
        "<think>" to "</think>",
        "<thought>" to "</thought>",
        "<|channel>thought" to "<channel|>"
    )
    private val marker = Regex((tags.keys + tags.values).joinToString("|") { Regex.escape(it) })

    /** A leading closing tag means the model template supplied the opening tag. */
    fun parse(content: String, isStreaming: Boolean = false): ParsedMessage {
        if (content.isBlank()) return ParsedMessage(isStillThinking = isStreaming)
        val markers = marker.findAll(content).iterator()
        if (!markers.hasNext()) return ParsedMessage(response = content)

        val visible = StringBuilder()
        val thinking = StringBuilder()
        val closingTags = ArrayDeque<String>()
        var offset = 0
        for (match in markers) {
            val tag = match.value
            val close = tags[tag]
            if (closingTags.isNotEmpty() || (offset == 0 && close == null)) {
                thinking.append(content, offset, match.range.first)
            } else {
                visible.append(content, offset, match.range.first)
            }
            if (close != null) {
                closingTags.addLast(close)
            } else if (tag == closingTags.lastOrNull()) {
                closingTags.removeLast()
                if (closingTags.isEmpty()) thinking.append('\n')
            }
            offset = match.range.last + 1
        }
        val unfinished = closingTags.isNotEmpty()
        if (unfinished) thinking.append(content, offset, content.length)
        else visible.append(content, offset, content.length)
        return ParsedMessage(
            thinking = thinking.toString().trim().ifEmpty { null },
            response = visible.toString().trimStart(),
            isStillThinking = unfinished && isStreaming
        )
    }

    fun stripThinkingBlocks(content: String): String = parse(content).response.trim()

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

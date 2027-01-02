// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Aman Kumar. All rights reserved.

package io.locian.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageContentParserTest {

    @Test
    fun `stripThinkingBlocks removes standard think block`() {
        val raw = "<think>Internal reasoning about SQLite WAL mode.</think>\nUse WAL mode for fast writes."
        assertEquals("Use WAL mode for fast writes.", MessageContentParser.stripThinkingBlocks(raw))
    }

    @Test
    fun `stripThinkingBlocks removes prefilled think closing tag`() {
        val raw = "Thinking steps without opening tag\n</think>\nFinal concise answer."
        assertEquals("Final concise answer.", MessageContentParser.stripThinkingBlocks(raw))
    }

    @Test
    fun `stripThinkingBlocks removes thought block`() {
        val raw = "<thought>Step 1\nStep 2</thought>Here is the Kotlin snippet."
        assertEquals("Here is the Kotlin snippet.", MessageContentParser.stripThinkingBlocks(raw))
    }

    @Test
    fun `parse preserves plain text when no tags present`() {
        val parsed = MessageContentParser.parse("Plain answer without tags")
        assertNull(parsed.thinking)
        assertEquals("Plain answer without tags", parsed.response)
    }

    @Test
    fun `parse handles gemma channel thought tags and strips empty thinking only responses`() {
        val gemma = "<|channel>thought\nVerifying capital city.\n<channel|>The capital of Japan is Tokyo."
        val parsed = MessageContentParser.parse(gemma)
        assertEquals("Verifying capital city.", parsed.thinking)
        assertEquals("The capital of Japan is Tokyo.", parsed.response)
        assertEquals("The capital of Japan is Tokyo.", MessageContentParser.stripThinkingBlocks(gemma))
        assertEquals("", MessageContentParser.stripThinkingBlocks("<think>incomplete only</think>"))
    }

    @Test
    fun `toSpeakableText strips thinking tags and markdown formatting while keeping code identifiers`() {
        val raw = "<think>secret reasoning</think>\n## Setup Guide\n- Install **Locian** via [GitHub](https://github.com/cipherAman/Locian)\n- Call `run_fast_check()` cleanly."
        val expected = "Setup Guide\nInstall Locian via GitHub\nCall run_fast_check() cleanly."
        assertEquals(expected, MessageContentParser.toSpeakableText(raw))
    }

    @Test
    fun `splitTextForSpeech splits long responses cleanly at boundaries under max length`() {
        val sentence = "Locian runs completely offline on Android devices. "
        val longText = sentence.repeat(120).trim()
        val chunks = MessageContentParser.splitTextForSpeech(longText, maxChunkLength = 500)
        assertEquals(true, chunks.size > 1)
        assertEquals(true, chunks.all { it.length <= 500 && it.isNotEmpty() })
        assertEquals(longText.replace(Regex("\\s+"), " "), chunks.joinToString(" ").replace(Regex("\\s+"), " "))
    }

    @Test
    fun `chunkForFastStreaming keeps opening chunk short for quick startup`() {
        val sentence = "Locian runs completely offline on Android devices with local voice synthesis. "
        val longText = sentence.repeat(5).trim()
        val chunks = MessageContentParser.chunkForFastStreaming(
            text = longText,
            firstChunkMaxChars = 75,
            nextChunkMaxChars = 240
        )
        assertEquals(true, chunks.size >= 2)
        assertEquals(true, chunks.first().length <= 75)
        assertEquals(true, chunks.drop(1).all { it.length <= 240 })
        assertEquals(longText, chunks.joinToString(" "))
    }

    @Test
    fun unfinishedReasoningDoesNotBecomeAnswerOrSpeech() {
        for (prefix in listOf("<think>", "<thought>", "<|channel>thought")) {
            val unfinished = prefix + "unfinished draft"
            assertEquals("unfinished draft", MessageContentParser.parse(unfinished).thinking)
            assertEquals(true, MessageContentParser.parse(unfinished, isStreaming = true).isStillThinking)
            assertEquals("", MessageContentParser.parse(unfinished).response)
            assertEquals("", MessageContentParser.stripThinkingBlocks(unfinished))
            assertEquals("", MessageContentParser.toSpeakableText(unfinished))
        }
    }

    @Test
    fun multipleBlocksPreserveOnlyVisibleText() {
        val raw = "<think>first</think>Answer <thought>second</thought>here<think>last draft"
        assertEquals("Answer here", MessageContentParser.stripThinkingBlocks(raw))
        assertEquals("Answer here", MessageContentParser.toSpeakableText(raw))
        assertEquals("", MessageContentParser.stripThinkingBlocks("<think></think>"))
    }
}

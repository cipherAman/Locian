// SPDX-License-Identifier: Apache-2.0
package io.locian.data.repository

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class OfflineVoiceTest {
    private data class Voice(val locale: Locale, val offline: Boolean, val selectable: Boolean = true)
    private val attempted = mutableListOf<Voice>()

    private fun select(vararg voices: Voice) = chooseOfflineVoice(
        voices.toList(), Locale.CANADA_FRENCH, Voice::locale, Voice::offline
    ) {
        attempted.add(it)
        it.selectable
    }

    @Test fun networkOnlyAndIncompatibleVoicesAreNeverActivated() {
        assertNull(select(Voice(Locale.CANADA_FRENCH, false), Voice(Locale.US, false), Voice(Locale.JAPAN, true)))
        assertTrue(attempted.isEmpty())
    }

    @Test fun prefersLocalLanguageAndRequiresSuccessfulSelection() {
        val preferred = Voice(Locale.CANADA_FRENCH, true, selectable = false)
        val french = Voice(Locale.FRANCE, true)
        assertEquals(french, select(Voice(Locale.US, true), french, preferred))
        assertEquals(listOf(preferred, french), attempted)
        assertNull(select(preferred))
    }
}
